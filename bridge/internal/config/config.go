package config

import (
	"errors"
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

const (
	DefaultListenAddr    = ":8787"
	DefaultDataFile      = "./data/devices.json"
	DefaultPingTimeoutMs = 3000
	DefaultWeComAPIBase  = "https://qyapi.weixin.qq.com"
	DefaultTimezone      = "Asia/Shanghai"
)

// Config holds all runtime configuration loaded from environment variables.
type Config struct {
	ListenAddr     string
	BridgeSecret   string
	DataFile       string
	PingTimeout    time.Duration
	WeComCorpID    string
	WeComAgentID   int
	WeComSecret    string
	WeComToken     string
	WeComAESKey    string
	WeComAPIBase   string
	AllowedUsers   map[string]struct{}
	Location       *time.Location
	TimezoneName   string
}

// Load reads configuration from process environment variables and validates required fields.
func Load() (Config, error) {
	return LoadFromLookup(os.LookupEnv)
}

// LoadFromLookup reads configuration using a custom env lookup function (for testing).
func LoadFromLookup(lookup func(string) (string, bool)) (Config, error) {
	get := func(key string) string {
		v, _ := lookup(key)
		return strings.TrimSpace(v)
	}

	listenAddr := get("BRIDGE_LISTEN_ADDR")
	if listenAddr == "" {
		listenAddr = DefaultListenAddr
	}

	dataFile := get("BRIDGE_DATA_FILE")
	if dataFile == "" {
		dataFile = DefaultDataFile
	}

	pingTimeoutMs := DefaultPingTimeoutMs
	if raw := get("BRIDGE_PING_TIMEOUT_MS"); raw != "" {
		n, err := strconv.Atoi(raw)
		if err != nil || n <= 0 {
			return Config{}, fmt.Errorf("invalid BRIDGE_PING_TIMEOUT_MS %q: must be positive integer", raw)
		}
		pingTimeoutMs = n
	}

	apiBase := get("WECOM_API_BASE_URL")
	if apiBase == "" {
		apiBase = DefaultWeComAPIBase
	}
	apiBase = strings.TrimRight(apiBase, "/")

	agentIDStr := get("WECOM_AGENT_ID")
	var agentID int
	if agentIDStr != "" {
		n, err := strconv.Atoi(agentIDStr)
		if err != nil || n <= 0 {
			return Config{}, fmt.Errorf("invalid WECOM_AGENT_ID %q: must be positive integer", agentIDStr)
		}
		agentID = n
	}

	allowedUsers := parseCSVSet(get("WECOM_ALLOWED_USERS"))

	tzName := get("TZ")
	if tzName == "" {
		tzName = DefaultTimezone
	}
	loc := loadLocationWithFallback(tzName)

	cfg := Config{
		ListenAddr:   listenAddr,
		BridgeSecret: get("BRIDGE_SECRET"),
		DataFile:     dataFile,
		PingTimeout:  time.Duration(pingTimeoutMs) * time.Millisecond,
		WeComCorpID:  get("WECOM_CORP_ID"),
		WeComAgentID: agentID,
		WeComSecret:  get("WECOM_SECRET"),
		WeComToken:   get("WECOM_TOKEN"),
		WeComAESKey:  get("WECOM_ENCODING_AES_KEY"),
		WeComAPIBase: apiBase,
		AllowedUsers: allowedUsers,
		Location:     loc,
		TimezoneName: tzName,
	}

	if err := cfg.Validate(); err != nil {
		return Config{}, err
	}
	return cfg, nil
}

// Validate checks that all mandatory secrets and identifiers are present.
func (c Config) Validate() error {
	var missing []string
	if c.BridgeSecret == "" {
		missing = append(missing, "BRIDGE_SECRET")
	}
	if c.WeComCorpID == "" {
		missing = append(missing, "WECOM_CORP_ID")
	}
	if c.WeComAgentID <= 0 {
		missing = append(missing, "WECOM_AGENT_ID")
	}
	if c.WeComSecret == "" {
		missing = append(missing, "WECOM_SECRET")
	}
	if c.WeComToken == "" {
		missing = append(missing, "WECOM_TOKEN")
	}
	if c.WeComAESKey == "" {
		missing = append(missing, "WECOM_ENCODING_AES_KEY")
	}
	if len(missing) > 0 {
		return errors.New("missing required environment variables: " + strings.Join(missing, ", "))
	}
	return nil
}

// IsUserAllowed reports whether the WeCom UserID is permitted to execute commands.
// When WECOM_ALLOWED_USERS is empty, all users are permitted.
func (c Config) IsUserAllowed(userID string) bool {
	if len(c.AllowedUsers) == 0 {
		return true
	}
	_, ok := c.AllowedUsers[strings.TrimSpace(userID)]
	return ok
}

func parseCSVSet(raw string) map[string]struct{} {
	result := make(map[string]struct{})
	if raw == "" {
		return result
	}
	for _, part := range strings.Split(raw, ",") {
		item := strings.TrimSpace(part)
		if item != "" {
			result[item] = struct{}{}
		}
	}
	return result
}

// loadLocationWithFallback loads the named timezone and falls back to UTC+8
// (Asia/Shanghai) if tzdata is unavailable (e.g. Windows or minimal containers).
func loadLocationWithFallback(tzName string) *time.Location {
	if loc, err := time.LoadLocation(tzName); err == nil {
		return loc
	}
	if strings.EqualFold(tzName, "UTC") {
		return time.UTC
	}
	return time.FixedZone("Asia/Shanghai", 8*3600)
}
