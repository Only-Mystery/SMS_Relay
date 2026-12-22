package hub

import (
	"bufio"
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"smsrelay-bridge/internal/ws"
)

type fakePhone struct {
	conn net.Conn
	br   *bufio.Reader
}

func connectFakePhone(t *testing.T, serverURL string) *fakePhone {
	t.Helper()
	addr := strings.TrimPrefix(serverURL, "http://")
	conn, err := net.DialTimeout("tcp", addr, 2*time.Second)
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	req := "GET /ws HTTP/1.1\r\n" +
		"Host: " + addr + "\r\n" +
		"Upgrade: websocket\r\n" +
		"Connection: Upgrade\r\n" +
		"Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
		"Sec-WebSocket-Version: 13\r\n\r\n"
	if _, err := conn.Write([]byte(req)); err != nil {
		_ = conn.Close()
		t.Fatalf("write handshake: %v", err)
	}
	br := bufio.NewReader(conn)
	resp, err := http.ReadResponse(br, &http.Request{Method: http.MethodGet})
	if err != nil || resp.StatusCode != http.StatusSwitchingProtocols {
		_ = conn.Close()
		t.Fatalf("handshake failed: resp=%v err=%v", resp, err)
	}
	return &fakePhone{conn: conn, br: br}
}

func (p *fakePhone) sendJSONErr(v any) error {
	data, err := json.Marshal(v)
	if err != nil {
		return err
	}
	var buf bytes.Buffer
	buf.WriteByte(0x80 | ws.OpText)
	n := len(data)
	switch {
	case n < 126:
		buf.WriteByte(0x80 | byte(n))
	case n <= 65535:
		buf.WriteByte(0x80 | 126)
		var ext [2]byte
		binary.BigEndian.PutUint16(ext[:], uint16(n))
		buf.Write(ext[:])
	default:
		buf.WriteByte(0x80 | 127)
		var ext [8]byte
		binary.BigEndian.PutUint64(ext[:], uint64(n))
		buf.Write(ext[:])
	}
	mask := [4]byte{0x11, 0x22, 0x33, 0x44}
	buf.Write(mask[:])
	masked := make([]byte, n)
	for i := range data {
		masked[i] = data[i] ^ mask[i%4]
	}
	buf.Write(masked)
	_, err = p.conn.Write(buf.Bytes())
	return err
}

func (p *fakePhone) sendJSON(t *testing.T, v any) {
	t.Helper()
	if err := p.sendJSONErr(v); err != nil {
		t.Fatalf("sendJSON: %v", err)
	}
}

func (p *fakePhone) readPingErr() (PingFrame, error) {
	_ = p.conn.SetReadDeadline(time.Now().Add(2 * time.Second))
	for {
		var hdr [2]byte
		if _, err := io.ReadFull(p.br, hdr[:]); err != nil {
			return PingFrame{}, err
		}
		op := hdr[0] & 0x0F
		n := uint64(hdr[1] & 0x7F)
		switch n {
		case 126:
			var ext [2]byte
			if _, err := io.ReadFull(p.br, ext[:]); err != nil {
				return PingFrame{}, err
			}
			n = uint64(binary.BigEndian.Uint16(ext[:]))
		case 127:
			var ext [8]byte
			if _, err := io.ReadFull(p.br, ext[:]); err != nil {
				return PingFrame{}, err
			}
			n = binary.BigEndian.Uint64(ext[:])
		}
		payload := make([]byte, n)
		if n > 0 {
			if _, err := io.ReadFull(p.br, payload); err != nil {
				return PingFrame{}, err
			}
		}
		if op == ws.OpText {
			var pf PingFrame
			if err := json.Unmarshal(payload, &pf); err != nil {
				return PingFrame{}, err
			}
			return pf, nil
		}
	}
}

func (p *fakePhone) close() {
	_ = p.conn.Close()
}

func waitUntil(t *testing.T, cond func() bool) {
	t.Helper()
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		if cond() {
			return
		}
		time.Sleep(15 * time.Millisecond)
	}
	t.Fatalf("condition not met before deadline")
}

