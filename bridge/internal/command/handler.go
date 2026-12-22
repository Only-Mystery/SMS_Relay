package command

import (
	"context"
	"log/slog"
	"time"

	"smsrelay-bridge/internal/hub"
)

// TextSender sends a plain-text reply back to a WeCom user.
type TextSender interface {
	SendText(ctx context.Context, toUser, content string) error
}

// DeviceHub abstracts Hub operations used by the command handler.
type DeviceHub interface {
	ListDevices() []hub.DeviceSnapshot
	ResolveTargets(aliases []string) (matched []hub.DeviceSnapshot, unmatched []string)
	PingDevices(ctx context.Context, targets []hub.DeviceSnapshot, detail string) []hub.PingResult
	ForgetDevices(aliases []string) hub.ForgetResult
}

// Handler executes parsed WeCom text commands against the Hub and sends replies via WeCom.
type Handler struct {
	hub       DeviceHub
	sender    TextSender
	formatter *Formatter
	logger    *slog.Logger
	now       func() time.Time
}

// NewHandler creates a command Handler.
func NewHandler(h DeviceHub, sender TextSender, loc *time.Location, logger *slog.Logger) *Handler {
	if logger == nil {
		logger = slog.Default()
	}
	return &Handler{
		hub:       h,
		sender:    sender,
		formatter: NewFormatter(loc),
		logger:    logger,
		now:       time.Now,
	}
}

// HandleMessage parses raw WeCom text content, executes matching commands, and sends plain-text replies.
// Non-command messages are silently ignored with no reply.
func (h *Handler) HandleMessage(ctx context.Context, fromUser, content string) {
	parsed := Parse(content)
	if parsed.Kind == KindIgnore {
		return
	}

	var reply string
	switch parsed.Kind {
	case KindHelp:
		reply = h.formatter.FormatHelp(h.hub.ListDevices())

	case KindForget:
		if len(parsed.Args) == 0 {
			reply = "用法：Forget <设备名>（仅可移除离线设备）"
		} else {
			res := h.hub.ForgetDevices(parsed.Args)
			reply = h.formatter.FormatForget(res, h.hub.ListDevices())
		}

	case KindPing:
		reply = h.handlePing(ctx, parsed.Args)
	}

	if reply == "" {
		return
	}

	if err := h.sender.SendText(ctx, fromUser, reply); err != nil {
		h.logger.Error("send wecom reply failed", "user", fromUser, "err", err)
	}
}

func (h *Handler) handlePing(ctx context.Context, args []string) string {
	allDevices := h.hub.ListDevices()

	// Bare "Ping" -> inspect all registered devices in summary mode.
	if len(args) == 0 {
		results := h.hub.PingDevices(ctx, allDevices, hub.DetailSummary)
		return h.formatter.FormatSummary(h.now(), h.hub.ListDevices(), results, nil)
	}

	matched, unmatched := h.hub.ResolveTargets(args)
	if len(matched) == 0 {
		return h.formatter.FormatNotFound(unmatched, allDevices)
	}

	// Single matched device and no other requested names -> full health card.
	if len(matched) == 1 && len(unmatched) == 0 {
		results := h.hub.PingDevices(ctx, matched, hub.DetailFull)
		return h.formatter.FormatFull(h.now(), h.hub.ListDevices(), results[0])
	}

	results := h.hub.PingDevices(ctx, matched, hub.DetailSummary)
	return h.formatter.FormatSummary(h.now(), h.hub.ListDevices(), results, unmatched)
}
