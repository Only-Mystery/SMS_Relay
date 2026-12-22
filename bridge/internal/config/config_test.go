package config

import (
	"testing"
	"time"
)

func baseEnv() map[string]string {
	return map[string]string{
		"BRIDGE_SECRET":          "super-secret-token",
		"WECOM_CORP_ID":          "ww1234567890",
		"WECOM_AGENT_ID":         "1000002",
		"WECOM_SECRET":           "wecom-app-secret",
		"WECOM_TOKEN":            "callback-token",
		"WECOM_ENCODING_AES_KEY": "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG",
	}
}

func mapLookup(m map[string]string) func(string) (string, bool) {
	return func(k string) (string, bool) {
		v, ok := m[k]
		return v, ok
	}
}

func TestLoadDefaults(t *testing.T) {
	cfg, err := LoadFromLookup(mapLookup(baseEnv()))
	if err != nil {
		t.Fatalf("LoadFromLookup failed: %v", err)
	}
	if cfg.ListenAddr != DefaultListenAddr {
		t.Errorf("ListenAddr = %q, want %q", cfg.ListenAddr, DefaultListenAddr)
	}
	if cfg.DataFile != DefaultDataFile {
		t.Errorf("DataFile = %q, want %q", cfg.DataFile, DefaultDataFile)
	}
	if cfg.PingTimeout != 3*time.Second {
		t.Errorf("PingTimeout = %v, want 3s", cfg.PingTimeout)
	}
	if cfg.WeComAPIBase != DefaultWeComAPIBase {
		t.Errorf("WeComAPIBase = %q, want %q", cfg.WeComAPIBase, DefaultWeComAPIBase)
	}
	if cfg.Location == nil {
		t.Fatalf("Location should never be nil")
	}
	_, offset := time.Date(2026, 12, 22, 12, 0, 0, 0, cfg.Location).Zone()
	if offset != 8*3600 {
		t.Errorf("default timezone offset = %d, want %d", offset, 8*3600)
	}
	if !cfg.IsUserAllowed("anyone") {
		t.Errorf("expected all users allowed when WECOM_ALLOWED_USERS is empty")
	}
}

func TestLoadCustomAndAllowedUsers(t *testing.T) {
	env := baseEnv()
	env["BRIDGE_LISTEN_ADDR"] = "127.0.0.1:9000"
	env["BRIDGE_DATA_FILE"] = "/var/lib/smsrelay/devices.json"
	env["BRIDGE_PING_TIMEOUT_MS"] = "4500"
	env["WECOM_API_BASE_URL"] = "https://proxy.example.com///"
	env["WECOM_ALLOWED_USERS"] = " alice , bob ,, charlie "
	env["TZ"] = "UTC"

	cfg, err := LoadFromLookup(mapLookup(env))
	if err != nil {
		t.Fatalf("LoadFromLookup failed: %v", err)
	}
	if cfg.ListenAddr != "127.0.0.1:9000" {
		t.Errorf("ListenAddr = %q", cfg.ListenAddr)
	}
	if cfg.PingTimeout != 4500*time.Millisecond {
		t.Errorf("PingTimeout = %v", cfg.PingTimeout)
	}
	if cfg.WeComAPIBase != "https://proxy.example.com" {
		t.Errorf("WeComAPIBase = %q", cfg.WeComAPIBase)
	}
	if !cfg.IsUserAllowed("alice") || !cfg.IsUserAllowed("bob") || !cfg.IsUserAllowed("charlie") {
		t.Errorf("expected configured users to be allowed")
	}
	if cfg.IsUserAllowed("mallory") {
		t.Errorf("expected unconfigured user to be rejected")
	}
	if cfg.Location != time.UTC {
		t.Errorf("expected UTC location, got %v", cfg.Location)
	}
}

func TestLoadValidationErrors(t *testing.T) {
	t.Run("missing required", func(t *testing.T) {
		if _, err := LoadFromLookup(mapLookup(map[string]string{})); err == nil {
			t.Fatalf("expected error for missing required env vars")
		}
	})

	t.Run("invalid ping timeout", func(t *testing.T) {
		env := baseEnv()
		env["BRIDGE_PING_TIMEOUT_MS"] = "-10"
		if _, err := LoadFromLookup(mapLookup(env)); err == nil {
			t.Fatalf("expected error for negative BRIDGE_PING_TIMEOUT_MS")
		}
	})

	t.Run("invalid agent id", func(t *testing.T) {
		env := baseEnv()
		env["WECOM_AGENT_ID"] = "abc"
		if _, err := LoadFromLookup(mapLookup(env)); err == nil {
			t.Fatalf("expected error for non-integer WECOM_AGENT_ID")
		}
	})
}
