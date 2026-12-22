package wecom

import (
	"bytes"
	"encoding/xml"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"sync/atomic"
	"testing"
	"time"
)

func TestCallbackURLVerification(t *testing.T) {
	c, err := NewCrypto(testToken, testAESKey, testCorpID)
	if err != nil {
		t.Fatalf("NewCrypto: %v", err)
	}
	h := NewCallbackHandler(c, nil, nil, nil)

	echoPlain := "echo-verify-token-987654"
	echoEnc, err := c.Encrypt([]byte(echoPlain))
	if err != nil {
		t.Fatalf("Encrypt: %v", err)
	}
	ts := "1766401200"
	nonce := "abc123"
	sig := c.ComputeSignature(ts, nonce, echoEnc)

	params := url.Values{
		"msg_signature": {sig},
		"timestamp":     {ts},
		"nonce":         {nonce},
		"echostr":       {echoEnc},
	}

	req := httptest.NewRequest(http.MethodGet, "/wecom/callback?"+params.Encode(), nil)
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)

	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, want 200; body = %q", rec.Code, rec.Body.String())
	}
	if rec.Body.String() != echoPlain {
		t.Fatalf("body = %q, want %q", rec.Body.String(), echoPlain)
	}

	// Bad signature rejected with 403.
	params.Set("msg_signature", "deadbeef")
	badReq := httptest.NewRequest(http.MethodGet, "/wecom/callback?"+params.Encode(), nil)
	badRec := httptest.NewRecorder()
	h.ServeHTTP(badRec, badReq)
	if badRec.Code != http.StatusForbidden {
		t.Fatalf("bad sig status = %d, want 403", badRec.Code)
	}
}

func TestCallbackPostAsyncDedupAndAllowedUsers(t *testing.T) {
	c, err := NewCrypto(testToken, testAESKey, testCorpID)
	if err != nil {
		t.Fatalf("NewCrypto: %v", err)
	}

	received := make(chan CallbackMessage, 4)
	var count atomic.Int32
	allowed := func(u string) bool { return u == "alice" }

	h := NewCallbackHandler(c, allowed, func(m CallbackMessage) {
		count.Add(1)
		received <- m
	}, nil)

	now := time.Date(2026, 12, 22, 12, 0, 0, 0, time.UTC)
	h.Dedup.now = func() time.Time { return now }

	postMsg := func(from, msgType, content, msgID string) *httptest.ResponseRecorder {
		inner := fmt.Sprintf(
			`<xml><ToUserName><![CDATA[%s]]></ToUserName><FromUserName><![CDATA[%s]]></FromUserName><CreateTime>1766401200</CreateTime><MsgType><![CDATA[%s]]></MsgType><Content><![CDATA[%s]]></Content><MsgId>%s</MsgId><AgentID>1000002</AgentID></xml>`,
			testCorpID, from, msgType, content, msgID,
		)
		enc, err := c.Encrypt([]byte(inner))
		if err != nil {
			t.Fatalf("Encrypt: %v", err)
		}
		outer, err := xml.Marshal(encryptedCallbackXML{
			ToUserName: testCorpID,
			AgentID:    "1000002",
			Encrypt:    enc,
		})
		if err != nil {
			t.Fatalf("xml.Marshal: %v", err)
		}
		ts := "1766401200"
		nonce := "n1"
		sig := c.ComputeSignature(ts, nonce, enc)
		params := url.Values{
			"msg_signature": {sig},
			"timestamp":     {ts},
			"nonce":         {nonce},
		}
		req := httptest.NewRequest(http.MethodPost, "/wecom/callback?"+params.Encode(), bytes.NewReader(outer))
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		return rec
	}

	// 1. Valid message from allowed user -> immediate 200 empty body & async dispatch.
	rec := postMsg("alice", "text", "Ping", "msg-100")
	if rec.Code != http.StatusOK || rec.Body.Len() != 0 {
		t.Fatalf("status=%d body=%q, want 200 empty", rec.Code, rec.Body.String())
	}
	select {
	case m := <-received:
		if m.FromUserName != "alice" || m.Content != "Ping" || m.MsgId != "msg-100" {
			t.Fatalf("unexpected callback message: %+v", m)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for async callback")
	}

	// 2. Duplicate MsgId within 5 minutes -> 200 empty body, NOT dispatched again.
	rec = postMsg("alice", "text", "Ping", "msg-100")
	if rec.Code != http.StatusOK {
		t.Fatalf("dup status=%d", rec.Code)
	}

	// 3. Disallowed user -> 200 empty body, NOT dispatched.
	rec = postMsg("mallory", "text", "Ping", "msg-101")
	if rec.Code != http.StatusOK {
		t.Fatalf("disallowed status=%d", rec.Code)
	}

	// 4. Non-text MsgType -> 200 empty body, NOT dispatched.
	rec = postMsg("alice", "event", "", "msg-102")
	if rec.Code != http.StatusOK {
		t.Fatalf("event status=%d", rec.Code)
	}

	// Wait briefly to confirm none of the ignored callbacks fired.
	time.Sleep(50 * time.Millisecond)
	if count.Load() != 1 {
		t.Fatalf("handler count = %d, want 1", count.Load())
	}

	// 5. After 5 minutes TTL expires, same MsgId is accepted again.
	now = now.Add(5*time.Minute + time.Second)
	rec = postMsg("alice", "text", "Ping", "msg-100")
	if rec.Code != http.StatusOK {
		t.Fatalf("post-TTL status=%d", rec.Code)
	}
	select {
	case <-received:
	case <-time.After(2 * time.Second):
		t.Fatalf("expected message after TTL expiry to be dispatched")
	}
}
