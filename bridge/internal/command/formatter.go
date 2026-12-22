package command

import (
	"fmt"
	"strings"
	"time"

	"smsrelay-bridge/internal/hub"
)

// Formatter renders Ping/Pong inspection responses in clean Emoji + structured Chinese plain text
// (strictly no Markdown syntax, because personal WeChat "微信插件" does not support WeCom markdown).
type Formatter struct {
	loc *time.Location
}

// NewFormatter creates a Formatter using loc (defaults to UTC+8 Asia/Shanghai when nil).
func NewFormatter(loc *time.Location) *Formatter {
	if loc == nil {
		loc = time.FixedZone("Asia/Shanghai", 8*3600)
	}
	return &Formatter{loc: loc}
}

// DisplayLabels computes disambiguated display labels for all known devices.
// When two devices share the same deviceAlias (case-insensitive), the model name is appended.
// If even the model collides, a short deviceId suffix is added.
func DisplayLabels(allDevices []hub.DeviceSnapshot) map[string]string {
	aliasCounts := make(map[string]int, len(allDevices))
	aliasModelCounts := make(map[string]int, len(allDevices))

	for _, d := range allDevices {
		base := baseAlias(d.DeviceRecord)
		key := strings.ToLower(base)
		aliasCounts[key]++
		modelKey := key + "\x00" + strings.ToLower(strings.TrimSpace(d.Model))
		aliasModelCounts[modelKey]++
	}

	labels := make(map[string]string, len(allDevices))
	for _, d := range allDevices {
		base := baseAlias(d.DeviceRecord)
		key := strings.ToLower(base)
		model := strings.TrimSpace(d.Model)
		modelKey := key + "\x00" + strings.ToLower(model)

		switch {
		case aliasCounts[key] <= 1:
			labels[d.DeviceID] = base
		case model != "" && aliasModelCounts[modelKey] <= 1:
			labels[d.DeviceID] = fmt.Sprintf("%s (%s)", base, model)
		case model != "":
			labels[d.DeviceID] = fmt.Sprintf("%s (%s #%s)", base, model, shortID(d.DeviceID))
		default:
			labels[d.DeviceID] = fmt.Sprintf("%s (#%s)", base, shortID(d.DeviceID))
		}
	}
	return labels
}

func baseAlias(rec hub.DeviceRecord) string {
	if s := strings.TrimSpace(rec.DeviceAlias); s != "" {
		return s
	}
	if s := strings.TrimSpace(rec.Model); s != "" {
		return s
	}
	return shortID(rec.DeviceID)
}

func shortID(id string) string {
	id = strings.TrimSpace(id)
	if len(id) <= 6 {
		return id
	}
	return id[:6]
}

func labelFor(rec hub.DeviceRecord, labels map[string]string) string {
	if l, ok := labels[rec.DeviceID]; ok && l != "" {
		return l
	}
	return baseAlias(rec)
}

