package command

import (
	"context"
	"strings"
	"testing"
	"time"

	"smsrelay-bridge/internal/hub"
)

func TestParseCommands(t *testing.T) {
	tests := []struct {
		input string
		kind  Kind
		args  []string
	}{
		{"Ping", KindPing, nil},
		{"  pInG  ", KindPing, nil},
		{"ping   CN\tUS\u3000HK", KindPing, []string{"CN", "US", "HK"}},
		{"HELP", KindHelp, nil},
		{" help ", KindHelp, nil},
		{"help me please", KindIgnore, nil},
		{"Forget US", KindForget, []string{"US"}},
		{"forget   old1   old2", KindForget, []string{"old1", "old2"}},
		{"hello world", KindIgnore, nil},
		{"   ", KindIgnore, nil},
		{"收到验证码123456", KindIgnore, nil},
	}

	for _, tc := range tests {
		got := Parse(tc.input)
		if got.Kind != tc.kind {
			t.Errorf("Parse(%q).Kind = %v, want %v", tc.input, got.Kind, tc.kind)
		}
		if len(got.Args) != len(tc.args) {
			t.Errorf("Parse(%q).Args = %v, want %v", tc.input, got.Args, tc.args)
			continue
		}
		for i := range got.Args {
			if got.Args[i] != tc.args[i] {
				t.Errorf("Parse(%q).Args[%d] = %q, want %q", tc.input, i, got.Args[i], tc.args[i])
			}
		}
	}
}

func floatPtr(v float64) *float64 { return &v }
func int64Ptr(v int64) *int64     { return &v }

func TestFormatterSummaryAndFullSnapshots(t *testing.T) {
	shanghai := time.FixedZone("Asia/Shanghai", 8*3600)
	now := time.Date(2026, 12, 22, 14, 20, 0, 0, shanghai)
	lastSuccess := time.Date(2026, 12, 22, 14, 15, 30, 0, shanghai).UnixMilli()
	offlineSeen := now.Add(-12 * time.Minute).UnixMilli()

	all := []hub.DeviceSnapshot{
		{
			DeviceRecord: hub.DeviceRecord{
				DeviceID: "id-1", DeviceAlias: "CN", Model: "HUAWEI P40", AppVersion: "1.0.1", LastSeenAt: now.UnixMilli(),
			},
			Online: true,
		},
		{
			DeviceRecord: hub.DeviceRecord{
				DeviceID: "id-2", DeviceAlias: "CN", Model: "Xiaomi 14", AppVersion: "1.0.1", LastSeenAt: now.UnixMilli(),
			},
			Online: true,
		},
		{
			DeviceRecord: hub.DeviceRecord{
				DeviceID: "id-3", DeviceAlias: "US", Model: "Pixel 7", AppVersion: "1.0.1", LastSeenAt: offlineSeen,
			},
			Online: false,
		},
	}

	tel1 := &hub.Telemetry{
		DeviceID: "id-1", DeviceAlias: "CN", Model: "HUAWEI P40", AppVersion: "1.0.1",
		MasterEnabled: true, ServiceRunning: true, UptimeSeconds: 184320,
		Battery: hub.BatteryInfo{LevelPercent: 86, IsCharging: true, ChargingSource: "AC 充电器", TemperatureCelsius: floatPtr(30.5)},
		Network: hub.NetworkInfo{Type: "Wi-Fi", Connected: true},
		Sims: []hub.SimInfo{
			{SlotIndex: 0, DisplayName: "主卡-移动", CarrierName: "中国移动", SimState: "READY", NetworkType: "5G", Active: true},
			{SlotIndex: 1, DisplayName: "副卡-联通", CarrierName: "中国联通", SimState: "ABSENT", NetworkType: "", Active: false},
		},
		TodayStats: hub.TodayStatsInfo{Total: 14, Success: 14, Failed: 0, LastSuccessAt: int64Ptr(lastSuccess)},
		Health: hub.HealthInfo{
			TripleCaptureActive: true, NotificationListenerEnabled: true,
			IgnoringBatteryOptimizations: true, ScreenOffKeepAlive: true,
			IsPowerSaveMode: false, EnabledChannelCount: 2, Warnings: nil,
		},
	}
	tel2 := &hub.Telemetry{
		DeviceID: "id-2", DeviceAlias: "CN", Model: "Xiaomi 14", AppVersion: "1.0.1",
		MasterEnabled: false, ServiceRunning: true, UptimeSeconds: 3600,
		Battery:    hub.BatteryInfo{LevelPercent: 72, IsCharging: false},
		Network:    hub.NetworkInfo{Type: "蜂窝网络", Connected: true},
		Sims:       []hub.SimInfo{{SlotIndex: 0, DisplayName: "移动", SimState: "READY", NetworkType: "4G", Active: true}},
		TodayStats: hub.TodayStatsInfo{Total: 3, Success: 3, Failed: 0},
		Health:     hub.HealthInfo{Warnings: []string{"监听总开关已暂停"}},
	}
	tel3Last := &hub.Telemetry{
		Battery: hub.BatteryInfo{LevelPercent: 54, IsCharging: false},
	}

	results := []hub.PingResult{
		{Device: all[0].DeviceRecord, Online: true, RTTMs: 68, Telemetry: tel1},
		{Device: all[1].DeviceRecord, Online: true, RTTMs: 95, Telemetry: tel2},
		{Device: all[2].DeviceRecord, Online: false, Telemetry: tel3Last},
	}

	f := NewFormatter(shanghai)
	summary := f.FormatSummary(now, all, results, nil)

	for _, mustContain := range []string{
		"📡 Pong 巡检 · 在线 2/3（14:20:00）",
		"🟢 CN (HUAWEI P40) · 🔋86%⚡ · 68ms",
		"主卡-移动(5G) / 副卡-联通(无卡)",
		"今日：14 条（成功 14 / 失败 0）",
		"🛡️ 状态：正常",
		"🟡 CN (Xiaomi 14) · ⏸️已暂停 · 🔋72% · 95ms",
		"⚠️ 提醒：监听总开关已暂停",
		"🔴 US · 离线（上次在线 12 分钟前）",
		"🔋 上次电量：54%",
	} {
		if !strings.Contains(summary, mustContain) {
			t.Errorf("summary missing %q\nfull summary:\n%s", mustContain, summary)
		}
	}
	if strings.Contains(summary, "**") || strings.Contains(summary, "```") {
		t.Errorf("summary must not contain Markdown syntax:\n%s", summary)
	}

	full := f.FormatFull(now, all, results[0])
	for _, mustContain := range []string{
		"📡 设备详情 · CN (HUAWEI P40)（14:20:00）",
		"📱 设备与连接",
		"🔋 电量与温度",
		"30.5°C",
		"📶 SIM 卡状态",
		"卡槽1：主卡-移动（中国移动） · 就绪 · 5G",
		"卡槽2：副卡-联通（中国联通） · 无卡",
		"📨 今日转发统计",
		"14:15:30",
		"🛡️ 监听与保活体检",
		"已启用通道：2 个",
	} {
		if !strings.Contains(full, mustContain) {
			t.Errorf("full card missing %q\nfull card:\n%s", mustContain, full)
		}
	}
}

