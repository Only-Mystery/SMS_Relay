package wecom

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestClientTokenCacheAndRefreshMargin(t *testing.T) {
	var tokenCalls atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/cgi-bin/gettoken" {
			t.Errorf("unexpected path %s", r.URL.Path)
			w.WriteHeader(http.StatusNotFound)
			return
		}
		n := tokenCalls.Add(1)
		_ = json.NewEncoder(w).Encode(map[string]any{
			"errcode":      0,
			"errmsg":       "ok",
			"access_token": "tok-" + string(rune('0'+n)),
			"expires_in":   7200,
		})
	}))
	defer srv.Close()

	now := time.Date(2026, 12, 22, 12, 0, 0, 0, time.UTC)
	client := NewClient("ww_corp", "secret", 1000002, srv.URL, srv.Client())
	client.now = func() time.Time { return now }

	tok1, err := client.GetAccessToken(context.Background())
	if err != nil || tok1 != "tok-1" {
		t.Fatalf("tok1 = %q, err = %v", tok1, err)
	}

	// Still cached before 7200-120=7080s.
	now = now.Add(7000 * time.Second)
	tok2, err := client.GetAccessToken(context.Background())
	if err != nil || tok2 != "tok-1" {
		t.Fatalf("tok2 = %q, err = %v", tok2, err)
	}
	if tokenCalls.Load() != 1 {
		t.Fatalf("expected 1 gettoken call, got %d", tokenCalls.Load())
	}

	// Within 120s margin -> refreshes.
	now = now.Add(100 * time.Second)
	tok3, err := client.GetAccessToken(context.Background())
	if err != nil || tok3 != "tok-2" {
		t.Fatalf("tok3 = %q, err = %v", tok3, err)
	}
	if tokenCalls.Load() != 2 {
		t.Fatalf("expected 2 gettoken calls, got %d", tokenCalls.Load())
	}
}

func TestClientSendTextRetryOnExpiredToken(t *testing.T) {
	for _, errCode := range []int{40001, 40014, 42001} {
		t.Run("errcode", func(t *testing.T) {
			var tokenCalls atomic.Int32
			var sendCalls atomic.Int32
			var lastPayload sendMessageRequest

			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				switch r.URL.Path {
				case "/cgi-bin/gettoken":
					n := tokenCalls.Add(1)
					tok := "stale-token"
					if n >= 2 {
						tok = "fresh-token"
					}
					_ = json.NewEncoder(w).Encode(map[string]any{
						"errcode":      0,
						"errmsg":       "ok",
						"access_token": tok,
						"expires_in":   7200,
					})
				case "/cgi-bin/message/send":
					sendCalls.Add(1)
					_ = json.NewDecoder(r.Body).Decode(&lastPayload)
					if r.URL.Query().Get("access_token") == "stale-token" {
						_ = json.NewEncoder(w).Encode(map[string]any{
							"errcode": errCode,
							"errmsg":  "token expired",
						})
						return
					}
					_ = json.NewEncoder(w).Encode(map[string]any{
						"errcode": 0,
						"errmsg":  "ok",
					})
				default:
					w.WriteHeader(http.StatusNotFound)
				}
			}))
			defer srv.Close()

			client := NewClient("ww_corp", "secret", 1000002, srv.URL, srv.Client())
			if err := client.SendText(context.Background(), "zhangsan", "📡 Pong OK"); err != nil {
				t.Fatalf("SendText failed for errcode %d: %v", errCode, err)
			}
			if tokenCalls.Load() != 2 {
				t.Errorf("tokenCalls = %d, want 2", tokenCalls.Load())
			}
			if sendCalls.Load() != 2 {
				t.Errorf("sendCalls = %d, want 2", sendCalls.Load())
			}
			if lastPayload.MsgType != "text" || lastPayload.ToUser != "zhangsan" || lastPayload.AgentID != 1000002 || lastPayload.Text.Content != "📡 Pong OK" {
				t.Errorf("unexpected payload: %+v", lastPayload)
			}
		})
	}
}

func TestSplitUTF8Text(t *testing.T) {
	short := "hello 世界"
	if chunks := splitUTF8Text(short, 2048, 1980); len(chunks) != 1 || chunks[0] != short {
		t.Fatalf("short string should not split: %v", chunks)
	}

	line := strings.Repeat("设备状态正常", 10) + "\n" // ~181 bytes
	longText := strings.Repeat(line, 20)
	chunks := splitUTF8Text(longText, 2048, 1980)
	if len(chunks) < 2 {
		t.Fatalf("expected long text to split into >= 2 chunks, got %d", len(chunks))
	}
	for i, ch := range chunks {
		if len(ch) > 2048 {
			t.Errorf("chunk %d length %d exceeds 2048 bytes", i, len(ch))
		}
	}
}
