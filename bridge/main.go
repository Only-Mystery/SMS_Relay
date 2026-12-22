package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"smsrelay-bridge/internal/command"
	"smsrelay-bridge/internal/config"
	"smsrelay-bridge/internal/hub"
	"smsrelay-bridge/internal/wecom"
	"smsrelay-bridge/internal/ws"
)

func main() {
	logger := slog.New(slog.NewTextHandler(os.Stdout, &slog.HandlerOptions{
		Level: slog.LevelInfo,
	}))

	cfg, err := config.Load()
	if err != nil {
		logger.Error("load config failed", "err", err)
		os.Exit(1)
	}

	crypto, err := wecom.NewCrypto(cfg.WeComToken, cfg.WeComAESKey, cfg.WeComCorpID)
	if err != nil {
		logger.Error("init wecom crypto failed", "err", err)
		os.Exit(1)
	}

	deviceHub, err := hub.New(hub.Options{
		DataFile:    cfg.DataFile,
		PingTimeout: cfg.PingTimeout,
		Logger:      logger,
	})
	if err != nil {
		logger.Error("init device hub failed", "err", err)
		os.Exit(1)
	}

	wecomClient := wecom.NewClient(cfg.WeComCorpID, cfg.WeComSecret, cfg.WeComAgentID, cfg.WeComAPIBase, nil)
	cmdHandler := command.NewHandler(deviceHub, wecomClient, cfg.Location, logger)

	cbHandler := wecom.NewCallbackHandler(
		crypto,
		cfg.IsUserAllowed,
		func(msg wecom.CallbackMessage) {
			ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
			defer cancel()
			cmdHandler.HandleMessage(ctx, msg.FromUserName, msg.Content)
		},
		logger,
	)

	srv := &http.Server{
		Addr:              cfg.ListenAddr,
		Handler:           buildHandler(cfg, deviceHub, cbHandler, logger),
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       60 * time.Second,
	}

	errCh := make(chan error, 1)
	go func() {
		logger.Info("smsrelay-bridge listening",
			"addr", cfg.ListenAddr,
			"dataFile", cfg.DataFile,
			"pingTimeout", cfg.PingTimeout.String(),
			"timezone", cfg.TimezoneName,
		)
		if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			errCh <- err
		}
	}()

	sigCh := make(chan os.Signal, 1)
	signal.Notify(sigCh, os.Interrupt, syscall.SIGTERM)

	select {
	case err := <-errCh:
		logger.Error("http server error", "err", err)
		os.Exit(1)
	case sig := <-sigCh:
		logger.Info("shutting down", "signal", sig.String())
		deviceHub.CloseAll()
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		if err := srv.Shutdown(ctx); err != nil {
			logger.Error("http shutdown error", "err", err)
		}
	}
}

func buildHandler(
	cfg config.Config,
	deviceHub *hub.Hub,
	cbHandler *wecom.CallbackHandler,
	logger *slog.Logger,
) http.Handler {
	mux := http.NewServeMux()

	mux.HandleFunc("/healthz", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet && r.Method != http.MethodHead {
			http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
			return
		}
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.WriteHeader(http.StatusOK)
		if r.Method == http.MethodGet {
			_, _ = w.Write([]byte(`{"status":"ok"}`))
		}
	})

	mux.Handle("/wecom/callback", cbHandler)

	mux.HandleFunc("/ws", func(w http.ResponseWriter, r *http.Request) {
		if !ws.CheckBearerAuth(r, cfg.BridgeSecret) {
			http.Error(w, "unauthorized", http.StatusUnauthorized)
			return
		}
		conn, err := ws.Upgrade(w, r)
		if err != nil {
			logger.Warn("ws upgrade failed", "remote", r.RemoteAddr, "err", err)
			return
		}
		deviceHub.ServeWS(conn)
	})

	return mux
}
