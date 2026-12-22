package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"encoding/xml"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"smsrelay-bridge/internal/command"
	"smsrelay-bridge/internal/config"
	"smsrelay-bridge/internal/hub"
	"smsrelay-bridge/internal/wecom"
	"smsrelay-bridge/internal/ws"
)

func TestEndToEndPingPongFlow(t *testing.T) {
	const (
		bridgeSecret = "e2e-bridge-secret"
		corpID       = "ww1234567890"
		agentID      = 1000002
		wecomSecret  = "wecom-secret"
		wecomToken   = "wecom-token"
		wecomAESKey  = "jWmYm7qr5nMoAUwZRjGtBxmz3KA1tkAj3ykkR6q2B2C"
	)

	// 1. Mock WeCom API server capturing sent replies.
	sentReplyCh := make(chan struct {
		ToUser  string
		MsgType string
		Content string
	}, 2)

	wecomAPI := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/cgi-bin/gettoken":
			_ = json.NewEncoder(w).Encode(map[string]any{
				"errcode":      0,
				"errmsg":       "ok",
				"access_token": "mock-token",
				"expires_in":   7200,
			})
		case "/cgi-bin/message/send":
			var body struct {
				ToUser  string `json:"touser"`
				MsgType string `json:"msgtype"`
				AgentID int    `json:"agentid"`
				Text    struct {
					Content string `json:"content"`
				} `json:"text"`
			}
			_ = json.NewDecoder(r.Body).Decode(&body)
			sentReplyCh <- struct {
				ToUser  string
				MsgType string
				Content string
			}{body.ToUser, body.MsgType, body.Text.Content}
			_ = json.NewEncoder(w).Encode(map[string]any{"errcode": 0, "errmsg": "ok"})
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	defer wecomAPI.Close()

	// 2. Build full bridge HTTP server.
	shanghai := time.FixedZone("Asia/Shanghai", 8*3600)
	cfg := config.Config{
		BridgeSecret: bridgeSecret,
		DataFile:     filepath.Join(t.TempDir(), "devices.json"),
		PingTimeout:  2 * time.Second,
		WeComCorpID:  corpID,
		WeComAgentID: agentID,
		WeComSecret:  wecomSecret,
		WeComToken:   wecomToken,
		WeComAESKey:  wecomAESKey,
		WeComAPIBase: wecomAPI.URL,
		Location:     shanghai,
	}

	crypto, err := wecom.NewCrypto(cfg.WeComToken, cfg.WeComAESKey, cfg.WeComCorpID)
	if err != nil {
		t.Fatalf("NewCrypto: %v", err)
	}
	deviceHub, err := hub.New(hub.Options{DataFile: cfg.DataFile, PingTimeout: cfg.PingTimeout})
	if err != nil {
		t.Fatalf("hub.New: %v", err)
	}
	client := wecom.NewClient(cfg.WeComCorpID, cfg.WeComSecret, cfg.WeComAgentID, cfg.WeComAPIBase, wecomAPI.Client())
	cmdHandler := command.NewHandler(deviceHub, client, cfg.Location, slog.Default())
	cbHandler := wecom.NewCallbackHandler(crypto, cfg.IsUserAllowed, func(m wecom.CallbackMessage) {
		cmdHandler.HandleMessage(context.Background(), m.FromUserName, m.Content)
	}, slog.Default())

	bridgeSrv := httptest.NewServer(buildHandler(cfg, deviceHub, cbHandler, slog.Default()))
	defer bridgeSrv.Close()

	// 3. Check /healthz.
	resp, err := http.Get(bridgeSrv.URL + "/healthz")
	if err != nil {
		t.Fatalf("GET /healthz: %v", err)
	}
	healthBody, _ := io.ReadAll(resp.Body)
	_ = resp.Body.Close()
	if resp.StatusCode != http.StatusOK || string(healthBody) != `{"status":"ok"}` {
		t.Fatalf("/healthz = %d %q", resp.StatusCode, healthBody)
	}

	// 4. Connect simulated Android phone over /ws with Bearer auth.
	addr := strings.TrimPrefix(bridgeSrv.URL, "http://")
	rawConn, err := net.DialTimeout("tcp", addr, 2*time.Second)
	if err != nil {
		t.Fatalf("dial ws: %v", err)
	}
	defer rawConn.Close()

	wsReq := "GET /ws HTTP/1.1\r\n" +
		"Host: " + addr + "\r\n" +
		"Upgrade: websocket\r\n" +
		"Connection: Upgrade\r\n" +
		"Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
		"Sec-WebSocket-Version: 13\r\n" +
		"Authorization: Bearer " + bridgeSecret + "\r\n\r\n"
	_, _ = rawConn.Write([]byte(wsReq))
	br := bufio.NewReader(rawConn)
	wsResp, err := http.ReadResponse(br, &http.Request{Method: http.MethodGet})
	if err != nil || wsResp.StatusCode != http.StatusSwitchingProtocols {
		t.Fatalf("ws upgrade failed: %v %v", wsResp, err)
	}

	writeMaskedJSON := func(v any) {
		data, _ := json.Marshal(v)
		var buf bytes.Buffer
		buf.WriteByte(0x80 | ws.OpText)
		n := len(data)
		if n < 126 {
			buf.WriteByte(0x80 | byte(n))
		} else {
			buf.WriteByte(0x80 | 126)
			var ext [2]byte
			binary.BigEndian.PutUint16(ext[:], uint16(n))
			buf.Write(ext[:])
		}
		mask := [4]byte{1, 2, 3, 4}
		buf.Write(mask[:])
		for i, b := range data {
			buf.WriteByte(b ^ mask[i%4])
		}
		_, _ = rawConn.Write(buf.Bytes())
	}

	writeMaskedJSON(map[string]any{
		"type":        "register",
		"deviceId":    "phone-uuid-1",
		"deviceAlias": "CN",
		"model":       "HUAWEI P40",
		"appVersion":  "1.0.1",
		"sentAt":      time.Now().UnixMilli(),
	})

	// Wait for registration to complete.
	deadline := time.Now().Add(2 * time.Second)
	for len(deviceHub.ListDevices()) == 0 && time.Now().Before(deadline) {
		time.Sleep(15 * time.Millisecond)
	}
	if len(deviceHub.ListDevices()) != 1 {
		t.Fatalf("phone did not register")
	}

	// Phone listens for ping and replies pong.
	go func() {
		var hdr [2]byte
		if _, err := io.ReadFull(br, hdr[:]); err != nil {
			return
		}
		n := uint64(hdr[1] & 0x7F)
		if n == 126 {
			var ext [2]byte
			_, _ = io.ReadFull(br, ext[:])
			n = uint64(binary.BigEndian.Uint16(ext[:]))
		}
		payload := make([]byte, n)
		_, _ = io.ReadFull(br, payload)

		var pf hub.PingFrame
		_ = json.Unmarshal(payload, &pf)
		temp := 31.2
		writeMaskedJSON(map[string]any{
			"type":      "pong",
			"requestId": pf.RequestID,
			"sentAt":    pf.SentAt,
			"repliedAt": time.Now().UnixMilli(),
			"telemetry": hub.Telemetry{
				DeviceID:       "phone-uuid-1",
				DeviceAlias:    "CN",
				Model:          "HUAWEI P40",
				AppVersion:     "1.0.1",
				MasterEnabled:  true,
				ServiceRunning: true,
				UptimeSeconds:  7200,
				Battery:        hub.BatteryInfo{LevelPercent: 91, IsCharging: true, ChargingSource: "AC", TemperatureCelsius: &temp},
				Network:        hub.NetworkInfo{Type: "Wi-Fi", Connected: true},
				Sims:           []hub.SimInfo{{SlotIndex: 0, DisplayName: "主卡-移动", SimState: "READY", NetworkType: "5G", Active: true}},
				TodayStats:     hub.TodayStatsInfo{Total: 5, Success: 5, Failed: 0},
				Health:         hub.HealthInfo{TripleCaptureActive: true, NotificationListenerEnabled: true, IgnoringBatteryOptimizations: true, ScreenOffKeepAlive: true, EnabledChannelCount: 1},
			},
		})
	}()

	// 5. Simulate WeCom callback POST "Ping".
	innerXML := fmt.Sprintf(
		`<xml><ToUserName><![CDATA[%s]]></ToUserName><FromUserName><![CDATA[zhangsan]]></FromUserName><CreateTime>1766401200</CreateTime><MsgType><![CDATA[text]]></MsgType><Content><![CDATA[Ping]]></Content><MsgId>e2e-msg-1</MsgId><AgentID>%d</AgentID></xml>`,
		corpID, agentID,
	)
	enc, err := crypto.Encrypt([]byte(innerXML))
	if err != nil {
		t.Fatalf("Encrypt: %v", err)
	}
	outerXML, _ := xml.Marshal(struct {
		XMLName    xml.Name `xml:"xml"`
		ToUserName string   `xml:"ToUserName"`
		Encrypt    string   `xml:"Encrypt"`
	}{ToUserName: corpID, Encrypt: enc})

	ts := "1766401200"
	nonce := "e2e"
	sig := crypto.ComputeSignature(ts, nonce, enc)
	cbURL := bridgeSrv.URL + "/wecom/callback?" + url.Values{
		"msg_signature": {sig},
		"timestamp":     {ts},
		"nonce":         {nonce},
	}.Encode()

	cbResp, err := http.Post(cbURL, "application/xml", bytes.NewReader(outerXML))
	if err != nil {
		t.Fatalf("POST /wecom/callback: %v", err)
	}
	_ = cbResp.Body.Close()
	if cbResp.StatusCode != http.StatusOK {
		t.Fatalf("callback status = %d, want 200", cbResp.StatusCode)
	}

	// 6. Verify plain-text WeCom reply was sent with live phone telemetry.
	select {
	case reply := <-sentReplyCh:
		if reply.ToUser != "zhangsan" || reply.MsgType != "text" {
			t.Fatalf("unexpected reply metadata: %+v", reply)
		}
		if !strings.Contains(reply.Content, "在线 1/1") || !strings.Contains(reply.Content, "91%⚡") || !strings.Contains(reply.Content, "主卡-移动(5G)") {
			t.Fatalf("unexpected reply content:\n%s", reply.Content)
		}
	case <-time.After(3 * time.Second):
		t.Fatalf("timed out waiting for WeCom reply")
	}
}
