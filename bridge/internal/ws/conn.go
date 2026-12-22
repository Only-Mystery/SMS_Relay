package ws

import (
	"bufio"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"sync"
	"sync/atomic"
	"time"
	"unicode/utf8"
)

const (
	OpContinuation byte = 0x0
	OpText         byte = 0x1
	OpBinary       byte = 0x2
	OpClose        byte = 0x8
	OpPing         byte = 0x9
	OpPong         byte = 0xA

	CloseNormalClosure   uint16 = 1000
	CloseGoingAway       uint16 = 1001
	CloseProtocolError   uint16 = 1002
	CloseInvalidPayload  uint16 = 1007
	CloseMessageTooBig   uint16 = 1009

	defaultMaxMessageSize = 1 << 20 // 1 MiB
	defaultWriteTimeout   = 10 * time.Second
)

var (
	ErrClosed          = errors.New("ws: connection closed")
	ErrProtocol        = errors.New("ws: protocol error")
	ErrMessageTooLarge = errors.New("ws: message exceeds max size")
)

// CloseError records a close status code and reason received from the peer.
type CloseError struct {
	Code   uint16
	Reason string
}

func (e *CloseError) Error() string {
	return fmt.Sprintf("ws: closed (%d: %s)", e.Code, e.Reason)
}

// Conn represents a server-side RFC 6455 WebSocket connection.
type Conn struct {
	netConn net.Conn
	rw      *bufio.ReadWriter

	writeMu      sync.Mutex
	closed       atomic.Bool
	closeOnce    sync.Once
	writeTimeout time.Duration
	maxMsgSize   int64

	onActivity func()
	onPong     func(payload []byte)
}

func newServerConn(netConn net.Conn, rw *bufio.ReadWriter) *Conn {
	return &Conn{
		netConn:      netConn,
		rw:           rw,
		writeTimeout: defaultWriteTimeout,
		maxMsgSize:   defaultMaxMessageSize,
	}
}

// SetMaxMessageSize overrides the maximum accepted inbound message size in bytes.
func (c *Conn) SetMaxMessageSize(limit int64) {
	if limit > 0 {
		c.maxMsgSize = limit
	}
}

// SetActivityHandler registers a callback invoked whenever any valid WebSocket frame is received.
func (c *Conn) SetActivityHandler(fn func()) {
	c.onActivity = fn
}

// SetPongHandler registers a callback invoked whenever a Pong control frame is received.
func (c *Conn) SetPongHandler(fn func([]byte)) {
	c.onPong = fn
}

// SetReadDeadline sets the read deadline on the underlying network connection.
func (c *Conn) SetReadDeadline(t time.Time) error {
	return c.netConn.SetReadDeadline(t)
}

// RemoteAddr returns the remote network address.
func (c *Conn) RemoteAddr() net.Addr {
	return c.netConn.RemoteAddr()
}

// ReadMessage reads the next complete data message (OpText or OpBinary),
// automatically assembling fragmented frames and responding to Ping/Close control frames.
func (c *Conn) ReadMessage() (byte, []byte, error) {
	var (
		assembling bool
		msgOpcode  byte
		msgBuf     []byte
	)

	for {
		fin, opcode, payload, err := c.readFrame()
		if err != nil {
			return 0, nil, err
		}

		if c.onActivity != nil {
			c.onActivity()
		}

		switch opcode {
		case OpPing:
			if err := c.WritePong(payload); err != nil {
				return 0, nil, err
			}
			continue

		case OpPong:
			if c.onPong != nil {
				c.onPong(payload)
			}
			continue

		case OpClose:
			code := CloseNormalClosure
			reason := ""
			if len(payload) >= 2 {
				code = binary.BigEndian.Uint16(payload[:2])
				reason = string(payload[2:])
			}
			_ = c.WriteClose(code, "")
			_ = c.Close()
			return 0, nil, &CloseError{Code: code, Reason: reason}

		case OpText, OpBinary:
			if assembling {
				_ = c.WriteClose(CloseProtocolError, "unexpected data frame during fragmentation")
				_ = c.Close()
				return 0, nil, ErrProtocol
			}
			if fin {
				if opcode == OpText && !utf8.Valid(payload) {
					_ = c.WriteClose(CloseInvalidPayload, "invalid utf-8")
					_ = c.Close()
					return 0, nil, ErrProtocol
				}
				return opcode, payload, nil
			}
			assembling = true
			msgOpcode = opcode
			msgBuf = append(msgBuf[:0], payload...)

		case OpContinuation:
			if !assembling {
				_ = c.WriteClose(CloseProtocolError, "unexpected continuation frame")
				_ = c.Close()
				return 0, nil, ErrProtocol
			}
			if int64(len(msgBuf))+int64(len(payload)) > c.maxMsgSize {
				_ = c.WriteClose(CloseMessageTooBig, "message too large")
				_ = c.Close()
				return 0, nil, ErrMessageTooLarge
			}
			msgBuf = append(msgBuf, payload...)
			if fin {
				if msgOpcode == OpText && !utf8.Valid(msgBuf) {
					_ = c.WriteClose(CloseInvalidPayload, "invalid utf-8")
					_ = c.Close()
					return 0, nil, ErrProtocol
				}
				return msgOpcode, msgBuf, nil
			}

		default:
			_ = c.WriteClose(CloseProtocolError, "unknown opcode")
			_ = c.Close()
			return 0, nil, ErrProtocol
		}
	}
}

