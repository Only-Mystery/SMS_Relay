package wecom

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

const (
	tokenRefreshMargin  = 120 * time.Second
	maxTextMessageBytes = 2048
	splitTargetBytes    = 1980
)

// Client sends active text messages to WeCom users via /cgi-bin/message/send
// with a thread-safe access_token cache and automatic refresh on expired tokens.
type Client struct {
	corpID     string
	corpSecret string
	agentID    int
	baseURL    string
	httpClient *http.Client

	mu          sync.Mutex
	accessToken string
	expiresAt   time.Time

	now func() time.Time
}

// NewClient constructs a WeCom API client.
func NewClient(corpID, corpSecret string, agentID int, baseURL string, httpClient *http.Client) *Client {
	if baseURL == "" {
		baseURL = "https://qyapi.weixin.qq.com"
	}
	if httpClient == nil {
		httpClient = &http.Client{Timeout: 10 * time.Second}
	}
	return &Client{
		corpID:     corpID,
		corpSecret: corpSecret,
		agentID:    agentID,
		baseURL:    strings.TrimRight(baseURL, "/"),
		httpClient: httpClient,
		now:        time.Now,
	}
}

type tokenResponse struct {
	ErrCode     int    `json:"errcode"`
	ErrMsg      string `json:"errmsg"`
	AccessToken string `json:"access_token"`
	ExpiresIn   int    `json:"expires_in"`
}

type sendMessageRequest struct {
	ToUser  string          `json:"touser"`
	MsgType string          `json:"msgtype"`
	AgentID int             `json:"agentid"`
	Text    sendTextContent `json:"text"`
}

type sendTextContent struct {
	Content string `json:"content"`
}

type sendMessageResponse struct {
	ErrCode int    `json:"errcode"`
	ErrMsg  string `json:"errmsg"`
}

// GetAccessToken returns a valid cached access_token, refreshing it when expired
// or within the 120s refresh margin.
func (c *Client) GetAccessToken(ctx context.Context) (string, error) {
	return c.getAccessToken(ctx, false)
}

func (c *Client) getAccessToken(ctx context.Context, forceRefresh bool) (string, error) {
	c.mu.Lock()
	defer c.mu.Unlock()

	if !forceRefresh && c.accessToken != "" && c.now().Before(c.expiresAt) {
		return c.accessToken, nil
	}

	endpoint := fmt.Sprintf(
		"%s/cgi-bin/gettoken?corpid=%s&corpsecret=%s",
		c.baseURL,
		url.QueryEscape(c.corpID),
		url.QueryEscape(c.corpSecret),
	)

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return "", fmt.Errorf("wecom: build gettoken request: %w", err)
	}

	resp, err := c.httpClient.Do(req)
	if err != nil {
		return "", fmt.Errorf("wecom: request gettoken: %w", err)
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return "", fmt.Errorf("wecom: read gettoken response: %w", err)
	}
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("wecom: gettoken HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
	}

	var parsed tokenResponse
	if err := json.Unmarshal(body, &parsed); err != nil {
		return "", fmt.Errorf("wecom: decode gettoken response: %w", err)
	}
	if parsed.ErrCode != 0 || parsed.AccessToken == "" {
		return "", fmt.Errorf("wecom: gettoken error %d: %s", parsed.ErrCode, parsed.ErrMsg)
	}

	ttl := time.Duration(parsed.ExpiresIn)*time.Second - tokenRefreshMargin
	if ttl < 0 {
		ttl = 0
	}
	c.accessToken = parsed.AccessToken
	c.expiresAt = c.now().Add(ttl)
	return c.accessToken, nil
}

func (c *Client) invalidateToken(badToken string) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.accessToken == badToken {
		c.accessToken = ""
		c.expiresAt = time.Time{}
	}
}

