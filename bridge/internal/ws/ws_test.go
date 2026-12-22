package ws

import (
	"bufio"
	"bytes"
	"encoding/binary"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

// minimalTestClient speaks RFC 6455 client framing over raw TCP for pure-stdlib testing.
type minimalTestClient struct {
	conn net.Conn
	br   *bufio.Reader
}

func dialTestWS(t *testing.T, serverURL, bearer string) (*minimalTestClient, *http.Response) {
	t.Helper()
	addr := strings.TrimPrefix(serverURL, "http://")
	conn, err := net.DialTimeout("tcp", addr, 2*time.Second)
	if err != nil {
		t.Fatalf("dial %s: %v", addr, err)
	}

	key := "dGhlIHNhbXBsZSBub25jZQ=="
	var req bytes.Buffer
	req.WriteString("GET /ws HTTP/1.1\r\n")
	req.WriteString("Host: " + addr + "\r\n")
	req.WriteString("Upgrade: websocket\r\n")
	req.WriteString("Connection: keep-alive, Upgrade\r\n")
	req.WriteString("Sec-WebSocket-Key: " + key + "\r\n")
	req.WriteString("Sec-WebSocket-Version: 13\r\n")
	if bearer != "" {
		req.WriteString("Authorization: Bearer " + bearer + "\r\n")
	}
	req.WriteString("\r\n")

	if _, err := conn.Write(req.Bytes()); err != nil {
		_ = conn.Close()
		t.Fatalf("write handshake: %v", err)
	}

	br := bufio.NewReader(conn)
	resp, err := http.ReadResponse(br, &http.Request{Method: http.MethodGet})
	if err != nil {
		_ = conn.Close()
		t.Fatalf("read handshake response: %v", err)
	}
	return &minimalTestClient{conn: conn, br: br}, resp
}

func (c *minimalTestClient) sendFrame(fin bool, opcode byte, masked bool, payload []byte) error {
	var b0 byte
	if fin {
		b0 |= 0x80
	}
	b0 |= opcode & 0x0F

	var maskBit byte
	if masked {
		maskBit = 0x80
	}

	var buf bytes.Buffer
	buf.WriteByte(b0)

	n := len(payload)
	switch {
	case n < 126:
		buf.WriteByte(maskBit | byte(n))
	case n <= 65535:
		buf.WriteByte(maskBit | 126)
		var ext [2]byte
		binary.BigEndian.PutUint16(ext[:], uint16(n))
		buf.Write(ext[:])
	default:
		buf.WriteByte(maskBit | 127)
		var ext [8]byte
		binary.BigEndian.PutUint64(ext[:], uint64(n))
		buf.Write(ext[:])
	}

	if masked {
		mask := [4]byte{0x37, 0xfa, 0x21, 0x3d}
		buf.Write(mask[:])
		maskedPayload := make([]byte, n)
		for i := range payload {
			maskedPayload[i] = payload[i] ^ mask[i%4]
		}
		buf.Write(maskedPayload)
	} else {
		buf.Write(payload)
	}

	_, err := c.conn.Write(buf.Bytes())
	return err
}

func (c *minimalTestClient) readServerFrame() (opcode byte, payload []byte, err error) {
	var hdr [2]byte
	if _, err = io.ReadFull(c.br, hdr[:]); err != nil {
		return 0, nil, err
	}
	opcode = hdr[0] & 0x0F
	if (hdr[1] & 0x80) != 0 {
		return 0, nil, ErrProtocol // server frames must be unmasked
	}
	n := uint64(hdr[1] & 0x7F)
	switch n {
	case 126:
		var ext [2]byte
		if _, err = io.ReadFull(c.br, ext[:]); err != nil {
			return 0, nil, err
		}
		n = uint64(binary.BigEndian.Uint16(ext[:]))
	case 127:
		var ext [8]byte
		if _, err = io.ReadFull(c.br, ext[:]); err != nil {
			return 0, nil, err
		}
		n = binary.BigEndian.Uint64(ext[:])
	}
	payload = make([]byte, n)
	if n > 0 {
		if _, err = io.ReadFull(c.br, payload); err != nil {
			return 0, nil, err
		}
	}
	return opcode, payload, nil
}

func (c *minimalTestClient) close() {
	_ = c.conn.Close()
}

func TestComputeAcceptKeyRFC6455Vector(t *testing.T) {
	// Official RFC 6455 Section 1.3 test vector.
	got := ComputeAcceptKey("dGhlIHNhbXBsZSBub25jZQ==")
	want := "s3pPLMBiTxaQ9kYGzzhZRbK+xOo="
	if got != want {
		t.Fatalf("ComputeAcceptKey = %q, want %q", got, want)
	}
}

func TestWebSocketAuthHandshakeFragmentsAndControlFrames(t *testing.T) {
	const secret = "bridge-secret-123"
	var activityCount atomic.Int32
	var pongReceived atomic.Int32
	echoDone := make(chan struct{})

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !CheckBearerAuth(r, secret) {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		conn, err := Upgrade(w, r)
		if err != nil {
			return
		}
		defer conn.Close()

		conn.SetActivityHandler(func() { activityCount.Add(1) })
		conn.SetPongHandler(func(p []byte) {
			if string(p) == "hb" {
				pongReceived.Add(1)
			}
		})

		// Send a server Ping to verify client Pong triggers callback.
		_ = conn.WritePing([]byte("hb"))

		for {
			op, data, err := conn.ReadMessage()
			if err != nil {
				close(echoDone)
				return
			}
			if op == OpText {
				if err := conn.WriteText(data); err != nil {
					close(echoDone)
					return
				}
			}
		}
	}))
	defer srv.Close()

	// 1. Missing/invalid Bearer auth -> 401.
	badClient, badResp := dialTestWS(t, srv.URL, "wrong")
	badClient.close()
	if badResp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("bad auth status = %d, want 401", badResp.StatusCode)
	}

	// 2. Valid Bearer auth -> 101 Switching Protocols + RFC accept key.
	client, resp := dialTestWS(t, srv.URL, secret)
	defer client.close()
	if resp.StatusCode != http.StatusSwitchingProtocols {
		t.Fatalf("status = %d, want 101", resp.StatusCode)
	}
	if resp.Header.Get("Sec-WebSocket-Accept") != "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=" {
		t.Fatalf("unexpected Sec-WebSocket-Accept: %q", resp.Header.Get("Sec-WebSocket-Accept"))
	}

	// Receive server Ping and reply with Pong.
	op, payload, err := client.readServerFrame()
	if err != nil || op != OpPing || string(payload) != "hb" {
		t.Fatalf("expected server Ping(hb), got op=%d payload=%q err=%v", op, payload, err)
	}
	if err := client.sendFrame(true, OpPong, true, []byte("hb")); err != nil {
		t.Fatalf("send pong: %v", err)
	}

	// 3. Send fragmented text message with an interleaved client Ping control frame!
	part1 := strings.Repeat("hello-", 30) // > 125 bytes tests 16-bit extended length too
	part2 := "world-🚀"
	if err := client.sendFrame(false, OpText, true, []byte(part1)); err != nil {
		t.Fatalf("send frag 1: %v", err)
	}
	if err := client.sendFrame(true, OpPing, true, []byte("ping-mid")); err != nil {
		t.Fatalf("send interleaved ping: %v", err)
	}
	if err := client.sendFrame(true, OpContinuation, true, []byte(part2)); err != nil {
		t.Fatalf("send frag 2: %v", err)
	}

	// Server should reply with Pong("ping-mid"), then echoed reassembled text.
	op, payload, err = client.readServerFrame()
	if err != nil || op != OpPong || string(payload) != "ping-mid" {
		t.Fatalf("expected Pong(ping-mid), got op=%d payload=%q err=%v", op, payload, err)
	}
	op, payload, err = client.readServerFrame()
	if err != nil || op != OpText || string(payload) != part1+part2 {
		t.Fatalf("expected echoed text len=%d, got op=%d len=%d err=%v", len(part1+part2), op, len(payload), err)
	}

	// 4. Clean Close frame.
	var closePayload [2]byte
	binary.BigEndian.PutUint16(closePayload[:], CloseNormalClosure)
	if err := client.sendFrame(true, OpClose, true, closePayload[:]); err != nil {
		t.Fatalf("send close: %v", err)
	}

	select {
	case <-echoDone:
	case <-time.After(2 * time.Second):
		t.Fatalf("server handler did not exit after Close frame")
	}

	if pongReceived.Load() != 1 {
		t.Errorf("pongReceived = %d, want 1", pongReceived.Load())
	}
	if activityCount.Load() < 4 {
		t.Errorf("activityCount = %d, expected >= 4", activityCount.Load())
	}
}

func TestWebSocketRejectsUnmaskedClientFrame(t *testing.T) {
	errCh := make(chan error, 1)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		conn, err := Upgrade(w, r)
		if err != nil {
			return
		}
		defer conn.Close()
		_, _, readErr := conn.ReadMessage()
		errCh <- readErr
	}))
	defer srv.Close()

	client, resp := dialTestWS(t, srv.URL, "")
	defer client.close()
	if resp.StatusCode != http.StatusSwitchingProtocols {
		t.Fatalf("status = %d, want 101", resp.StatusCode)
	}

	if err := client.sendFrame(true, OpText, false, []byte("unmasked")); err != nil {
		t.Fatalf("send unmasked: %v", err)
	}

	select {
	case err := <-errCh:
		if err != ErrProtocol {
			t.Fatalf("expected ErrProtocol, got %v", err)
		}
	case <-time.After(2 * time.Second):
		t.Fatalf("timed out waiting for unmasked frame rejection")
	}
}