func (c *Conn) readFrame() (fin bool, opcode byte, payload []byte, err error) {
	var header [2]byte
	if _, err = io.ReadFull(c.rw.Reader, header[:]); err != nil {
		return false, 0, nil, err
	}

	fin = (header[0] & 0x80) != 0
	rsv := header[0] & 0x70
	opcode = header[0] & 0x0F

	if rsv != 0 {
		_ = c.WriteClose(CloseProtocolError, "non-zero RSV bits")
		_ = c.Close()
		return false, 0, nil, ErrProtocol
	}

	masked := (header[1] & 0x80) != 0
	if !masked {
		// RFC 6455 section 5.1: client-to-server frames MUST be masked.
		_ = c.WriteClose(CloseProtocolError, "client frame must be masked")
		_ = c.Close()
		return false, 0, nil, ErrProtocol
	}

	payloadLen := uint64(header[1] & 0x7F)
	switch payloadLen {
	case 126:
		var ext [2]byte
		if _, err = io.ReadFull(c.rw.Reader, ext[:]); err != nil {
			return false, 0, nil, err
		}
		payloadLen = uint64(binary.BigEndian.Uint16(ext[:]))
	case 127:
		var ext [8]byte
		if _, err = io.ReadFull(c.rw.Reader, ext[:]); err != nil {
			return false, 0, nil, err
		}
		if (ext[0] & 0x80) != 0 {
			_ = c.WriteClose(CloseProtocolError, "invalid 64-bit length")
			_ = c.Close()
			return false, 0, nil, ErrProtocol
		}
		payloadLen = binary.BigEndian.Uint64(ext[:])
	}

	// Control frames (opcode >= 0x8) MUST NOT be fragmented and payload <= 125 bytes.
	if opcode >= 0x8 {
		if !fin || payloadLen > 125 {
			_ = c.WriteClose(CloseProtocolError, "invalid control frame")
			_ = c.Close()
			return false, 0, nil, ErrProtocol
		}
	}

	if payloadLen > uint64(c.maxMsgSize) {
		_ = c.WriteClose(CloseMessageTooBig, "frame too large")
		_ = c.Close()
		return false, 0, nil, ErrMessageTooLarge
	}

	var maskKey [4]byte
	if _, err = io.ReadFull(c.rw.Reader, maskKey[:]); err != nil {
		return false, 0, nil, err
	}

	payload = make([]byte, payloadLen)
	if payloadLen > 0 {
		if _, err = io.ReadFull(c.rw.Reader, payload); err != nil {
			return false, 0, nil, err
		}
		for i := range payload {
			payload[i] ^= maskKey[i%4]
		}
	}

	return fin, opcode, payload, nil
}

// WriteText sends an unmasked RFC 6455 text frame to the client.
func (c *Conn) WriteText(data []byte) error {
	return c.writeFrame(OpText, data)
}

// WritePing sends an unmasked RFC 6455 Ping control frame.
func (c *Conn) WritePing(payload []byte) error {
	if len(payload) > 125 {
		payload = payload[:125]
	}
	return c.writeFrame(OpPing, payload)
}

// WritePong sends an unmasked RFC 6455 Pong control frame.
func (c *Conn) WritePong(payload []byte) error {
	if len(payload) > 125 {
		payload = payload[:125]
	}
	return c.writeFrame(OpPong, payload)
}

// WriteClose sends an RFC 6455 Close control frame with a status code and optional UTF-8 reason.
func (c *Conn) WriteClose(code uint16, reason string) error {
	if len(reason) > 123 {
		reason = reason[:123]
	}
	payload := make([]byte, 2+len(reason))
	binary.BigEndian.PutUint16(payload[:2], code)
	copy(payload[2:], reason)
	return c.writeFrame(OpClose, payload)
}

func (c *Conn) writeFrame(opcode byte, payload []byte) error {
	c.writeMu.Lock()
	defer c.writeMu.Unlock()

	if c.closed.Load() {
		return ErrClosed
	}

	if c.writeTimeout > 0 {
		_ = c.netConn.SetWriteDeadline(time.Now().Add(c.writeTimeout))
	}

	var header [10]byte
	header[0] = 0x80 | (opcode & 0x0F) // FIN=1, RSV=0
	n := len(payload)
	headerLen := 2

	switch {
	case n < 126:
		header[1] = byte(n) // Mask=0 for server-to-client frames
	case n <= 65535:
		header[1] = 126
		binary.BigEndian.PutUint16(header[2:4], uint16(n))
		headerLen = 4
	default:
		header[1] = 127
		binary.BigEndian.PutUint64(header[2:10], uint64(n))
		headerLen = 10
	}

	if _, err := c.rw.Writer.Write(header[:headerLen]); err != nil {
		return err
	}
	if n > 0 {
		if _, err := c.rw.Writer.Write(payload); err != nil {
			return err
		}
	}
	return c.rw.Writer.Flush()
}

// Close closes the underlying network connection safely and idempotently.
func (c *Conn) Close() error {
	var err error
	c.closeOnce.Do(func() {
		c.closed.Store(true)
		err = c.netConn.Close()
	})
	return err
}