// SendText sends a plain-text message (msgtype: "text") to a single WeCom user.
// Personal WeChat "微信插件" only renders plain text reliably, never WeCom markdown.
func (c *Client) SendText(ctx context.Context, toUser, content string) error {
	if strings.TrimSpace(toUser) == "" {
		return fmt.Errorf("wecom: toUser is empty")
	}
	chunks := splitUTF8Text(content, maxTextMessageBytes, splitTargetBytes)
	for _, chunk := range chunks {
		if err := c.sendSingleText(ctx, toUser, chunk); err != nil {
			return err
		}
	}
	return nil
}

func (c *Client) sendSingleText(ctx context.Context, toUser, content string) error {
	payload := sendMessageRequest{
		ToUser:  toUser,
		MsgType: "text",
		AgentID: c.agentID,
		Text:    sendTextContent{Content: content},
	}
	rawBody, err := json.Marshal(payload)
	if err != nil {
		return fmt.Errorf("wecom: marshal message: %w", err)
	}

	token, err := c.getAccessToken(ctx, false)
	if err != nil {
		return err
	}

	resp, err := c.postMessage(ctx, token, rawBody)
	if err != nil {
		return err
	}
	if resp.ErrCode == 0 {
		return nil
	}

	if isTokenInvalidErrCode(resp.ErrCode) {
		c.invalidateToken(token)
		newToken, err := c.getAccessToken(ctx, true)
		if err != nil {
			return err
		}
		retryResp, err := c.postMessage(ctx, newToken, rawBody)
		if err != nil {
			return err
		}
		if retryResp.ErrCode == 0 {
			return nil
		}
		return fmt.Errorf("wecom: message/send retry error %d: %s", retryResp.ErrCode, retryResp.ErrMsg)
	}

	return fmt.Errorf("wecom: message/send error %d: %s", resp.ErrCode, resp.ErrMsg)
}

func (c *Client) postMessage(ctx context.Context, token string, rawBody []byte) (sendMessageResponse, error) {
	endpoint := fmt.Sprintf("%s/cgi-bin/message/send?access_token=%s", c.baseURL, url.QueryEscape(token))
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(rawBody))
	if err != nil {
		return sendMessageResponse{}, fmt.Errorf("wecom: build message/send request: %w", err)
	}
	req.Header.Set("Content-Type", "application/json; charset=utf-8")

	resp, err := c.httpClient.Do(req)
	if err != nil {
		return sendMessageResponse{}, fmt.Errorf("wecom: request message/send: %w", err)
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return sendMessageResponse{}, fmt.Errorf("wecom: read message/send response: %w", err)
	}
	if resp.StatusCode != http.StatusOK {
		return sendMessageResponse{}, fmt.Errorf("wecom: message/send HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
	}

	var parsed sendMessageResponse
	if err := json.Unmarshal(body, &parsed); err != nil {
		return sendMessageResponse{}, fmt.Errorf("wecom: decode message/send response: %w", err)
	}
	return parsed, nil
}

func isTokenInvalidErrCode(code int) bool {
	return code == 40001 || code == 40014 || code == 42001
}

// splitUTF8Text returns content untouched when len(content) <= maxBytes.
// Otherwise it splits along newline/rune boundaries into chunks <= targetBytes.
func splitUTF8Text(content string, maxBytes, targetBytes int) []string {
	if len(content) <= maxBytes {
		return []string{content}
	}
	var chunks []string
	remaining := content
	for len(remaining) > maxBytes {
		cut := targetBytes
		if cut > len(remaining) {
			cut = len(remaining)
		}
		for cut > 0 && cut < len(remaining) && !utf8.RuneStart(remaining[cut]) {
			cut--
		}
		if nl := strings.LastIndexByte(remaining[:cut], '\n'); nl > targetBytes/2 {
			cut = nl
		}
		if cut == 0 {
			_, size := utf8.DecodeRuneInString(remaining)
			cut = size
		}
		chunks = append(chunks, strings.TrimRight(remaining[:cut], "\n"))
		remaining = strings.TrimLeft(remaining[cut:], "\n")
	}
	if remaining != "" {
		chunks = append(chunks, remaining)
	}
	return chunks
}
