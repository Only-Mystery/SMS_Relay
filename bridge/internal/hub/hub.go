package hub

import (
	"context"
	"encoding/json"
	"log/slog"
	"sort"
	"strings"
	"sync"
	"time"

	"smsrelay-bridge/internal/ws"
)

const (
	DefaultWSPingInterval = 45 * time.Second
	DefaultWSReadDeadline = 110 * time.Second
	DefaultPingTimeout    = 3 * time.Second
)

// DeviceSnapshot represents a read-only view of a known device and its current online state.
type DeviceSnapshot struct {
	DeviceRecord
	Online bool
}

// PingResult holds the per-device outcome of a Ping inspection.
type PingResult struct {
	Device    DeviceRecord
	Online    bool
	TimedOut  bool
	RTTMs     int64
	Telemetry *Telemetry
}

// ForgetResult reports the outcome of a Forget command.
type ForgetResult struct {
	Removed     []DeviceRecord
	StillOnline []DeviceRecord
	NotFound    []string
}

type clientSession struct {
	conn     *ws.Conn
	deviceID string
}

type pongDelivery struct {
	deviceID   string
	telemetry  *Telemetry
	receivedAt time.Time
}

type pendingPing struct {
	sentAt   time.Time
	expected map[string]struct{}
	ch       chan pongDelivery
}

// Hub tracks all registered phones, active WebSocket connections, pending Ping requests,
// and persistent device snapshots.
type Hub struct {
	store          *DeviceStore
	logger         *slog.Logger
	pingTimeout    time.Duration
	wsPingInterval time.Duration
	wsReadDeadline time.Duration
	now            func() time.Time

	mu       sync.RWMutex
	devices  map[string]*DeviceRecord
	sessions map[string]*clientSession
	pending  map[string]*pendingPing
}

// Options configures optional Hub timings and dependencies.
type Options struct {
	DataFile       string
	PingTimeout    time.Duration
	WSPingInterval time.Duration
	WSReadDeadline time.Duration
	Logger         *slog.Logger
}

// New creates a Hub and loads previously persisted devices from disk.
func New(opts Options) (*Hub, error) {
	if opts.Logger == nil {
		opts.Logger = slog.Default()
	}
	if opts.PingTimeout <= 0 {
		opts.PingTimeout = DefaultPingTimeout
	}
	if opts.WSPingInterval <= 0 {
		opts.WSPingInterval = DefaultWSPingInterval
	}
	if opts.WSReadDeadline <= 0 {
		opts.WSReadDeadline = DefaultWSReadDeadline
	}

	store := NewDeviceStore(opts.DataFile)
	loaded, err := store.Load()
	if err != nil {
		return nil, err
	}

	return &Hub{
		store:          store,
		logger:         opts.Logger,
		pingTimeout:    opts.PingTimeout,
		wsPingInterval: opts.WSPingInterval,
		wsReadDeadline: opts.WSReadDeadline,
		now:            time.Now,
		devices:        loaded,
		sessions:       make(map[string]*clientSession),
		pending:        make(map[string]*pendingPing),
	}, nil
}

