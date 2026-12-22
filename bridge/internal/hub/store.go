package hub

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"sync"
)

// DeviceRecord is the persistent metadata and last-known snapshot for one deviceId.
type DeviceRecord struct {
	DeviceID      string     `json:"deviceId"`
	DeviceAlias   string     `json:"deviceAlias"`
	Model         string     `json:"model"`
	AppVersion    string     `json:"appVersion"`
	LastSeenAt    int64      `json:"lastSeenAt"`
	LastTelemetry *Telemetry `json:"lastTelemetry,omitempty"`
}

// Clone returns a deep copy of DeviceRecord.
func (d *DeviceRecord) Clone() DeviceRecord {
	if d == nil {
		return DeviceRecord{}
	}
	cp := *d
	cp.LastTelemetry = d.LastTelemetry.Clone()
	return cp
}

type persistedFile struct {
	Version int            `json:"version"`
	Devices []DeviceRecord `json:"devices"`
}

// DeviceStore handles atomic JSON file persistence for known devices.
type DeviceStore struct {
	path string
	mu   sync.Mutex
}

// NewDeviceStore creates a DeviceStore bound to the given file path.
func NewDeviceStore(path string) *DeviceStore {
	return &DeviceStore{path: path}
}

// Load reads persisted devices from disk. Returns an empty map if the file does not exist yet.
func (s *DeviceStore) Load() (map[string]*DeviceRecord, error) {
	s.mu.Lock()
	defer s.mu.Unlock()

	result := make(map[string]*DeviceRecord)
	if s.path == "" {
		return result, nil
	}

	raw, err := os.ReadFile(s.path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return result, nil
		}
		return nil, fmt.Errorf("hub store: read %s: %w", s.path, err)
	}
	if len(raw) == 0 {
		return result, nil
	}

	var file persistedFile
	if err := json.Unmarshal(raw, &file); err != nil {
		return nil, fmt.Errorf("hub store: decode %s: %w", s.path, err)
	}
	for i := range file.Devices {
		rec := file.Devices[i]
		if rec.DeviceID == "" {
			continue
		}
		cp := rec.Clone()
		result[cp.DeviceID] = &cp
	}
	return result, nil
}

// Save atomically persists the provided devices slice using a temp file + fsync + rename.
func (s *DeviceStore) Save(records []DeviceRecord) error {
	s.mu.Lock()
	defer s.mu.Unlock()

	if s.path == "" {
		return nil
	}

	dir := filepath.Dir(s.path)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return fmt.Errorf("hub store: mkdir %s: %w", dir, err)
	}

	payload := persistedFile{
		Version: 1,
		Devices: records,
	}
	raw, err := json.MarshalIndent(payload, "", "  ")
	if err != nil {
		return fmt.Errorf("hub store: marshal devices: %w", err)
	}
	raw = append(raw, '\n')

	tmp, err := os.CreateTemp(dir, ".devices-*.tmp")
	if err != nil {
		return fmt.Errorf("hub store: create temp file: %w", err)
	}
	tmpPath := tmp.Name()
	cleanup := func() {
		_ = tmp.Close()
		_ = os.Remove(tmpPath)
	}

	if _, err := tmp.Write(raw); err != nil {
		cleanup()
		return fmt.Errorf("hub store: write temp file: %w", err)
	}
	if err := tmp.Sync(); err != nil {
		cleanup()
		return fmt.Errorf("hub store: sync temp file: %w", err)
	}
	if err := tmp.Close(); err != nil {
		_ = os.Remove(tmpPath)
		return fmt.Errorf("hub store: close temp file: %w", err)
	}

	if err := os.Rename(tmpPath, s.path); err != nil {
		_ = os.Remove(tmpPath)
		return fmt.Errorf("hub store: rename temp file: %w", err)
	}
	return nil
}