// FormatSummary renders the compact multi-device inspection summary card.
func (f *Formatter) FormatSummary(
	now time.Time,
	allDevices []hub.DeviceSnapshot,
	results []hub.PingResult,
	unmatched []string,
) string {
	localNow := now.In(f.loc)
	clock := localNow.Format("15:04:05")

	if len(results) == 0 {
		return fmt.Sprintf(
			"📡 Pong 巡检（%s）\n\n暂无已注册设备。\n请在手机端「信递」的企业微信应用通道中开启远程 Ping/Pong 巡检。",
			clock,
		)
	}

	labels := DisplayLabels(allDevices)
	onlineCount := 0
	for _, r := range results {
		if r.Online {
			onlineCount++
		}
	}

	var b strings.Builder
	fmt.Fprintf(&b, "📡 Pong 巡检 · 在线 %d/%d（%s）", onlineCount, len(results), clock)

	if len(unmatched) > 0 {
		fmt.Fprintf(&b, "\n⚠️ 未找到设备：%s", strings.Join(unmatched, "、"))
	}

	for _, r := range results {
		b.WriteString("\n\n")
		name := labelFor(r.Device, labels)
		if !r.Online {
			statusText := "离线"
			if r.TimedOut {
				statusText = "响应超时"
			}
			lastSeen := formatRelativeTime(now, r.Device.LastSeenAt)
			fmt.Fprintf(&b, "🔴 %s · %s（上次在线 %s）", name, statusText, lastSeen)
			if r.Telemetry != nil {
				fmt.Fprintf(&b, "\n🔋 上次电量：%s", formatCompactBattery(r.Telemetry.Battery))
			}
			continue
		}

		tel := r.Telemetry
		icon := statusIcon(tel)
		pausedTag := ""
		if tel != nil && !tel.MasterEnabled {
			pausedTag = " · ⏸️已暂停"
		}
		batt := "--"
		if tel != nil {
			batt = formatCompactBattery(tel.Battery)
		}
		fmt.Fprintf(&b, "%s %s%s · 🔋%s · %dms", icon, name, pausedTag, batt, r.RTTMs)

		if tel != nil {
			fmt.Fprintf(&b, "\n📶 SIM：%s", formatCompactSims(tel.Sims))
			fmt.Fprintf(&b, "\n📨 今日：%d 条（成功 %d / 失败 %d）",
				tel.TodayStats.Total, tel.TodayStats.Success, tel.TodayStats.Failed)
			if len(tel.Health.Warnings) > 0 {
				fmt.Fprintf(&b, "\n⚠️ 提醒：%s", strings.Join(tel.Health.Warnings, "、"))
			} else {
				b.WriteString("\n🛡️ 状态：正常")
			}
		}
	}

	return b.String()
}