// ServeWS manages the lifecycle of a single upgraded WebSocket connection.
// It runs a 45s Ping keepalive loop, enforces a 110s read deadline, updates lastSeenAt
// on every received frame/pong, and handles register/update_meta/unregister/pong messages.
func (h *Hub) ServeWS(conn *ws.Conn) {
	defer conn.Close()

	sess := &clientSession{conn: conn}
	done := make(chan struct{})
	defer close(done)

	var sessMu sync.Mutex
	getDeviceID := func() string {
		sessMu.Lock()
		defer sessMu.Unlock()
		return sess.deviceID
	}
	setDeviceID := func(id string) {
		sessMu.Lock()
		sess.deviceID = id
		sessMu.Unlock()
	}

	// Update read deadline and lastSeenAt whenever any valid frame or Pong arrives.
	conn.SetActivityHandler(func() {
		_ = conn.SetReadDeadline(time.Now().Add(h.wsReadDeadline))
		if id := getDeviceID(); id != "" {
			h.touchLastSeen(id)
		}
	})

	// Server-initiated WebSocket Ping keepalive every wsPingInterval (default 45s).
	go func() {
		ticker := time.NewTicker(h.wsPingInterval)
		defer ticker.Stop()
		for {
			select {
			case <-done:
				return
			case <-ticker.C:
				if err := conn.WritePing(nil); err != nil {
					_ = conn.Close()
					return
				}
			}
		}
	}()

	unregistered := false
	defer func() {
		if !unregistered {
			if id := getDeviceID(); id != "" {
				h.detachSession(id, sess)
			}
		}
	}()

	for {
		_ = conn.SetReadDeadline(time.Now().Add(h.wsReadDeadline))
		opcode, data, err := conn.ReadMessage()
		if err != nil {
			h.logger.Debug("ws session ended", "deviceId", getDeviceID(), "err", err)
			return
		}
		if opcode != ws.OpText {
			continue
		}

		var frame InboundFrame
		if err := json.Unmarshal(data, &frame); err != nil {
			h.logger.Warn("invalid ws json frame", "err", err)
			continue
		}

		switch frame.Type {
		case TypeRegister, TypeUpdateMeta:
			id := strings.TrimSpace(frame.DeviceID)
			if id == "" {
				id = getDeviceID()
			}
			if id == "" {
				h.logger.Warn("register/update_meta missing deviceId")
				continue
			}
			setDeviceID(id)
			h.upsertDeviceSession(id, frame.DeviceAlias, frame.Model, frame.AppVersion, sess)

		case TypeUnregister:
			id := strings.TrimSpace(frame.DeviceID)
			if id == "" {
				id = getDeviceID()
			}
			if id != "" {
				unregistered = true
				h.unregisterDevice(id, sess)
			}
			_ = conn.WriteClose(ws.CloseNormalClosure, "unregistered")
			return

		case TypePong:
			id := getDeviceID()
			if id == "" && frame.Telemetry != nil {
				id = strings.TrimSpace(frame.Telemetry.DeviceID)
			}
			h.handlePong(id, frame.RequestID, frame.Telemetry)

		default:
			h.logger.Debug("ignoring unknown ws frame type", "type", frame.Type)
		}
	}
}

func (h *Hub) touchLastSeen(deviceID string) {
	nowMs := h.now().UnixMilli()
	h.mu.Lock()
	if dev, ok := h.devices[deviceID]; ok {
		dev.LastSeenAt = nowMs
	}
	h.mu.Unlock()
}

func (h *Hub) upsertDeviceSession(deviceID, alias, model, appVersion string, sess *clientSession) {
	nowMs := h.now().UnixMilli()
	var oldSess *clientSession
	var snapshot []DeviceRecord

	h.mu.Lock()
	if prev, ok := h.sessions[deviceID]; ok && prev != sess {
		oldSess = prev
	}
	h.sessions[deviceID] = sess

	dev, ok := h.devices[deviceID]
	if !ok {
		dev = &DeviceRecord{DeviceID: deviceID}
		h.devices[deviceID] = dev
	}
	dev.DeviceAlias = strings.TrimSpace(alias)
	if strings.TrimSpace(model) != "" {
		dev.Model = strings.TrimSpace(model)
	}
	if strings.TrimSpace(appVersion) != "" {
		dev.AppVersion = strings.TrimSpace(appVersion)
	}
	dev.LastSeenAt = nowMs
	snapshot = h.snapshotRecordsLocked()
	h.mu.Unlock()

	if oldSess != nil {
		_ = oldSess.conn.WriteClose(ws.CloseNormalClosure, "replaced by new session")
		_ = oldSess.conn.Close()
	}

	if err := h.store.Save(snapshot); err != nil {
		h.logger.Warn("persist devices failed", "err", err)
	}
}