type fakeHub struct {
	devices    []hub.DeviceSnapshot
	lastDetail string
	results    []hub.PingResult
	forgetRes  hub.ForgetResult
}

func (f *fakeHub) ListDevices() []hub.DeviceSnapshot { return f.devices }

func (f *fakeHub) ResolveTargets(aliases []string) ([]hub.DeviceSnapshot, []string) {
	if len(aliases) == 0 {
		return f.devices, nil
	}
	var matched []hub.DeviceSnapshot
	var unmatched []string
	for _, a := range aliases {
		found := false
		for _, d := range f.devices {
			if strings.EqualFold(d.DeviceAlias, a) {
				matched = append(matched, d)
				found = true
			}
		}
		if !found {
			unmatched = append(unmatched, a)
		}
	}
	return matched, unmatched
}

func (f *fakeHub) PingDevices(_ context.Context, _ []hub.DeviceSnapshot, detail string) []hub.PingResult {
	f.lastDetail = detail
	return f.results
}

func (f *fakeHub) ForgetDevices(_ []string) hub.ForgetResult { return f.forgetRes }

type recordingSender struct {
	messages []struct{ user, text string }
}

func (s *recordingSender) SendText(_ context.Context, toUser, content string) error {
	s.messages = append(s.messages, struct{ user, text string }{toUser, content})
	return nil
}

func TestHandlerRouting(t *testing.T) {
	fh := &fakeHub{
		devices: []hub.DeviceSnapshot{
			{DeviceRecord: hub.DeviceRecord{DeviceID: "d1", DeviceAlias: "CN", Model: "P40"}, Online: true},
		},
		results: []hub.PingResult{
			{Device: hub.DeviceRecord{DeviceID: "d1", DeviceAlias: "CN", Model: "P40"}, Online: true, RTTMs: 25, Telemetry: &hub.Telemetry{MasterEnabled: true, ServiceRunning: true}},
		},
	}
	sender := &recordingSender{}
	h := NewHandler(fh, sender, time.FixedZone("Asia/Shanghai", 8*3600), nil)

	// Non-command -> silently ignored.
	h.HandleMessage(context.Background(), "alice", "你好")
	if len(sender.messages) != 0 {
		t.Fatalf("expected 0 messages for non-command, got %d", len(sender.messages))
	}

	// Bare Ping -> summary detail.
	h.HandleMessage(context.Background(), "alice", "Ping")
	if fh.lastDetail != hub.DetailSummary || len(sender.messages) != 1 {
		t.Fatalf("bare Ping: detail=%q msgs=%d", fh.lastDetail, len(sender.messages))
	}

	// Single-device Ping CN -> full detail.
	h.HandleMessage(context.Background(), "alice", "ping cn")
	if fh.lastDetail != hub.DetailFull || len(sender.messages) != 2 {
		t.Fatalf("Ping CN: detail=%q msgs=%d", fh.lastDetail, len(sender.messages))
	}

	// Unknown device -> friendly not found with known device list.
	h.HandleMessage(context.Background(), "alice", "Ping JP")
	if len(sender.messages) != 3 || !strings.Contains(sender.messages[2].text, "未找到设备") || !strings.Contains(sender.messages[2].text, "CN") {
		t.Fatalf("unexpected not-found reply: %+v", sender.messages)
	}

	// Help -> command guide + known devices.
	h.HandleMessage(context.Background(), "alice", "Help")
	if len(sender.messages) != 4 || !strings.Contains(sender.messages[3].text, "指令说明") {
		t.Fatalf("unexpected help reply: %+v", sender.messages)
	}
}