// FormatFull renders the detailed single-device inspection health card.
func (f *Formatter) FormatFull(
	now time.Time,
	allDevices []hub.DeviceSnapshot,
	r hub.PingResult,
) string {
	localNow := now.In(f.loc)
	clock := localNow.Format("15:04:05")
	labels := DisplayLabels(allDevices)
	name := labelFor(r.Device, labels)

	var b strings.Builder
	fmt.Fprintf(&b, "📡 设备详情 · %s（%s）\n\n", name, clock)

	if !r.Online || r.Telemetry == nil {
		statusText := "当前离线"
		if r.TimedOut {
			statusText = "当前响应超时"
		}
		fmt.Fprintf(&b, "🔴 %s", statusText)
		if r.Device.Model != "" || r.Device.AppVersion != "" {
			fmt.Fprintf(&b, "\n• 型号：%s", formatModelVersion(r.Device.Model, r.Device.AppVersion))
		}
		if r.Device.LastSeenAt > 0 {
			seenTime := time.UnixMilli(r.Device.LastSeenAt).In(f.loc).Format("2006-01-02 15:04:05")
			fmt.Fprintf(&b, "\n• 上次在线：%s（%s）", formatRelativeTime(now, r.Device.LastSeenAt), seenTime)
		} else {
			b.WriteString("\n• 上次在线：未知")
		}
		if r.Telemetry != nil {
			fmt.Fprintf(&b, "\n• 上次电量：%s", formatDetailedBattery(r.Telemetry.Battery))
		}
		b.WriteString("\n• 提示：请检查手机网络、保活权限或企业微信通道中的远程巡检状态。")
		return b.String()
	}

	tel := r.Telemetry
	icon := statusIcon(tel)
	statusLabel := "在线"
	if !tel.MasterEnabled {
		statusLabel = "在线（监听已暂停）"
	}

	// 1. 设备与连接
	b.WriteString("📱 设备与连接\n")
	fmt.Fprintf(&b, "• 状态：%s %s（RTT %dms）\n", icon, statusLabel, r.RTTMs)
	fmt.Fprintf(&b, "• 型号：%s\n", formatModelVersion(nonEmpty(tel.Model, r.Device.Model), nonEmpty(tel.AppVersion, r.Device.AppVersion)))
	fmt.Fprintf(&b, "• 网络：%s\n", formatNetwork(tel.Network))
	fmt.Fprintf(&b, "• 运行时长：%s\n", formatUptime(tel.UptimeSeconds))
	if tel.MasterEnabled {
		b.WriteString("• 监听总开关：✅ 运行中\n")
	} else {
		b.WriteString("• 监听总开关：⏸️ 已暂停\n")
	}
	if tel.ServiceRunning {
		b.WriteString("• 前台服务：✅ 运行中\n")
	} else {
		b.WriteString("• 前台服务：❌ 未运行\n")
	}

	// 2. 电量与温度
	b.WriteString("\n🔋 电量与温度\n")
	fmt.Fprintf(&b, "• 电量：%s\n", formatDetailedBattery(tel.Battery))
	if tel.Battery.TemperatureCelsius != nil {
		fmt.Fprintf(&b, "• 温度：%.1f°C\n", *tel.Battery.TemperatureCelsius)
	} else {
		b.WriteString("• 温度：未知\n")
	}

	// 3. SIM 卡状态
	b.WriteString("\n📶 SIM 卡状态\n")
	if len(tel.Sims) == 0 {
		b.WriteString("• 未检测到 SIM 卡\n")
	} else {
		for _, s := range tel.Sims {
			slotNum := s.SlotIndex + 1
			display := strings.TrimSpace(s.DisplayName)
			if display == "" {
				display = fmt.Sprintf("卡槽 %d", slotNum)
			}
			carrierPart := ""
			if c := strings.TrimSpace(s.CarrierName); c != "" && !strings.Contains(display, c) {
				carrierPart = fmt.Sprintf("（%s）", c)
			}
			stateText := localizeSimState(s.SimState, s.Active)
			netPart := ""
			if s.Active && strings.TrimSpace(s.NetworkType) != "" {
				netPart = " · " + strings.TrimSpace(s.NetworkType)
			}
			fmt.Fprintf(&b, "• 卡槽%d：%s%s · %s%s\n", slotNum, display, carrierPart, stateText, netPart)
		}
	}

	// 4. 今日转发统计
	b.WriteString("\n📨 今日转发统计\n")
	fmt.Fprintf(&b, "• 总计：%d 条（成功 %d / 失败 %d）\n",
		tel.TodayStats.Total, tel.TodayStats.Success, tel.TodayStats.Failed)
	if tel.TodayStats.LastSuccessAt != nil && *tel.TodayStats.LastSuccessAt > 0 {
		ts := time.UnixMilli(*tel.TodayStats.LastSuccessAt).In(f.loc).Format("15:04:05")
		fmt.Fprintf(&b, "• 最近成功：%s\n", ts)
	} else {
		b.WriteString("• 最近成功：今日暂无\n")
	}

	// 5. 监听与保活体检
	b.WriteString("\n🛡️ 监听与保活体检\n")
	fmt.Fprintf(&b, "• 三重捕获：%s\n", boolCheck(tel.Health.TripleCaptureActive))
	fmt.Fprintf(&b, "• 通知兜底：%s\n", boolCheck(tel.Health.NotificationListenerEnabled))
	fmt.Fprintf(&b, "• 忽略电池优化：%s\n", boolCheck(tel.Health.IgnoringBatteryOptimizations))
	fmt.Fprintf(&b, "• 息屏保活：%s\n", boolCheck(tel.Health.ScreenOffKeepAlive))
	if tel.Health.IsPowerSaveMode {
		b.WriteString("• 省电模式：⚠️ 已开启\n")
	} else {
		b.WriteString("• 省电模式：✅ 未开启\n")
	}
	fmt.Fprintf(&b, "• 已启用通道：%d 个\n", tel.Health.EnabledChannelCount)
	if len(tel.Health.Warnings) > 0 {
		fmt.Fprintf(&b, "• 异常提醒：%s", strings.Join(tel.Health.Warnings, "、"))
	} else {
		b.WriteString("• 异常提醒：无")
	}

	return b.String()
}