func (h *Hub) detachSession(deviceID string, sess *clientSession) {
	var snapshot []DeviceRecord
	changed := false

	h.mu.Lock()
	if cur, ok := h.sessions[deviceID]; ok && cur == sess {
		delete(h.sessions, deviceID)
		if dev, exists := h.devices[deviceID]; exists {
			dev.LastSeenAt = h.now().UnixMilli()
			snapshot = h.snapshotRecordsLocked()
			changed = true
		}
	}
	h.mu.Unlock()

	if changed {
		if err := h.store.Save(snapshot); err != nil {
			h.logger.Warn("persist devices on disconnect failed", "err", err)
		}
	}
}

func (h *Hub) unregisterDevice(deviceID string, sess *clientSession) {
	var snapshot []DeviceRecord

	h.mu.Lock()
	if cur, ok := h.sessions[deviceID]; ok {
		if sess != nil && cur != sess {
			h.mu.Unlock()
			return
		}
		delete(h.sessions, deviceID)
	}
	delete(h.devices, deviceID)
	snapshot = h.snapshotRecordsLocked()
	h.mu.Unlock()

	if err := h.store.Save(snapshot); err != nil {
		h.logger.Warn("persist devices on unregister failed", "err", err)
	}
}

func (h *Hub) handlePong(deviceID, requestID string, telemetry *Telemetry) {
	receivedAt := h.now()
	nowMs := receivedAt.UnixMilli()
	cloned := telemetry.Clone()

	var (
		deliverCh chan pongDelivery
		snapshot  []DeviceRecord
		needSave  bool
	)

	h.mu.Lock()
	if deviceID != "" {
		dev, ok := h.devices[deviceID]
		if !ok {
			dev = &DeviceRecord{DeviceID: deviceID}
			h.devices[deviceID] = dev
		}
		dev.LastSeenAt = nowMs
		if cloned != nil {
			if strings.TrimSpace(cloned.DeviceAlias) != "" {
				dev.DeviceAlias = strings.TrimSpace(cloned.DeviceAlias)
			}
			if strings.TrimSpace(cloned.Model) != "" {
				dev.Model = strings.TrimSpace(cloned.Model)
			}
			if strings.TrimSpace(cloned.AppVersion) != "" {
				dev.AppVersion = strings.TrimSpace(cloned.AppVersion)
			}
			dev.LastTelemetry = cloned.Clone()
		}
		snapshot = h.snapshotRecordsLocked()
		needSave = true
	}

	if requestID != "" {
		if p, ok := h.pending[requestID]; ok {
			if _, expected := p.expected[deviceID]; expected {
				delete(p.expected, deviceID)
				deliverCh = p.ch
			}
		}
	}
	h.mu.Unlock()

	if deliverCh != nil {
		select {
		case deliverCh <- pongDelivery{
			deviceID:   deviceID,
			telemetry:  cloned,
			receivedAt: receivedAt,
		}:
		default:
		}
	}

	if needSave {
		if err := h.store.Save(snapshot); err != nil {
			h.logger.Warn("persist devices on pong failed", "err", err)
		}
	}
}

// ListDevices returns all known devices sorted deterministically with their online status.
func (h *Hub) ListDevices() []DeviceSnapshot {
	h.mu.RLock()
	defer h.mu.RUnlock()

	out := make([]DeviceSnapshot, 0, len(h.devices))
	for id, dev := range h.devices {
		_, online := h.sessions[id]
		out = append(out, DeviceSnapshot{
			DeviceRecord: dev.Clone(),
			Online:       online,
		})
	}
	sortSnapshots(out)
	return out
}

// ResolveTargets selects known devices matching the provided aliases (case-insensitive).
// When aliases is empty, all known devices are returned.
func (h *Hub) ResolveTargets(aliases []string) (matched []DeviceSnapshot, unmatched []string) {
	all := h.ListDevices()
	if len(aliases) == 0 {
		return all, nil
	}

	seenID := make(map[string]struct{})
	for _, raw := range aliases {
		target := strings.TrimSpace(raw)
		if target == "" {
			continue
		}
		found := false
		for _, dev := range all {
			if matchAlias(dev.DeviceRecord, target) {
				found = true
				if _, dup := seenID[dev.DeviceID]; !dup {
					seenID[dev.DeviceID] = struct{}{}
					matched = append(matched, dev)
				}
			}
		}
		if !found {
			unmatched = append(unmatched, target)
		}
	}
	sortSnapshots(matched)
	return matched, unmatched
}

