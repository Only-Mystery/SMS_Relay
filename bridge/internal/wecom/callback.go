package wecom

import (
	"encoding/xml"
	"io"
	"log/slog"
	"net/http"
	"strings"
	"sync"
	"time"
)

const (
	defaultDedupTTL = 5 * time.Minute
	maxCallbackBody = 1 << 20 // 1 MiB
)

type encryptedCallbackXML struct {
	XMLName    xml.Name `xml:"xml"`
	ToUserName string   `xml:"ToUserName"`
	AgentID    string   `xml:"AgentID"`
	Encrypt    string   `xml:"Encrypt"`
}

// CallbackMessage represents a decrypted WeCom callback XML message.
type CallbackMessage struct {
	XMLName      xml.Name `xml:"xml"`
	ToUserName   string   `xml:"ToUserName"`
	FromUserName string   `xml:"FromUserName"`
	CreateTime   int64    `xml:"CreateTime"`
	MsgType      string   `xml:"MsgType"`
	Content      string   `xml:"Content"`
	MsgId        string   `xml:"MsgId"`
	AgentID      int      `xml:"AgentID"`
}

// MsgIDDeduplicator tracks recently seen MsgIds with a TTL to ignore WeCom callback retries.
type MsgIDDeduplicator struct {
	mu      sync.Mutex
	ttl     time.Duration
	entries map[string]time.Time
	now     func() time.Time
}

// NewMsgIDDeduplicator creates a deduplicator with the given TTL.
func NewMsgIDDeduplicator(ttl time.Duration) *MsgIDDeduplicator {
	if ttl <= 0 {
		ttl = defaultDedupTTL
	}
	return &MsgIDDeduplicator{
		ttl:     ttl,
		entries: make(map[string]time.Time),
		now:     time.Now,
	}
}

// SeenOrAdd returns true if msgID was already seen within TTL; otherwise records it and returns false.
func (d *MsgIDDeduplicator) SeenOrAdd(msgID string) bool {
	msgID = strings.TrimSpace(msgID)
	if msgID == "" {
		return false
	}

	now := d.now()
	d.mu.Lock()
	defer d.mu.Unlock()

	for k, exp := range d.entries {
		if !now.Before(exp) {
			delete(d.entries, k)
		}
	}
	if exp, ok := d.entries[msgID]; ok && now.Before(exp) {
		return true
	}
	d.entries[msgID] = now.Add(d.ttl)
	return false
}

// CallbackHandler handles GET/POST /wecom/callback requests.
type CallbackHandler struct {
	Crypto       *Crypto
	IsAllowed    func(userID string) bool
	Dedup        *MsgIDDeduplicator
	OnTextMsg    func(msg CallbackMessage)
	Logger       *slog.Logger
}

// NewCallbackHandler creates a WeCom callback HTTP handler.
func NewCallbackHandler(
	crypto *Crypto,
	isAllowed func(string) bool,
	onTextMsg func(CallbackMessage),
	logger *slog.Logger,
) *CallbackHandler {
	if logger == nil {
		logger = slog.Default()
	}
	return &CallbackHandler{
		Crypto:    crypto,
		IsAllowed: isAllowed,
		Dedup:     NewMsgIDDeduplicator(defaultDedupTTL),
		OnTextMsg: onTextMsg,
		Logger:    logger,
	}
}

// ServeHTTP dispatches WeCom callback URL verification (GET) and encrypted messages (POST).
func (h *CallbackHandler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodGet:
		h.handleVerify(w, r)
	case http.MethodPost:
		h.handleMessage(w, r)
	default:
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
	}
}

func (h *CallbackHandler) handleVerify(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	msgSig := q.Get("msg_signature")
	timestamp := q.Get("timestamp")
	nonce := q.Get("nonce")
	echoStr := q.Get("echostr")

	if msgSig == "" || timestamp == "" || nonce == "" || echoStr == "" {
		http.Error(w, "missing query parameters", http.StatusBadRequest)
		return
	}
	if !h.Crypto.VerifySignature(msgSig, timestamp, nonce, echoStr) {
		http.Error(w, "invalid signature", http.StatusForbidden)
		return
	}

	plain, err := h.Crypto.Decrypt(echoStr)
	if err != nil {
		h.Logger.Warn("wecom verify decrypt failed", "err", err)
		http.Error(w, "decrypt failed", http.StatusForbidden)
		return
	}

	w.Header().Set("Content-Type", "text/plain; charset=utf-8")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(plain)
}

func (h *CallbackHandler) handleMessage(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	msgSig := q.Get("msg_signature")
	timestamp := q.Get("timestamp")
	nonce := q.Get("nonce")

	if msgSig == "" || timestamp == "" || nonce == "" {
		http.Error(w, "missing query parameters", http.StatusBadRequest)
		return
	}

	body, err := io.ReadAll(io.LimitReader(r.Body, maxCallbackBody))
	if err != nil {
		http.Error(w, "read body failed", http.StatusBadRequest)
		return
	}

	var outer encryptedCallbackXML
	if err := xml.Unmarshal(body, &outer); err != nil {
		http.Error(w, "invalid xml payload", http.StatusBadRequest)
		return
	}
	outer.Encrypt = strings.TrimSpace(outer.Encrypt)
	if outer.Encrypt == "" {
		http.Error(w, "invalid xml payload", http.StatusBadRequest)
		return
	}

	if !h.Crypto.VerifySignature(msgSig, timestamp, nonce, outer.Encrypt) {
		http.Error(w, "invalid signature", http.StatusForbidden)
		return
	}

	plainXML, err := h.Crypto.Decrypt(outer.Encrypt)
	if err != nil {
		h.Logger.Warn("wecom callback decrypt failed", "err", err)
		http.Error(w, "decrypt failed", http.StatusForbidden)
		return
	}

	var msg CallbackMessage
	if err := xml.Unmarshal(plainXML, &msg); err != nil {
		h.Logger.Warn("wecom callback inner xml parse failed", "err", err)
		http.Error(w, "invalid inner xml", http.StatusBadRequest)
		return
	}

	// Return HTTP 200 empty body immediately so WeCom never hits its 5s callback timeout.
	w.WriteHeader(http.StatusOK)

	if h.IsAllowed != nil && !h.IsAllowed(msg.FromUserName) {
		h.Logger.Info("ignoring message from disallowed user", "user", msg.FromUserName)
		return
	}
	if !strings.EqualFold(strings.TrimSpace(msg.MsgType), "text") {
		return
	}
	if h.Dedup != nil && h.Dedup.SeenOrAdd(msg.MsgId) {
		h.Logger.Debug("duplicate wecom callback ignored", "msgId", msg.MsgId)
		return
	}
	if h.OnTextMsg == nil {
		return
	}

	go func(m CallbackMessage) {
		defer func() {
			if rec := recover(); rec != nil {
				h.Logger.Error("panic in wecom message handler", "panic", rec)
			}
		}()
		h.OnTextMsg(m)
	}(msg)
}