func TestHubDuplicateAliasesPingEarlyExitPersistenceAndUnregister(t *testing.T) {
	dataFile := filepath.Join(t.TempDir(), "devices.json")
	h, err := New(Options{
		DataFile:       dataFile,
		PingTimeout:    2 * time.Second,
		WSPingInterval: 30 * time.Second,
		WSReadDeadline: 60 * time.Second,
	})
	if err != nil {
		t.Fatalf("hub.New: %v", err)
	}

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		conn, err := ws.Upgrade(w, r)
		if err != nil {
			return
		}
		h.ServeWS(conn)
	}))
	defer srv.Close()

	// Connect two phones with IDENTICAL alias "CN" but distinct deviceIds.
	p1 := connectFakePhone(t, srv.URL)
	defer p1.close()
	p1.sendJSON(t, map[string]any{
		"type":        "register",
		"deviceId":    "dev-1",
		"deviceAlias": "CN",
		"model":       "HUAWEI P40",
		"appVersion":  "1.0.1",
		"sentAt":      time.Now().UnixMilli(),
	})

	p2 := connectFakePhone(t, srv.URL)
	defer p2.close()
	p2.sendJSON(t, map[string]any{
		"type":        "register",
		"deviceId":    "dev-2",
		"deviceAlias": "CN",
		"model":       "Xiaomi 14",
		"appVersion":  "1.0.1",
		"sentAt":      time.Now().UnixMilli(),
	})

	waitUntil(t, func() bool {
		devs := h.ListDevices()
		return len(devs) == 2 && devs[0].Online && devs[1].Online
	})

	// Respond to pings from both phones concurrently.
	errCh := make(chan error, 2)
	go func() {
		pf, err := p1.readPingErr()
		if err != nil {
			errCh <- err
			return
		}
		errCh <- p1.sendJSONErr(map[string]any{
			"type":      "pong",
			"requestId": pf.RequestID,
			"sentAt":    pf.SentAt,
			"repliedAt": time.Now().UnixMilli(),
			"telemetry": Telemetry{
				DeviceID:      "dev-1",
				DeviceAlias:   "CN",
				Model:         "HUAWEI P40",
				AppVersion:    "1.0.1",
				MasterEnabled: true,
				Battery:       BatteryInfo{LevelPercent: 86, IsCharging: true, ChargingSource: "AC"},
			},
		})
	}()
	go func() {
		pf, err := p2.readPingErr()
		if err != nil {
			errCh <- err
			return
		}
		errCh <- p2.sendJSONErr(map[string]any{
			"type":      "pong",
			"requestId": pf.RequestID,
			"sentAt":    pf.SentAt,
			"repliedAt": time.Now().UnixMilli(),
			"telemetry": Telemetry{
				DeviceID:      "dev-2",
				DeviceAlias:   "CN",
				Model:         "Xiaomi 14",
				AppVersion:    "1.0.1",
				MasterEnabled: true,
				Battery:       BatteryInfo{LevelPercent: 72},
			},
		})
	}()

	targets, unmatched := h.ResolveTargets([]string{"cn"})
	if len(targets) != 2 || len(unmatched) != 0 {
		t.Fatalf("ResolveTargets(cn) = %d matched, %v unmatched", len(targets), unmatched)
	}

	start := time.Now()
	results := h.PingDevices(context.Background(), targets, DetailSummary)
	elapsed := time.Since(start)
	for i := 0; i < 2; i++ {
		if err := <-errCh; err != nil {
			t.Fatalf("fake phone reply error: %v", err)
		}
	}
	if elapsed > 1*time.Second {
		t.Fatalf("expected early exit when all online devices reply, took %v", elapsed)
	}
	if len(results) != 2 || !results[0].Online || !results[1].Online {
		t.Fatalf("expected both devices online, got %+v", results)
	}

	// update_meta updates deviceAlias without disconnecting.
	p1.sendJSON(t, map[string]any{
		"type":        "update_meta",
		"deviceId":    "dev-1",
		"deviceAlias": "CN-Main",
		"model":       "HUAWEI P40",
		"appVersion":  "1.0.1",
		"sentAt":      time.Now().UnixMilli(),
	})
	waitUntil(t, func() bool {
		for _, d := range h.ListDevices() {
			if d.DeviceID == "dev-1" && d.DeviceAlias == "CN-Main" && d.Online {
				return true
			}
		}
		return false
	})

	// Unregister p2 -> must be removed from registry & store (NOT reported offline).
	p2.sendJSON(t, map[string]any{
		"type":     "unregister",
		"deviceId": "dev-2",
		"sentAt":   time.Now().UnixMilli(),
	})
	waitUntil(t, func() bool { return len(h.ListDevices()) == 1 })

	// Disconnect p1 ungracefully -> remains persisted as offline.
	p1.close()
	waitUntil(t, func() bool {
		devs := h.ListDevices()
		return len(devs) == 1 && !devs[0].Online
	})

	// Simulate VPS restart by loading a fresh Hub from the same dataFile.
	h2, err := New(Options{DataFile: dataFile})
	if err != nil {
		t.Fatalf("reload hub: %v", err)
	}
	reloaded := h2.ListDevices()
	if len(reloaded) != 1 || reloaded[0].DeviceID != "dev-1" || reloaded[0].DeviceAlias != "CN-Main" || reloaded[0].Online {
		t.Fatalf("unexpected reloaded devices: %+v", reloaded)
	}
	if reloaded[0].LastTelemetry == nil || reloaded[0].LastTelemetry.Battery.LevelPercent != 86 {
		t.Fatalf("expected persisted LastTelemetry battery=86, got %+v", reloaded[0].LastTelemetry)
	}

	// Forget removes the offline device.
	fg := h2.ForgetDevices([]string{"CN-Main", "Missing"})
	if len(fg.Removed) != 1 || fg.Removed[0].DeviceID != "dev-1" {
		t.Fatalf("unexpected Forget Removed: %+v", fg.Removed)
	}
	if len(fg.NotFound) != 1 || fg.NotFound[0] != "Missing" {
		t.Fatalf("unexpected Forget NotFound: %+v", fg.NotFound)
	}
	if len(h2.ListDevices()) != 0 {
		t.Fatalf("expected 0 devices after Forget")
	}
}