// FormatNotFound renders a friendly message listing known device aliases when no targets matched.
func (f *Formatter) FormatNotFound(unmatched []string, allDevices []hub.DeviceSnapshot) string {
	var b strings.Builder
	fmt.Fprintf(&b, "❓ 未找到设备：%s", strings.Join(unmatched, "、"))
	if len(allDevices) == 0 {
		b.WriteString("\n\n当前暂无已注册设备。")
		return b.String()
	}
	b.WriteString("\n\n当前已知设备：\n")
	b.WriteString(formatDeviceList(allDevices))
	return b.String()
}

// FormatHelp renders the command guide and currently registered devices.
func (f *Formatter) FormatHelp(allDevices []hub.DeviceSnapshot) string {
	var b strings.Builder
	b.WriteString("📖 信递远程巡检指令说明\n\n")
	b.WriteString("• Ping — 巡检全部已注册设备（摘要卡片）\n")
	b.WriteString("• Ping <设备名> — 查看单台设备完整体检详情\n")
	b.WriteString("• Ping <设备1> <设备2> — 巡检多台指定设备\n")
	b.WriteString("• Forget <设备名> — 从服务端移除已离线设备\n")
	b.WriteString("• Help — 查看本帮助与已知设备列表\n")
	b.WriteString("\n（指令不区分大小写）")

	if len(allDevices) == 0 {
		b.WriteString("\n\n📱 当前已注册设备：暂无")
	} else {
		b.WriteString("\n\n📱 当前已注册设备：\n")
		b.WriteString(formatDeviceList(allDevices))
	}
	return b.String()
}

// FormatForget renders the result of a Forget command.
func (f *Formatter) FormatForget(res hub.ForgetResult, remaining []hub.DeviceSnapshot) string {
	var b strings.Builder
	labels := DisplayLabels(remaining)

	if len(res.Removed) > 0 {
		names := make([]string, 0, len(res.Removed))
		for _, d := range res.Removed {
			names = append(names, baseAlias(d))
		}
		fmt.Fprintf(&b, "✅ 已移除离线设备：%s", strings.Join(names, "、"))
	}

	if len(res.StillOnline) > 0 {
		if b.Len() > 0 {
			b.WriteString("\n\n")
		}
		names := make([]string, 0, len(res.StillOnline))
		for _, d := range res.StillOnline {
			names = append(names, labelFor(d, labels))
		}
		fmt.Fprintf(&b, "⚠️ 设备仍在线，无法直接移除：%s\n请先在手机端「信递」的企业微信通道中关闭远程 Ping/Pong 巡检（关闭后会自动注销）。",
			strings.Join(names, "、"))
	}

	if len(res.NotFound) > 0 {
		if b.Len() > 0 {
			b.WriteString("\n\n")
		}
		fmt.Fprintf(&b, "❓ 未找到设备：%s", strings.Join(res.NotFound, "、"))
		if len(remaining) > 0 {
			b.WriteString("\n\n当前已知设备：\n")
			b.WriteString(formatDeviceList(remaining))
		}
	}

	if b.Len() == 0 {
		return "用法：Forget <设备名>（仅可移除离线设备）"
	}
	return b.String()
}

func formatDeviceList(allDevices []hub.DeviceSnapshot) string {
	labels := DisplayLabels(allDevices)
	lines := make([]string, 0, len(allDevices))
	for _, d := range allDevices {
		icon := "🔴"
		state := "离线"
		if d.Online {
			icon = "🟢"
			state = "在线"
		}
		lines = append(lines, fmt.Sprintf("• %s %s（%s）", icon, labelFor(d.DeviceRecord, labels), state))
	}
	return strings.Join(lines, "\n")
}

func statusIcon(tel *hub.Telemetry) string {
	if tel == nil {
		return "🟢"
	}
	if !tel.MasterEnabled || !tel.ServiceRunning || len(tel.Health.Warnings) > 0 || tel.TodayStats.Failed > 0 {
		return "🟡"
	}
	return "🟢"
}

func formatCompactBattery(b hub.BatteryInfo) string {
	if b.IsCharging {
		return fmt.Sprintf("%d%%⚡", b.LevelPercent)
	}
	return fmt.Sprintf("%d%%", b.LevelPercent)
}