// PingDevices sends a WebSocket ping request to all currently connected devices among targets,
// waits up to pingTimeout (exiting immediately once all online targets reply), and returns
// per-device inspection results in the same order as targets.
func (h *Hub) PingDevices(ctx context.Context, targets []DeviceSnapshot, detail string) []PingResult {
	if len(targets) == 0 {
		return nil
	}
	if detail != DetailFull {
		detail = DetailSummary
	}

	requestID := newUUIDv4()
	sentAt := h.now()
	frameBytes, err := marshalJSON(PingFrame{
		Type:      TypePing,
		RequestID: requestID,
		Detail:    detail,
		SentAt:    sentAt.UnixMilli(),
	})
	if err != nil {
		return nil
	}

	type sendTarget struct {
		deviceID string
		sess     *clientSession
	}

	var onlineTargets []sendTarget
	expected := make(map[string]struct{})

	h.mu.Lock()
	for _, t := range targets {
		if _, dup := expected[t.DeviceID]; dup {
			continue
		}
		if sess, ok := h.sessions[t.DeviceID]; ok {
			onlineTargets = append(onlineTargets, sendTarget{deviceID: t.DeviceID, sess: sess})
			expected[t.DeviceID] = struct{}{}
		}
	}

	var p *pendingPing
	if len(onlineTargets) > 0 {
		p = &pendingPing{
			sentAt:   sentAt,
			expected: expected,
			ch:       make(chan pongDelivery, len(onlineTargets)),
		}
		h.pending[requestID] = p
	}
	h.mu.Unlock()

	if p != nil {
		defer func() {
			h.mu.Lock()
			delete(h.pending, requestID)
			h.mu.Unlock()
		}()
	}

	// Send ping frames concurrently so a slow socket doesn't delay other phones.
	remaining := len(onlineTargets)
	writeFailed := make(map[string]bool)
	if len(onlineTargets) > 0 {
		var wg sync.WaitGroup
		var failMu sync.Mutex
		for _, st := range onlineTargets {
			wg.Add(1)
			go func(target sendTarget) {
				defer wg.Done()
				if err := target.sess.conn.WriteText(frameBytes); err != nil {
					h.logger.Warn("write ws ping failed", "deviceId", target.deviceID, "err", err)
					failMu.Lock()
					writeFailed[target.deviceID] = true
					failMu.Unlock()
					h.mu.Lock()
					delete(p.expected, target.deviceID)
					h.mu.Unlock()
				}
			}(st)
		}
		wg.Wait()
		remaining -= len(writeFailed)
	}

	replies := make(map[string]pongDelivery, remaining)
	if p != nil && remaining > 0 {
		timer := time.NewTimer(h.pingTimeout)
		defer timer.Stop()

	waitLoop:
		for len(replies) < remaining {
			select {
			case d := <-p.ch:
				replies[d.deviceID] = d
			case <-timer.C:
				break waitLoop
			case <-ctx.Done():
				break waitLoop
			}
		}
	}

	// Assemble final results using the freshest DeviceRecord state.
	h.mu.RLock()
	defer h.mu.RUnlock()

	wasOnline := make(map[string]bool, len(onlineTargets))
	for _, st := range onlineTargets {
		if !writeFailed[st.deviceID] {
			wasOnline[st.deviceID] = true
		}
	}

	results := make([]PingResult, 0, len(targets))
	for _, t := range targets {
		rec := t.DeviceRecord
		if latest, ok := h.devices[t.DeviceID]; ok {
			rec = latest.Clone()
		}

		if reply, ok := replies[t.DeviceID]; ok {
			rtt := reply.receivedAt.Sub(sentAt).Milliseconds()
			if rtt < 0 {
				rtt = 0
			}
			tel := reply.telemetry
			if tel == nil {
				tel = rec.LastTelemetry.Clone()
			}
			results = append(results, PingResult{
				Device:    rec,
				Online:    true,
				TimedOut:  false,
				RTTMs:     rtt,
				Telemetry: tel,
			})
		} else {
			results = append(results, PingResult{
				Device:    rec,
				Online:    false,
				TimedOut:  wasOnline[t.DeviceID],
				Telemetry: rec.LastTelemetry.Clone(),
			})
		}
	}
	return results
}

