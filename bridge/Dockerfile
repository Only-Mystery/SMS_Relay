# Multi-stage build for smsrelay-bridge (pure Go stdlib, zero external deps)
FROM golang:1.22-alpine AS builder

WORKDIR /src
COPY go.mod ./
COPY . .

RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/smsrelay-bridge .

FROM alpine:3.20

RUN apk add --no-cache ca-certificates tzdata \
    && adduser -D -H -u 10001 smsrelay \
    && mkdir -p /data \
    && chown smsrelay:smsrelay /data

COPY --from=builder /out/smsrelay-bridge /usr/local/bin/smsrelay-bridge

ENV BRIDGE_LISTEN_ADDR=:8787 \
    BRIDGE_DATA_FILE=/data/devices.json \
    TZ=Asia/Shanghai

VOLUME ["/data"]
EXPOSE 8787

USER smsrelay

ENTRYPOINT ["/usr/local/bin/smsrelay-bridge"]
