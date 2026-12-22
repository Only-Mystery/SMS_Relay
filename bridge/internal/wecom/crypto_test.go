package wecom

import (
	"bytes"
	"encoding/base64"
	"errors"
	"strings"
	"testing"
)

const (
	testToken  = "QDG6eK"
	testAESKey = "jWmYm7qr5nMoAUwZRjGtBxmz3KA1tkAj3ykkR6q2B2C"
	testCorpID = "wx5823bf96d3bd56c7"
)

func TestCryptoSignatureAndRoundTrip(t *testing.T) {
	c, err := NewCrypto(testToken, testAESKey, testCorpID)
	if err != nil {
		t.Fatalf("NewCrypto failed: %v", err)
	}

	payload := []byte(`<xml><ToUserName><![CDATA[wx5823bf96d3bd56c7]]></ToUserName><FromUserName><![CDATA[zhangsan]]></FromUserName><MsgType><![CDATA[text]]></MsgType><Content><![CDATA[Ping]]></Content><MsgId>123456789</MsgId></xml>`)
	encrypted, err := c.Encrypt(payload)
	if err != nil {
		t.Fatalf("Encrypt failed: %v", err)
	}

	ts := "1766401200"
	nonce := "987654321"
	sig := c.ComputeSignature(ts, nonce, encrypted)
	if !c.VerifySignature(sig, ts, nonce, encrypted) {
		t.Fatalf("VerifySignature returned false for valid signature")
	}
	if !c.VerifySignature(strings.ToUpper(sig), ts, nonce, encrypted) {
		t.Fatalf("VerifySignature should accept uppercase hex")
	}
	if c.VerifySignature("0000000000000000000000000000000000000000", ts, nonce, encrypted) {
		t.Fatalf("VerifySignature accepted wrong signature")
	}

	decrypted, err := c.Decrypt(encrypted)
	if err != nil {
		t.Fatalf("Decrypt failed: %v", err)
	}
	if !bytes.Equal(decrypted, payload) {
		t.Fatalf("decrypted mismatch:\ngot:  %q\nwant: %q", decrypted, payload)
	}
}

func TestCryptoReceiveIDMismatch(t *testing.T) {
	sender, err := NewCrypto(testToken, testAESKey, "ww_other_corp")
	if err != nil {
		t.Fatalf("NewCrypto sender: %v", err)
	}
	receiver, err := NewCrypto(testToken, testAESKey, testCorpID)
	if err != nil {
		t.Fatalf("NewCrypto receiver: %v", err)
	}

	enc, err := sender.Encrypt([]byte("hello"))
	if err != nil {
		t.Fatalf("Encrypt: %v", err)
	}

	_, err = receiver.Decrypt(enc)
	if !errors.Is(err, ErrReceiveIDMismatch) {
		t.Fatalf("expected ErrReceiveIDMismatch, got %v", err)
	}
}

func TestCryptoInvalidInputs(t *testing.T) {
	if _, err := NewCrypto(testToken, "too-short", testCorpID); err == nil {
		t.Fatalf("expected error for short EncodingAESKey")
	}

	c, err := NewCrypto(testToken, testAESKey, testCorpID)
	if err != nil {
		t.Fatalf("NewCrypto: %v", err)
	}

	if _, err := c.Decrypt("not-valid-base64!!!"); err == nil {
		t.Fatalf("expected error for invalid base64")
	}

	// Non-multiple of 16 bytes
	shortCipher := base64.StdEncoding.EncodeToString([]byte("short"))
	if _, err := c.Decrypt(shortCipher); !errors.Is(err, ErrInvalidPayload) {
		t.Fatalf("expected ErrInvalidPayload, got %v", err)
	}
}

func TestCryptoPaddingBoundaries(t *testing.T) {
	c, err := NewCrypto(testToken, testAESKey, testCorpID)
	if err != nil {
		t.Fatalf("NewCrypto: %v", err)
	}
	// Test lengths spanning multiple 32-byte PKCS#7 block boundaries.
	for size := 0; size <= 96; size++ {
		msg := bytes.Repeat([]byte("A"), size)
		enc, err := c.Encrypt(msg)
		if err != nil {
			t.Fatalf("Encrypt size %d: %v", size, err)
		}
		dec, err := c.Decrypt(enc)
		if err != nil {
			t.Fatalf("Decrypt size %d: %v", size, err)
		}
		if !bytes.Equal(dec, msg) {
			t.Fatalf("mismatch at size %d", size)
		}
	}
}