// ForgetDevices removes matching offline devices from the registry and persistent store.
// Online devices are never removed and are returned in StillOnline.
func (h *Hub) ForgetDevices(aliases []string) ForgetResult {
	var res ForgetResult
	var snapshot []DeviceRecord
	needSave := false

	h.mu.Lock()
	all := make([]DeviceSnapshot, 0, len(h.devices))
	for id, dev := range h.devices {
		_, online := h.sessions[id]
		all = append(all, DeviceSnapshot{DeviceRecord: dev.Clone(), Online: online})
	}
	sortSnapshots(all)

	seenRemoved := make(map[string]struct{})
	seenOnline := make(map[string]struct{})

	for _, raw := range aliases {
		target := strings.TrimSpace(raw)
		if target == "" {
			continue
		}
		found := false
		for _, dev := range all {
			if !matchAlias(dev.DeviceRecord, target) {
				continue
			}
			found = true
			if _, online := h.sessions[dev.DeviceID]; online {
				if _, dup := seenOnline[dev.DeviceID]; !dup {
					seenOnline[dev.DeviceID] = struct{}{}
					res.StillOnline = append(res.StillOnline, dev.DeviceRecord)
				}
				continue
			}
			if _, dup := seenRemoved[dev.DeviceID]; !dup {
				seenRemoved[dev.DeviceID] = struct{}{}
				delete(h.devices, dev.DeviceID)
				res.Removed = append(res.Removed, dev.DeviceRecord)
				needSave = true
			}
		}
		if !found {
			res.NotFound = append(res.NotFound, target)
		}
	}

	if needSave {
		snapshot = h.snapshotRecordsLocked()
	}
	h.mu.Unlock()

	if needSave {
		if err := h.store.Save(snapshot); err != nil {
			h.logger.Warn("persist devices on forget failed", "err", err)
		}
	}
	return res
}

// CloseAll gracefully closes all active WebSocket sessions.
func (h *Hub) CloseAll() {
	h.mu.Lock()
	sessions := make([]*clientSession, 0, len(h.sessions))
	for _, s := range h.sessions {
		sessions = append(sessions, s)
	}
	h.mu.Unlock()

	for _, s := range sessions {
		_ = s.conn.WriteClose(ws.CloseGoingAway, "server shutting down")
		_ = s.conn.Close()
	}
}

func (h *Hub) snapshotRecordsLocked() []DeviceRecord {
	records := make([]DeviceRecord, 0, len(h.devices))
	for _, dev := range h.devices {
		records = append(records, dev.Clone())
	}
	sort.Slice(records, func(i, j int) bool {
		return records[i].DeviceID < records[j].DeviceID
	})
	return records
}

func matchAlias(dev DeviceRecord, target string) bool {
	if dev.DeviceAlias != "" && strings.EqualFold(dev.DeviceAlias, target) {
		return true
	}
	if dev.DeviceAlias == "" && dev.Model != "" && strings.EqualFold(dev.Model, target) {
		return true
	}
	return false
}

func sortSnapshots(list []DeviceSnapshot) {
	sort.Slice(list, func(i, j int) bool {
		ai := strings.ToLower(list[i].DeviceAlias)
		aj := strings.ToLower(list[j].DeviceAlias)
		if ai != aj {
			return ai < aj
		}
		mi := strings.ToLower(list[i].Model)
		mj := strings.ToLower(list[j].Model)
		if mi != mj {
			return mi < mj
		}
		return list[i].DeviceID < list[j].DeviceID
	})
}