func TestHubPingTimeoutAndForgetOnlineRefused(t *testing.T) {
	dataFile := filepath.Join(t.TempDir(), "devices.json")
	h, err := New(Options{
		DataFile:    dataFile,
		PingTimeout: 150 * time.Millisecond,
	})
	if err != nil {
		t.Fatalf("hub.New: %v", err)
	}

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		conn, err := ws.Upgrade(w, r)
		if err != nil {
			return
		}
		h.ServeWS(conn)
	}))
	defer srv.Close()

	// Phone connects & registers, but ignores ping frames to trigger timeout.
	p := connectFakePhone(t, srv.URL)
	defer p.close()
	p.sendJSON(t, map[string]any{
		"type":        "register",
		"deviceId":    "dev-timeout",
		"deviceAlias": "US",
		"model":       "Pixel 7",
		"appVersion":  "1.0.1",
		"sentAt":      time.Now().UnixMilli(),
	})
	waitUntil(t, func() bool {
		devs := h.ListDevices()
		return len(devs) == 1 && devs[0].Online
	})

	targets := h.ListDevices()
	results := h.PingDevices(context.Background(), targets, DetailFull)
	if len(results) != 1 || results[0].Online || !results[0].TimedOut {
		t.Fatalf("expected TimedOut offline result, got %+v", results)
	}

	// Forget must refuse while device is still connected online.
	fg := h.ForgetDevices([]string{"US"})
	if len(fg.Removed) != 0 || len(fg.StillOnline) != 1 {
		t.Fatalf("expected online device to be refused by Forget, got %+v", fg)
	}
}

func TestHubStaleUnregisterDoesNotClobberNewSession(t *testing.T) {
	h, err := New(Options{DataFile: filepath.Join(t.TempDir(), "devices.json")})
	if err != nil {
		t.Fatalf("hub.New: %v", err)
	}

	staleSess := &clientSession{deviceID: "dev-1"}
	activeSess := &clientSession{deviceID: "dev-1"}

	h.mu.Lock()
	h.devices["dev-1"] = &DeviceRecord{DeviceID: "dev-1", DeviceAlias: "CN", Model: "P40"}
	h.sessions["dev-1"] = activeSess
	h.mu.Unlock()

	// Stale session attempting unregister must NOT delete the active device or session.
	h.unregisterDevice("dev-1", staleSess)

	devs := h.ListDevices()
	if len(devs) != 1 || devs[0].DeviceID != "dev-1" || !devs[0].Online {
		t.Fatalf("stale unregister clobbered active session: %+v", devs)
	}

	// Active session unregistering removes both session and device record.
	h.unregisterDevice("dev-1", activeSess)
	if len(h.ListDevices()) != 0 {
		t.Fatalf("expected device removed when active session unregisters")
	}
}
