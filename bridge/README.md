# smsrelay-bridge

轻量级企业微信（自建应用 / 微信插件）远程 **Ping/Pong 设备巡检** 桥接服务，专为 **SmsRelay（信递）** 设计。

- **零外部依赖**：纯 Go 1.22+ 标准库实现（`go.mod` 无任何第三方依赖），完全离线可编译，二进制体积极小、内存占用极低。
- **微信插件友好**：所有回复均使用纯文本 `msgtype: "text"` + Emoji 结构化排版，完美兼容个人微信「微信插件」（不依赖微信插件不支持的企业微信 Markdown）。
- **多机并发巡检**：按 `deviceId` 唯一标识设备（重名设备自动追加机型后缀区分），持久化已知设备快照，VPS 重启后离线设备仍可准确报告上次在线时间与电量。
- **安全与可靠**：企业微信 SHA-1 签名校验 + AES-256-CBC 加解密 + `ReceiveId` 强校验 + `MsgId` 5 分钟去重防重试 + WebSocket Bearer 鉴权 + 45s Ping 保活。

---

## 架构概览

```text
个人微信 (微信插件) / 企业微信
        │  发送 "Ping" / "Ping CN" / "Help" / "Forget US"
        ▼
  企业微信服务器 ──POST /wecom/callback (加密 XML)──▶ smsrelay-bridge (Go)
        ▲                                                   │  ▲
        │  POST /cgi-bin/message/send (msgtype: text)       │  │ WebSocket /ws
        └───────────────────────────────────────────────────┘  │ (Bearer 鉴权)
                                                               ▼
                                                    SmsRelay Android 设备 (1..N 台)
```

---

## 支持的指令（不区分大小写）

| 指令 | 说明 |
| --- | --- |
| `Ping` | 巡检全部已注册设备，返回紧凑摘要卡片（在线数、电量、RTT、SIM 卡状态、今日统计、异常提醒） |
| `Ping <设备名>` | 按设备别名（忽略大小写）匹配：命中 1 台返回完整健康体检详情；命中多台返回摘要卡片 |
| `Ping <名1> <名2>` | 同时巡检多台指定设备 |
| `Forget <设备名>` | 从服务端持久化列表中移除已离线设备（在线设备会提示先在手机端关闭巡检） |
| `Help` | 返回指令说明与当前所有已注册设备及在线状态 |

其他普通聊天文本会被静默忽略，不会触发任何回复。

---

## 环境变量说明

参考 [`deploy/.env.example`](deploy/.env.example)：

| 变量名 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `BRIDGE_LISTEN_ADDR` | 否 | `:8787` | HTTP/WebSocket 监听地址 |
| `BRIDGE_SECRET` | **是** | — | Android 端 `/ws` 鉴权密钥（`Authorization: Bearer <BRIDGE_SECRET>`） |
| `BRIDGE_DATA_FILE` | 否 | `./data/devices.json` | 已知设备持久化快照路径（原子写入） |
| `BRIDGE_PING_TIMEOUT_MS` | 否 | `3000` | 单次 Ping 等待在线设备回复的最长超时（毫秒），全部回复会提前返回 |
| `WECOM_CORP_ID` | **是** | — | 企业微信 CorpID（用于回调 `ReceiveId` 校验与获取 `access_token`） |
| `WECOM_AGENT_ID` | **是** | — | 企业微信自建应用 AgentId（正整数） |
| `WECOM_SECRET` | **是** | — | 企业微信自建应用 Secret |
| `WECOM_TOKEN` | **是** | — | 接收消息回调的 Token |
| `WECOM_ENCODING_AES_KEY` | **是** | — | 接收消息回调的 43 位 EncodingAESKey |
| `WECOM_API_BASE_URL` | 否 | `https://qyapi.weixin.qq.com` | 企业微信 API 地址（如需反代可自定义） |
| `WECOM_ALLOWED_USERS` | 否 | 空（允许全部） | 允许执行指令的企业微信 UserID 白名单，逗号分隔 |
| `TZ` | 否 | `Asia/Shanghai` | 时间显示时区（缺少 tzdata 时自动回退为 UTC+8） |

---

## 快速部署

### 方式一：Docker 部署

```bash
cd bridge
docker build -t smsrelay-bridge .

cp deploy/.env.example .env
# 编辑 .env 填入真实密钥与企业微信参数

docker run -d \
  --name smsrelay-bridge \
  --restart unless-stopped \
  --env-file .env \
  -p 127.0.0.1:8787:8787 \
  -v /var/lib/smsrelay-bridge:/data \
  smsrelay-bridge
```

### 方式二：Go 直接编译 + systemd

```bash
cd bridge
CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o smsrelay-bridge .

sudo install -m 0755 smsrelay-bridge /usr/local/bin/smsrelay-bridge
sudo cp deploy/.env.example /etc/smsrelay-bridge.env
sudo chmod 600 /etc/smsrelay-bridge.env
# 编辑 /etc/smsrelay-bridge.env

sudo useradd -r -s /usr/sbin/nologin smsrelay || true
sudo mkdir -p /var/lib/smsrelay-bridge
sudo chown smsrelay:smsrelay /var/lib/smsrelay-bridge

sudo cp deploy/smsrelay-bridge.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now smsrelay-bridge
```

