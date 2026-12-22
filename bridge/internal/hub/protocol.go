package hub

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
)

const (
	TypeRegister   = "register"
	TypeUpdateMeta = "update_meta"
	TypeUnregister = "unregister"
	TypePing       = "ping"
	TypePong       = "pong"

	DetailSummary = "summary"
	DetailFull    = "full"
)

// InboundFrame represents any JSON message sent from Android client to Bridge.
type InboundFrame struct {
	Type        string     `json:"type"`
	DeviceID    string     `json:"deviceId,omitempty"`
	DeviceAlias string     `json:"deviceAlias,omitempty"`
	Model       string     `json:"model,omitempty"`
	AppVersion  string     `json:"appVersion,omitempty"`
	RequestID   string     `json:"requestId,omitempty"`
	SentAt      int64      `json:"sentAt,omitempty"`
	RepliedAt   int64      `json:"repliedAt,omitempty"`
	Telemetry   *Telemetry `json:"telemetry,omitempty"`
}

// PingFrame is sent from Bridge to Phone over WebSocket.
type PingFrame struct {
	Type      string `json:"type"`
	RequestID string `json:"requestId"`
	Detail    string `json:"detail"`
	SentAt    int64  `json:"sentAt"`
}

// Telemetry matches the exact wire protocol produced by Android TelemetryCollector.
type Telemetry struct {
	DeviceID       string         `json:"deviceId"`
	DeviceAlias    string         `json:"deviceAlias"`
	Model          string         `json:"model"`
	AppVersion     string         `json:"appVersion"`
	MasterEnabled  bool           `json:"masterEnabled"`
	ServiceRunning bool           `json:"serviceRunning"`
	UptimeSeconds  int64          `json:"uptimeSeconds"`
	Battery        BatteryInfo    `json:"battery"`
	Network        NetworkInfo    `json:"network"`
	Sims           []SimInfo      `json:"sims"`
	TodayStats     TodayStatsInfo `json:"todayStats"`
	Health         HealthInfo     `json:"health"`
}

// BatteryInfo describes battery level, charging state, source, and optional temperature.
type BatteryInfo struct {
	LevelPercent       int      `json:"levelPercent"`
	IsCharging         bool     `json:"isCharging"`
	ChargingSource     string   `json:"chargingSource"`
	TemperatureCelsius *float64 `json:"temperatureCelsius"`
}

// NetworkInfo describes active network transport and connectivity.
type NetworkInfo struct {
	Type      string `json:"type"`
	Connected bool   `json:"connected"`
}

// SimInfo describes a single SIM slot state and cellular generation.
type SimInfo struct {
	SlotIndex   int    `json:"slotIndex"`
	DisplayName string `json:"displayName"`
	CarrierName string `json:"carrierName"`
	SimState    string `json:"simState"`
	NetworkType string `json:"networkType"`
	Active      bool   `json:"active"`
}

// TodayStatsInfo describes today's forwarding summary counters.
type TodayStatsInfo struct {
	Total         int    `json:"total"`
	Success       int    `json:"success"`
	Failed        int    `json:"failed"`
	LastSuccessAt *int64 `json:"lastSuccessAt"`
}

// HealthInfo describes capture health, keepalive status, and active warnings.
type HealthInfo struct {
	TripleCaptureActive          bool     `json:"tripleCaptureActive"`
	NotificationListenerEnabled  bool     `json:"notificationListenerEnabled"`
	IgnoringBatteryOptimizations bool     `json:"ignoringBatteryOptimizations"`
	ScreenOffKeepAlive           bool     `json:"screenOffKeepAlive"`
	IsPowerSaveMode              bool     `json:"isPowerSaveMode"`
	EnabledChannelCount          int      `json:"enabledChannelCount"`
	Warnings                     []string `json:"warnings"`
}

// Clone returns a deep copy of Telemetry so callers can read it without locking.
func (t *Telemetry) Clone() *Telemetry {
	if t == nil {
		return nil
	}
	cp := *t
	if t.Battery.TemperatureCelsius != nil {
		v := *t.Battery.TemperatureCelsius
		cp.Battery.TemperatureCelsius = &v
	}
	if t.TodayStats.LastSuccessAt != nil {
		v := *t.TodayStats.LastSuccessAt
		cp.TodayStats.LastSuccessAt = &v
	}
	if t.Sims != nil {
		cp.Sims = make([]SimInfo, len(t.Sims))
		copy(cp.Sims, t.Sims)
	}
	if t.Health.Warnings != nil {
		cp.Health.Warnings = make([]string, len(t.Health.Warnings))
		copy(cp.Health.Warnings, t.Health.Warnings)
	}
	return &cp
}

func marshalJSON(v any) ([]byte, error) {
	return json.Marshal(v)
}

func newUUIDv4() string {
	var b [16]byte
	if _, err := io.ReadFull(rand.Reader, b[:]); err != nil {
		return fmt.Sprintf("req-%x", b[:])
	}
	b[6] = (b[6] & 0x0f) | 0x40 // version 4
	b[8] = (b[8] & 0x3f) | 0x80 // variant RFC 4122
	var out [36]byte
	hex.Encode(out[0:8], b[0:4])
	out[8] = '-'
	hex.Encode(out[9:13], b[4:6])
	out[13] = '-'
	hex.Encode(out[14:18], b[6:8])
	out[18] = '-'
	hex.Encode(out[19:23], b[8:10])
	out[23] = '-'
	hex.Encode(out[24:36], b[10:16])
	return string(out[:])
}
