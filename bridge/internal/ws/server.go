package ws

import (
	"crypto/sha1"
	"crypto/subtle"
	"encoding/base64"
	"errors"
	"fmt"
	"net/http"
	"strings"
	"time"
)

const websocketGUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

// ComputeAcceptKey computes the RFC 6455 Sec-WebSocket-Accept header value.
func ComputeAcceptKey(clientKey string) string {
	sum := sha1.Sum([]byte(strings.TrimSpace(clientKey) + websocketGUID))
	return base64.StdEncoding.EncodeToString(sum[:])
}

// CheckBearerAuth validates the "Authorization: Bearer <secret>" header in constant time.
func CheckBearerAuth(r *http.Request, expectedSecret string) bool {
	if expectedSecret == "" {
		return false
	}
	auth := strings.TrimSpace(r.Header.Get("Authorization"))
	if len(auth) < 7 {
		return false
	}
	if !strings.EqualFold(auth[:7], "Bearer ") {
		return false
	}
	token := strings.TrimSpace(auth[7:])
	return subtle.ConstantTimeCompare([]byte(token), []byte(expectedSecret)) == 1
}

// Upgrade performs the RFC 6455 server-side HTTP/1.1 WebSocket upgrade handshake
// using http.Hijacker and returns a ready-to-use Conn.
func Upgrade(w http.ResponseWriter, r *http.Request) (*Conn, error) {
	if r.Method != http.MethodGet {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return nil, errors.New("ws: method must be GET")
	}
	if !headerContainsToken(r.Header.Values("Connection"), "upgrade") {
		http.Error(w, "bad request: missing Connection: Upgrade", http.StatusBadRequest)
		return nil, errors.New("ws: missing Connection: Upgrade")
	}
	if !headerContainsToken(r.Header.Values("Upgrade"), "websocket") {
		http.Error(w, "bad request: missing Upgrade: websocket", http.StatusBadRequest)
		return nil, errors.New("ws: missing Upgrade: websocket")
	}
	if strings.TrimSpace(r.Header.Get("Sec-WebSocket-Version")) != "13" {
		w.Header().Set("Sec-WebSocket-Version", "13")
		http.Error(w, "unsupported Sec-WebSocket-Version", http.StatusUpgradeRequired)
		return nil, errors.New("ws: unsupported Sec-WebSocket-Version")
	}
	clientKey := strings.TrimSpace(r.Header.Get("Sec-WebSocket-Key"))
	if clientKey == "" {
		http.Error(w, "bad request: missing Sec-WebSocket-Key", http.StatusBadRequest)
		return nil, errors.New("ws: missing Sec-WebSocket-Key")
	}

	hj, ok := w.(http.Hijacker)
	if !ok {
		http.Error(w, "websocket hijack unsupported", http.StatusInternalServerError)
		return nil, errors.New("ws: response writer does not implement http.Hijacker")
	}

	netConn, rw, err := hj.Hijack()
	if err != nil {
		return nil, fmt.Errorf("ws: hijack connection: %w", err)
	}

	// Clear any server-level HTTP read/write deadlines before switching to WebSocket framing.
	_ = netConn.SetDeadline(time.Time{})

	acceptKey := ComputeAcceptKey(clientKey)
	resp := "HTTP/1.1 101 Switching Protocols\r\n" +
		"Upgrade: websocket\r\n" +
		"Connection: Upgrade\r\n" +
		"Sec-WebSocket-Accept: " + acceptKey + "\r\n\r\n"

	if _, err := rw.WriteString(resp); err != nil {
		_ = netConn.Close()
		return nil, fmt.Errorf("ws: write handshake response: %w", err)
	}
	if err := rw.Flush(); err != nil {
		_ = netConn.Close()
		return nil, fmt.Errorf("ws: flush handshake response: %w", err)
	}

	return newServerConn(netConn, rw), nil
}

func headerContainsToken(values []string, target string) bool {
	for _, val := range values {
		for _, part := range strings.Split(val, ",") {
			if strings.EqualFold(strings.TrimSpace(part), target) {
				return true
			}
		}
	}
	return false
}