func formatDetailedBattery(b hub.BatteryInfo) string {
	if b.IsCharging {
		src := strings.TrimSpace(b.ChargingSource)
		if src != "" {
			return fmt.Sprintf("%d%%（充电中 · %s）", b.LevelPercent, src)
		}
		return fmt.Sprintf("%d%%（充电中）", b.LevelPercent)
	}
	return fmt.Sprintf("%d%%（未充电）", b.LevelPercent)
}

func formatCompactSims(sims []hub.SimInfo) string {
	if len(sims) == 0 {
		return "无可用 SIM"
	}
	parts := make([]string, 0, len(sims))
	for _, s := range sims {
		name := strings.TrimSpace(s.DisplayName)
		if name == "" {
			name = fmt.Sprintf("卡槽%d", s.SlotIndex+1)
		}
		if s.Active && strings.EqualFold(s.SimState, "READY") {
			if nt := strings.TrimSpace(s.NetworkType); nt != "" {
				parts = append(parts, fmt.Sprintf("%s(%s)", name, nt))
			} else {
				parts = append(parts, fmt.Sprintf("%s(就绪)", name))
			}
		} else {
			parts = append(parts, fmt.Sprintf("%s(%s)", name, localizeSimState(s.SimState, s.Active)))
		}
	}
	return strings.Join(parts, " / ")
}

func localizeSimState(state string, active bool) string {
	switch strings.ToUpper(strings.TrimSpace(state)) {
	case "READY":
		if !active {
			return "未激活"
		}
		return "就绪"
	case "ABSENT":
		return "无卡"
	case "NOT_READY":
		return "未就绪"
	case "LOCKED":
		return "已锁定"
	case "ERROR":
		return "异常"
	default:
		if !active {
			return "无卡"
		}
		return "未知"
	}
}

func formatNetwork(n hub.NetworkInfo) string {
	netType := strings.TrimSpace(n.Type)
	if !n.Connected {
		if netType != "" && netType != "未连接" {
			return fmt.Sprintf("%s（未连接）", netType)
		}
		return "未连接"
	}
	if netType == "" {
		return "已连接"
	}
	return fmt.Sprintf("%s（已连接）", netType)
}

func formatModelVersion(model, version string) string {
	model = strings.TrimSpace(model)
	version = strings.TrimSpace(version)
	switch {
	case model != "" && version != "":
		if !strings.HasPrefix(strings.ToLower(version), "v") {
			version = "v" + version
		}
		return fmt.Sprintf("%s · %s", model, version)
	case model != "":
		return model
	case version != "":
		return version
	default:
		return "未知"
	}
}

func formatRelativeTime(now time.Time, unixMs int64) string {
	if unixMs <= 0 {
		return "未知"
	}
	diff := now.Sub(time.UnixMilli(unixMs))
	if diff < 0 {
		diff = 0
	}
	switch {
	case diff < time.Minute:
		return "刚刚"
	case diff < time.Hour:
		return fmt.Sprintf("%d 分钟前", int(diff/time.Minute))
	case diff < 24*time.Hour:
		return fmt.Sprintf("%d 小时前", int(diff/time.Hour))
	default:
		return fmt.Sprintf("%d 天前", int(diff/(24*time.Hour)))
	}
}

func formatUptime(seconds int64) string {
	if seconds <= 0 {
		return "不足 1 分钟"
	}
	if seconds < 60 {
		return fmt.Sprintf("%d 秒", seconds)
	}
	days := seconds / 86400
	hours := (seconds % 86400) / 3600
	mins := (seconds % 3600) / 60

	switch {
	case days > 0:
		return fmt.Sprintf("%d 天 %d 小时 %d 分", days, hours, mins)
	case hours > 0:
		return fmt.Sprintf("%d 小时 %d 分", hours, mins)
	default:
		return fmt.Sprintf("%d 分钟", mins)
	}
}

func boolCheck(v bool) string {
	if v {
		return "✅ 正常"
	}
	return "❌ 未开启"
}

func nonEmpty(a, b string) string {
	if strings.TrimSpace(a) != "" {
		return strings.TrimSpace(a)
	}
	return strings.TrimSpace(b)
}
