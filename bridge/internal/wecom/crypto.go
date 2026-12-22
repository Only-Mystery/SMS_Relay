package wecom

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/sha1"
	"crypto/subtle"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"sort"
	"strings"
)

const (
	pkcs7BlockSize = 32
	randomPrefixSz = 16
	msgLenFieldSz  = 4
)

var (
	ErrInvalidSignature = errors.New("wecom: invalid msg_signature")
	ErrInvalidPadding   = errors.New("wecom: invalid PKCS#7 padding")
	ErrInvalidPayload   = errors.New("wecom: invalid decrypted payload")
	ErrReceiveIDMismatch = errors.New("wecom: receiveId mismatch")
)

// Crypto implements WeCom callback signature verification and AES-256-CBC message encryption/decryption.
type Crypto struct {
	token  string
	corpID string
	aesKey []byte
	iv     []byte
}

// NewCrypto initializes a WeCom Crypto helper from token, 43-char EncodingAESKey, and CorpID.
func NewCrypto(token, encodingAESKey, corpID string) (*Crypto, error) {
	token = strings.TrimSpace(token)
	corpID = strings.TrimSpace(corpID)
	keyStr := strings.TrimRight(strings.TrimSpace(encodingAESKey), "=")

	if token == "" {
		return nil, errors.New("wecom: token is required")
	}
	if corpID == "" {
		return nil, errors.New("wecom: corpID is required")
	}
	if len(keyStr) != 43 {
		return nil, fmt.Errorf("wecom: EncodingAESKey must be 43 characters, got %d", len(keyStr))
	}

	aesKey, err := base64.StdEncoding.DecodeString(keyStr + "=")
	if err != nil {
		return nil, fmt.Errorf("wecom: decode EncodingAESKey: %w", err)
	}
	if len(aesKey) != 32 {
		return nil, fmt.Errorf("wecom: decoded AES key must be 32 bytes, got %d", len(aesKey))
	}

	iv := make([]byte, aes.BlockSize)
	copy(iv, aesKey[:aes.BlockSize])

	return &Crypto{
		token:  token,
		corpID: corpID,
		aesKey: aesKey,
		iv:     iv,
	}, nil
}

// ComputeSignature computes SHA1(sort(token, timestamp, nonce, encrypt)).
func (c *Crypto) ComputeSignature(timestamp, nonce, encrypt string) string {
	parts := []string{c.token, timestamp, nonce, encrypt}
	sort.Strings(parts)
	sum := sha1.Sum([]byte(strings.Join(parts, "")))
	return hex.EncodeToString(sum[:])
}

// VerifySignature checks msg_signature in constant time.
func (c *Crypto) VerifySignature(msgSignature, timestamp, nonce, encrypt string) bool {
	if msgSignature == "" {
		return false
	}
	expected := c.ComputeSignature(timestamp, nonce, encrypt)
	got := strings.ToLower(strings.TrimSpace(msgSignature))
	return subtle.ConstantTimeCompare([]byte(expected), []byte(got)) == 1
}

// Decrypt decrypts a Base64 AES-256-CBC WeCom ciphertext, removes PKCS#7 (32-byte) padding,
// validates ReceiveId == CorpID, and returns the embedded plaintext message bytes.
func (c *Crypto) Decrypt(encryptBase64 string) ([]byte, error) {
	ciphertext, err := base64.StdEncoding.DecodeString(strings.TrimSpace(encryptBase64))
	if err != nil {
		return nil, fmt.Errorf("wecom: base64 decode: %w", err)
	}
	if len(ciphertext) == 0 || len(ciphertext)%aes.BlockSize != 0 {
		return nil, ErrInvalidPayload
	}

	block, err := aes.NewCipher(c.aesKey)
	if err != nil {
		return nil, fmt.Errorf("wecom: create AES cipher: %w", err)
	}

	plain := make([]byte, len(ciphertext))
	cipher.NewCBCDecrypter(block, c.iv).CryptBlocks(plain, ciphertext)

	unpadded, err := pkcs7Unpad(plain, pkcs7BlockSize)
	if err != nil {
		return nil, err
	}

	headerSize := randomPrefixSz + msgLenFieldSz
	if len(unpadded) < headerSize {
		return nil, ErrInvalidPayload
	}

	msgLen := binary.BigEndian.Uint32(unpadded[randomPrefixSz:headerSize])
	endOffset := uint64(headerSize) + uint64(msgLen)
	if endOffset > uint64(len(unpadded)) {
		return nil, ErrInvalidPayload
	}

	msg := make([]byte, msgLen)
	copy(msg, unpadded[headerSize:endOffset])

	receiveID := unpadded[endOffset:]
	if subtle.ConstantTimeCompare(receiveID, []byte(c.corpID)) != 1 {
		return nil, ErrReceiveIDMismatch
	}

	return msg, nil
}

// Encrypt encrypts plaintext into WeCom's Base64 AES-256-CBC format.
func (c *Crypto) Encrypt(msg []byte) (string, error) {
	var randPrefix [randomPrefixSz]byte
	if _, err := io.ReadFull(rand.Reader, randPrefix[:]); err != nil {
		return "", fmt.Errorf("wecom: generate random prefix: %w", err)
	}

	var lenBuf [msgLenFieldSz]byte
	binary.BigEndian.PutUint32(lenBuf[:], uint32(len(msg)))

	var raw bytes.Buffer
	raw.Grow(randomPrefixSz + msgLenFieldSz + len(msg) + len(c.corpID) + pkcs7BlockSize)
	raw.Write(randPrefix[:])
	raw.Write(lenBuf[:])
	raw.Write(msg)
	raw.WriteString(c.corpID)

	padded := pkcs7Pad(raw.Bytes(), pkcs7BlockSize)

	block, err := aes.NewCipher(c.aesKey)
	if err != nil {
		return "", fmt.Errorf("wecom: create AES cipher: %w", err)
	}

	ciphertext := make([]byte, len(padded))
	cipher.NewCBCEncrypter(block, c.iv).CryptBlocks(ciphertext, padded)
	return base64.StdEncoding.EncodeToString(ciphertext), nil
}

func pkcs7Pad(data []byte, blockSize int) []byte {
	pad := blockSize - (len(data) % blockSize)
	if pad == 0 {
		pad = blockSize
	}
	out := make([]byte, len(data)+pad)
	copy(out, data)
	for i := len(data); i < len(out); i++ {
		out[i] = byte(pad)
	}
	return out
}

func pkcs7Unpad(data []byte, blockSize int) ([]byte, error) {
	if len(data) == 0 {
		return nil, ErrInvalidPadding
	}
	pad := int(data[len(data)-1])
	if pad < 1 || pad > blockSize || pad > len(data) {
		return nil, ErrInvalidPadding
	}
	for i := len(data) - pad; i < len(data); i++ {
		if data[i] != byte(pad) {
			return nil, ErrInvalidPadding
		}
	}
	return data[:len(data)-pad], nil
}