### Nginx 反向代理

将 [`deploy/nginx.conf.example`](deploy/nginx.conf.example) 复制到 Nginx 配置目录，替换域名与 SSL 证书后重载 Nginx：

- 健康检查：`https://wecom.example.com/healthz` -> `{"status":"ok"}`
- 企业微信回调 URL：`https://wecom.example.com/wecom/callback`
- Android 端 WebSocket URL：`wss://wecom.example.com/ws`

### 宝塔面板（BT Panel）Nginx 配置说明

如果 VPS 已通过宝塔面板为企业微信反代（`/cgi-bin/`）创建了站点，可直接复用到同一个站点（同时支持 **HTTPS 443 域名站点** 与 **自定义端口 HTTP 反代站点**，例如 `http://1.2.3.4:8080`）：

1. 进入宝塔面板 -> **网站** -> 点击已有的企业微信反代站点 -> **配置文件**。
2. 在现有 `location / { return 404; }`（或兜底规则）**上方**添加以下 3 个精确匹配段：

```nginx
    # smsrelay-bridge 健康检查
    location = /healthz {
        proxy_pass http://127.0.0.1:8787/healthz;
        proxy_set_header Host $host;
    }

    # 企业微信接收消息回调
    location = /wecom/callback {
        proxy_pass http://127.0.0.1:8787/wecom/callback;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    # Android SmsRelay WebSocket 长连接
    location = /ws {
        proxy_pass http://127.0.0.1:8787/ws;
        proxy_http_version 1.1;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_read_timeout 180s;
        proxy_send_timeout 180s;
        proxy_buffering off;
    }
```

3. 保存配置并重载 Nginx（如使用自定义 HTTP 端口，请同步确认云厂商安全组与宝塔防火墙已放行该端口）。
4. 验证健康检查返回 `{"status":"ok"}`：
   - HTTPS 站点：`curl https://wecom.example.com/healthz`
   - 自定义端口 HTTP 站点：`curl http://1.2.3.4:8080/healthz`

---

## 企业微信后台配置要点

1. 登录企业微信管理后台 -> **应用管理** -> 选择你的自建应用 -> **接收消息** -> **设置 API 接收**。
2. 先在页面中点击随机获取 `Token` 与 `EncodingAESKey`（**此时先不要点保存**），并填写 URL：
   - **URL**：`https://wecom.example.com/wecom/callback`（或自定义 HTTP 端口地址 `http://1.2.3.4:8080/wecom/callback`）
3. 将 `Token`、`EncodingAESKey`、`WECOM_CORP_ID`、`WECOM_AGENT_ID`、`WECOM_SECRET` 与自定义 `BRIDGE_SECRET` 写入 `/etc/smsrelay-bridge.env`（或 Docker `.env`），重启 `smsrelay-bridge` 并重载 Nginx。
4. 回到企业微信后台点击 **保存**（企业微信会立即发起 `GET /wecom/callback` 解密校验）。
5. 确认本 VPS 的出口公网 IP 已添加到自建应用的 **企业可信 IP** 列表中（否则调用 `/cgi-bin/message/send` 会被企业微信拒绝）。
6. 在手机端 **信递（SmsRelay）** 的企业微信应用通道中开启 **远程 Ping/Pong 巡检**，填入 `BRIDGE_SECRET`（WebSocket 地址可留空自动推导，或手动填写）。

---

## 常见踩坑与排查

- **回调保存报错 `openapi回调地址请求不通过`**：
  - 企业微信后台的「接收消息 URL」**必须填 `/wecom/callback`**，切勿误填 `/healthz`（`/healthz` 只返回 JSON，不会执行企业微信 `echostr` 验签解密）。
- **首次配置的正确操作顺序**：
  - 务必先在企微页面生成 `Token` 与 `EncodingAESKey`（暂不点保存）→ 填入 `/etc/smsrelay-bridge.env` 并重启 `smsrelay-bridge`、重载 Nginx → 最后再回到企微后台点击 **保存**；若服务端尚未加载新密钥就点保存，验签必然失败。
- **已有旧回调 URL（例如之前为开通企业可信 IP 配的临时回调）**：
  - 可直接在原「设置 API 接收」页面将 URL 修改为 `/wecom/callback`，并复用或更新 `Token` / `EncodingAESKey`，**不会影响**已经配置好的企业可信 IP。
- **Android 端 WebSocket 地址自动推导规则**：
  - 手机端企业微信通道的 `apiBaseUrl` 若为 `https://wecom.example.com`，留空 Bridge WebSocket 地址时会自动推导为 `wss://wecom.example.com/ws`；
  - 若 `apiBaseUrl` 为 `http://1.2.3.4:8080`（自定义 HTTP 端口反代），会自动推导为 `ws://1.2.3.4:8080/ws`；
  - 若 `apiBaseUrl` 为空或仍指向官方 `https://qyapi.weixin.qq.com`，则需在「Bridge WebSocket 地址」中手动填写你的 Bridge `/ws` 地址。

---

## 本地测试

```bash
cd bridge
go test -race -v ./...
```
