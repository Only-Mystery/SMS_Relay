<div align="center">

<img src="docs/images/hero-showcase.png" alt="信递 SmsRelay 产品主视觉与实机运行效果图" width="100%" />

<br />

<h1>信递 · SmsRelay</h1>

<p>
  <strong>一款简明、可靠、高完成度的原生 Android 短信转发应用</strong><br />
  脱离电脑 24 小时独立运行，稳定捕获 <strong>双卡短信 / 验证码 · 来电 / 未接来电 · 电池告警</strong>，实时推送至多端
</p>

<p>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9335)-10B981?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/Kotlin-2.2%20%C2%B7%20Jetpack%20Compose-2563EB?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin & Compose" />
  <img src="https://img.shields.io/badge/Design-Material%203-0891B2?style=flat-square" alt="Material 3" />
  <a href="https://github.com/Only-Mystery/SMS_Relay/releases"><img src="https://img.shields.io/badge/Release-v1.1.0-1D4ED8?style=flat-square&logo=github&logoColor=white" alt="Release v1.1.0" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-64748B?style=flat-square" alt="GPLv3" /></a>
</p>

<p>
  <a href="#产品效果图演示数据">效果图预览</a> ·
  <a href="#完整产品运行截图">完整运行截图</a> ·
  <a href="#核心特性">核心特性</a> ·
  <a href="#架构与捕获链路">工作原理</a> ·
  <a href="#环境要求与构建安装">安装与构建</a> ·
  <a href="#使用说明">通道配置指南</a> ·
  <a href="#常见问题排查">常见问题</a>
</p>

</div>

---

## 简介

**信递（SmsRelay）** 专为备用机、双卡手机及国产 ROM（尤其华为/荣耀 HarmonyOS & EMUI）深度优化。安装在手机上即可脱离电脑与第三方云服务，完全本地优先、24 小时稳定值守，将重要短信、智能提取的验证码、未接来电和低电量提醒实时并发推送到：

- **Telegram Bot**（支持 HTML / MarkdownV2、Cloudflare Worker 反代、HTTP / SOCKS5 代理）
- **企业微信自建应用**（配合微信插件直推**个人微信**，支持固定 IP 反代与 Token 自动刷新）
- **企业微信群机器人**（支持 Markdown / 纯文本）
- **飞书自定义机器人**（支持 HMAC-SHA256 加签与按事件自动配色的 Interactive 验证码卡片）
- **通用自定义 Webhook**（内置 **Bark / Server酱 / 钉钉 / PushPlus** 一键预设，支持任意 GET / POST）

---

## 产品效果图（演示数据）

### 多端实时推送效果（真实消息模板渲染）

下图展示一条招商银行验证码短信从备用机三重捕获、智能提取 `482916` 验证码、命中「银行与支付验证码优先通道」规则，到 **Telegram / 飞书卡片 / 个人微信** 并发毫秒级送达的实际呈现效果：

<p align="center">
  <img src="docs/images/push-preview.png" alt="多端实时推送效果图：Telegram、飞书交互卡片与个人微信直推" width="100%" />
</p>

### 浅色 / 深色双主题对比

原生 Jetpack Compose + Material 3 设计语言，支持 Edge-to-Edge 沉浸布局以及 **跟随系统 / 浅色 / 深色** 主题实时切换：

<p align="center">
  <img src="docs/images/theme-showcase.png" alt="信递 SmsRelay 浅色与深色双主题对比效果图" width="100%" />
</p>

---

## 完整产品运行截图

> 以下全部截图均由真实运行中的 **信递 SmsRelay v1.0.1** 实机（Emulator）捕获；界面中的号码、验证码、Webhook、Token 及账单内容均为本地构造的脱敏演示数据。点击任意截图可查看高清大图。

### 一、四大核心主界面

<table>
  <tr>
    <td align="center" width="25%">
      <a href="docs/images/screens/overview-light.png">
        <img src="docs/images/screens/overview-light.png" alt="总览首页" width="100%" />
      </a>
      <br />
      <strong>总览首页</strong><br />
      <sub>三重监听状态 · 实时指标 · SIM/电量 · 权限保活全绿体检</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/images/screens/channels.png">
        <img src="docs/images/screens/channels.png" alt="推送通道列表" width="100%" />
      </a>
      <br />
      <strong>推送通道</strong><br />
      <sub>多通道并发启用 · 毫秒级延迟测试状态与快捷操作</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/images/screens/rules.png">
        <img src="docs/images/screens/rules.png" alt="转发规则" width="100%" />
      </a>
      <br />
      <strong>转发规则</strong><br />
      <sub>全量开关 · 白名单/黑名单正则 · 按 SIM 卡槽可视化分流</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/images/screens/logs-expanded.png">
        <img src="docs/images/screens/logs-expanded.png" alt="转发日志展开详情" width="100%" />
      </a>
      <br />
      <strong>转发日志（展开详情）</strong><br />
      <sub>OTP 胶囊一键复制 · 命中规则 · 多通道 HTTP 状态与耗时</sub>
    </td>
  </tr>
</table>

### 二、通道配置、模板预览与规则沙盒

<table>
  <tr>
    <td align="center" width="25%">
      <a href="docs/images/screens/channel-picker.png">
        <img src="docs/images/screens/channel-picker.png" alt="选择推送通道类型" width="100%" />
      </a>
      <br />
      <strong>五大推送通道选择</strong><br />
      <sub>TG / 企微应用 / 企微群 / 飞书 / 通用 Webhook 预设</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/images/screens/channel-editor-telegram.png">
        <img src="docs/images/screens/channel-editor-telegram.png" alt="Telegram 通道编辑器" width="100%" />
      </a>
      <br />
      <strong>通道参数与即时测试</strong><br />
      <sub>HTML / MarkdownV2 · 静默发送 · 反代与代理配置</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/images/screens/rules-template.png">
        <img src="docs/images/screens/rules-template.png" alt="消息模板与实时预览" width="100%" />
      </a>
      <br />
      <strong>自定义模板与实时预览</strong><br />
      <sub>一键插入变量 Chips · 银行验证码渲染效果所见即所得</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/images/screens/rule-editor-sandbox.png">
        <img src="docs/images/screens/rule-editor-sandbox.png" alt="规则即时匹配测试沙盒" width="100%" />
      </a>
      <br />
      <strong>规则即时匹配测试沙盒</strong><br />
      <sub>实时验证关键词与正则命中结果 · 指定目标通道与优先级</sub>
    </td>
  </tr>
</table>

### 三、最近转发、失败重试与系统设置

<table>
  <tr>
    <td align="center" width="25%">
      <a href="docs/images/screens/overview-recent.png">
        <img src="docs/images/screens/overview-recent.png" alt="总览最近转发预览" width="100%" />
      </a>
      <br />
      <strong>首页最近转发预览</strong><br />
      <sub>保活快捷入口 · 短信/来电状态 · 验证码置顶高亮复制</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/images/screens/logs-retry.png">
        <img src="docs/images/screens/logs-retry.png" alt="失败诊断与一键重发" width="100%" />
      </a>
      <br />
      <strong>失败诊断与一键重发</strong><br />
      <sub>中文网络诊断 · 单独/批量重发 · 快递码与低电量事件</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/images/screens/settings-top.png">
        <img src="docs/images/screens/settings-top.png" alt="设备标识与双卡别名设置" width="100%" />
      </a>
      <br />
      <strong>设备标识与事件开关</strong><br />
      <sub>自定义 SIM 1 / SIM 2 别名 · 短信/来电/低电量阈值控制</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/images/screens/settings-bottom.png">
        <img src="docs/images/screens/settings-bottom.png" alt="熄屏防休眠与备份迁移" width="100%" />
      </a>
      <br />
      <strong>熄屏守护与配置迁移</strong><br />
      <sub>防休眠心跳 · 重试与去重窗口 · 主题切换 · JSON 导入导出</sub>
    </td>
  </tr>
</table>

### 四、深色模式实机截图

<table>
  <tr>
    <td align="center" width="50%">
      <a href="docs/images/screens/overview-dark.png">
        <img src="docs/images/screens/overview-dark.png" alt="深色模式总览" width="55%" />
      </a>
      <br />
      <strong>总览首页（深色模式）</strong><br />
      <sub>低眩光暗夜配色 · 完整指标、SIM 别名与保活状态</sub>
    </td>
    <td align="center" width="50%">
      <a href="docs/images/screens/logs-dark.png">
        <img src="docs/images/screens/logs-dark.png" alt="深色模式转发日志" width="55%" />
      </a>
      <br />
      <strong>转发日志（深色模式）</strong><br />
      <sub>展开查看验证码、命中规则与各通道延迟明细</sub>
    </td>
  </tr>
</table>

---

## 架构与捕获链路

```mermaid
flowchart LR
    subgraph Capture["三重冗余捕获层"]
        A1["高优先级广播<br/>静态 + 前台动态注册"]
        A2["短信库监听与补扫<br/>SmsContentObserver"]
        A3["系统短信通知兜底<br/>NotificationListener"]
        A4["来电 / 电池事件<br/>CallState & BatteryMonitor"]
    end

    subgraph Core["本地处理引擎"]
        B1["15s 跨层去重"]
        B2["智能 OTP 验证码提取"]
        B3["规则引擎<br/>SIM卡槽 · 白/黑名单 · 正则"]
    end

    subgraph Push["多通道并发推送与持久化"]
        C1["Telegram / 企微应用 / 企微群<br/>飞书卡片 / 自定义 Webhook"]
        C2["SQLite 日志留存<br/>自动保留最近 500 条"]
        C3["WorkManager 断网恢复<br/>指数退避自动重试"]
    end

    A1 & A2 & A3 --> B1
    A4 --> B3
    B1 --> B2 --> B3 --> C1
    C1 --> C2
    C1 -. "失败/断网" .-> C3 -. "恢复重发" .-> C1
```

---

## 核心特性

### 1. 三重短信捕获 + 跨层智能去重
针对国产 ROM（尤其华为/荣耀 HarmonyOS & EMUI）对静态广播的节流和验证码保护策略，内置三层冗余捕获链路：
- **第 1 层 · 高优先级广播**：静态（`priority=2147483647`）+ 前台服务内动态注册（`RECEIVER_EXPORTED`）双管齐下，支持多段长短信 PDU 自动拼接与双卡槽位/运营商识别。
- **第 2 层 · 短信库监听与轮询**：`SmsContentObserver` 监听 `content://sms` 变动并在后台周期补扫（启动时记录 `MAX(_id)` 基线，绝不重发历史旧短信）。
- **第 3 层 · 系统短信通知栏兜底**：`SmsNotificationListenerService` 仅白名单监听系统信息应用（华为/荣耀/小米/OPPO/vivo/三星/Google 信息等），兜底 5G 消息/RCS 与受保护的验证码通知。
- **跨层去重**：在可配置窗口（默认 15 秒，支持 0–30 秒调节）内对归一化后的短信内容自动去重（兼容通知栏显示联系人名而短信库显示号码的情况），同一条短信严格只转发一次。

### 2. 熄屏防休眠守护 & 离线可靠性
- **熄屏防休眠守护**（默认开启，不亮屏，可在设置中开关）：
  - 前台常驻服务持有自动续期的 `PARTIAL_WAKE_LOCK`（`SmsRelay:ScreenOffGuard`，4 分钟超时、每 3 分钟先申请新锁再释放旧锁）与低延迟 `WifiLock`（`SmsRelay:WifiGuard`）。
  - `AlarmManager` 每 60 秒发送 `ELAPSED_REALTIME_WAKEUP` 心跳脉冲，绕过 Doze 深度休眠。
  - 每次事件派发与重试全程持有 CPU/Wi-Fi 锁，确保弱网或代理下 HTTP 请求不会在黑屏中断。
  - 自动检测标准 Android 省电模式与华为 `power_saving_on=1`，在总览体检卡提示一键关闭。
- **持久化与离线重试**：SQLite 本地存储（自动保留最近 500 条日志）+ `WorkManager` 断网恢复指数退避自动重发 + 失败日志单通道/一键批量重发。

### 3. 五大内置推送通道
所有通道均支持一键发送测试消息、毫秒级延迟统计及中文错误诊断：

| 通道 | 核心能力 |
| --- | --- |
| **Telegram Bot** | HTML / MarkdownV2 / 纯文本、自定义 API 反代地址（兼容 Cloudflare Worker）、HTTP / SOCKS5 代理及认证、静默发送 |
| **企业微信自建应用** | 直推个人微信（配合「微信插件」）、`access_token` 线程安全缓存与过期自动刷新重发（`40001`/`40014`/`42001`）、自定义固定 IP 反代地址绕过 `60020` 可信 IP 白名单、支持企微微信插件远程 Ping / Pong 多机巡检 |
| **企业微信群机器人** | 支持 `markdown` / `text` 两种消息格式 |
| **飞书自定义机器人** | 支持 HMAC-SHA256 签名校验、按事件配色的 `interactive` 富文本卡片（含验证码高亮横幅） |
| **通用自定义 Webhook** | 支持 `POST`（JSON 安全转义 / 文本）与 `GET`（URL 编码）、自定义 Headers，内置 **Bark / Server酱 / 钉钉 / PushPlus** 一键预设 |

### 4. 规则引擎、智能验证码与多卡自定义
- **开箱即用**：默认启用全量转发，添加任意通道即可工作。
- **灵活规则**：支持按事件类型、SIM 卡槽（全部 / SIM 1 / SIM 2）、匹配模式（全部 / 白名单 / 黑名单）、匹配字段（发送方 / 内容 / 两者）、多关键词或正则表达式分流，内置实时匹配测试沙盒。
- **智能验证码提取 (OTP)**：自动识别中英文 4–8 位验证码，过滤年份/日期/手机号/金额，在日志和通知卡片中置顶高亮并支持点击复制。
- **自定义消息模板**：支持单/双花括号变量（如 `{otp}` / `{{otp}}`）与实时效果预览。
- **自定义 SIM 1 / SIM 2 名称**：在设置中为卡槽指定易读别名（如「主卡-移动」「副卡-银行」），全局联动总览、规则、日志与推送模板 `{sim}`。
- **配置导入导出**：支持导出/导入 JSON 配置包（可勾选脱敏密钥），多台备用机 10 秒完成迁移。

### 5. 现代极简 Material 3 界面
- 四栏底部导航：**总览 / 通道 / 规则 / 日志** + 顶部入口 **设置**。
- Edge-to-Edge 沉浸布局，支持 **跟随系统 / 浅色 / 深色** 主题切换。
- 首页内置 **权限与保活体检卡** 与 **一键模拟短信测试**，状态一目了然。

---

## 环境要求与构建安装

- **运行环境**：Android 8.0+（`minSdk = 26`，`targetSdk = 35`，`compileSdk = 37`）
- **构建工具**：JDK 17+（已在 JDK 25 / Android Studio JBR 验证）、Gradle 9.6.0、AGP 9.5.2、Kotlin 2.2.10

### 下载预编译 Release APK

前往 **[GitHub Releases](https://github.com/Only-Mystery/SMS_Relay/releases)** 下载最新版签名压缩安装包（如 `SmsRelay-v1.1.0-release.apk`，约 1.8 MB），直接在手机上安装，或通过 ADB 安装（使用 `-r` 可保留已有配置与日志）：
```bash
adb install -r SmsRelay-v1.1.0-release.apk
```

### 从源码本地构建
1. 克隆仓库后，在项目根目录创建 `local.properties`（已加入 `.gitignore`，切勿提交）：
   ```properties
   sdk.dir=你的Android_SDK路径
   ```
   Windows 示例：`sdk.dir=D\:\\AndroidSDK`
2. 运行单元测试并构建 Debug APK：
   ```powershell
   # Windows PowerShell
   .\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
   ```
   ```bash
   # macOS / Linux
   ./gradlew testDebugUnitTest assembleDebug --no-daemon
   ```
3. 通过 ADB 安装：
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
   Debug APK 输出路径：`app/build/outputs/apk/debug/app-debug.apk`

---

## 使用说明

### 一、首次启动：权限与后台保活配置

打开 App 后，在 **「总览」→「权限与保活体检卡」** 中逐项处理至全部就绪：

1. **基础权限**：授予「接收短信」「读取短信」「读取电话与卡槽状态」「通知权限（Android 13+）」。
2. **忽略电池优化**：点击 **「去设置」**，将信递设为「不优化 / 无限制」。
3. **开启通知使用权兜底**：点击 **「通知使用权（短信兜底）→ 去开启」**，启用 **「信递短信通知兜底监听」**。完成后首页状态卡将显示 **「广播 + 短信库 + 通知 三重监听」**。

#### 华为 / 荣耀（HarmonyOS & EMUI）必做设置
- **关闭「验证码安全保护」**：打开系统 **「信息」App → 右上角 ⋮ 设置 → 高级 → 关闭「验证码安全保护」**（系统默认开启，会拦截第三方应用的短信广播和短信库读取）。
- **应用启动管理**：点击首页体检卡 **「华为应用启动管理」**，找到 **信递** → 改为 **「手动管理」** → 同时开启 **允许自启动、允许关联启动、允许后台活动**。
- **关闭系统省电模式**：系统省电模式（`power_saving_on=1`）会在黑屏后冻结后台并延迟短信广播，建议关闭（体检卡检测到开启时会给出黄色 **「去关闭」** 提示）。

#### 类原生 / AOSP（Android 13–16）设置
- 确保已授予 `POST_NOTIFICATIONS` 与「忽略电池优化」。
- 精确闹钟权限（`SCHEDULE_EXACT_ALARM`）默认允许时可实现精确 60 秒熄屏心跳（未授予时自动降级为 `setAndAllowWhileIdle`）。
- 如需配合 Google 信息拦截 RCS/验证码通知，同样开启「通知使用权（短信兜底）」。

---

### 二、推送通道配置指南

进入 **「通道」** Tab → 点击右下角 **「添加通道」** 选择对应类型：

#### 1. Telegram Bot（推荐 + Cloudflare Worker 国内直连反代）
1. **创建机器人**：在 Telegram 联系 `@BotFather` 发送 `/newbot`，获取 `Bot Token`（形如 `123456789:AAH...`）。
2. **激活会话**：打开机器人聊天窗口点击 **`Start`**（机器人不能主动给未私聊的用户发消息）。
3. **获取 `Chat ID`**：私聊 `@userinfobot` 或 `@RawDataBot` 获取数字 ID（群组/频道为 `-100...` 负数 ID，需将机器人拉入群并设为管理员）。
4. **（国内网络推荐）部署 Cloudflare Worker 反代**：
   - 登录 Cloudflare Dashboard → **Workers & Pages → Create Worker**，粘贴以下代码并部署：
     ```javascript
     const TG_HOST = 'api.telegram.org';
     // 填你的 Bot Token 冒号前的数字 ID，防止他人盗用额度；留空 '' 则不限制
     const ALLOWED_BOT_ID = '123456789';

     export default {
       async fetch(request) {
         const url = new URL(request.url);
         const match = url.pathname.match(/^\/bot(\d+):[^/]+\/[a-zA-Z0-9_]+$/);
         if (!match) {
           return new Response('Not Found', { status: 404 });
         }
         if (ALLOWED_BOT_ID && match[1] !== ALLOWED_BOT_ID) {
           return new Response('Forbidden', { status: 403 });
         }

         const targetUrl = `https://${TG_HOST}${url.pathname}${url.search}`;
         const headers = new Headers(request.headers);
         headers.set('Host', TG_HOST);
         headers.delete('cf-connecting-ip');
         headers.delete('x-forwarded-for');

         return fetch(new Request(targetUrl, {
           method: request.method,
           headers,
           body: request.method === 'GET' || request.method === 'HEAD' ? undefined : request.body,
         }));
       },
     };
     ```
   - **重要**：由于 `*.workers.dev` 在国内大多无法直连，请在 Worker 的 **Settings → Domains & Routes → Custom Domain** 绑定一个托管在 Cloudflare DNS 下的自定义二级域名（如 `https://tg-relay.example.com`）。
   - 浏览器访问 `https://tg-relay.example.com/bot<你的BotToken>/getMe` 返回 `{"ok":true,...}` 即表示可用。
5. **填入信递**：填写 `Bot Token` 与 `Chat ID` → 展开 **「高级网络与代理设置」** → **自定义 API 反代地址** 填 `https://tg-relay.example.com`（只填到域名，不加 `/bot...`）→ 点击 **「发送测试」**。

#### 2. 企业微信自建应用（直推个人微信）
> **前置要求**：企业微信强制校验调用方出口 IP（`errcode 60020`），需要一台拥有**固定公网 IP** 的服务器/VPS 做反向代理（不能使用 Cloudflare Worker，因为其出口 IP 动态变化）。

1. **获取参数**：登录企业微信管理后台：
   - **我的企业 → 企业信息** → 复制 `CorpID`（通常以 `ww` 开头）。
   - **应用管理 → 自建 → 创建应用** → 复制 `AgentId`（数字）和 `Secret`（在企业微信 App 确认后查看）。
2. **绑定个人微信**：**我的企业 → 微信插件** → 使用个人微信扫描「邀请关注二维码」并关注，确保该成员在应用的「可见范围」内。
3. **配置固定 IP 反代**：在固定 IP 服务器的 Nginx 中仅放行两个接口：
   ```nginx
   server {
       listen 80; # 建议配置 443 + HTTPS 证书
       server_name wecom.example.com;

       location ~ ^/cgi-bin/(gettoken|message/send)$ {
           proxy_pass https://qyapi.weixin.qq.com;
           proxy_ssl_server_name on;
           proxy_set_header Host qyapi.weixin.qq.com;
           proxy_set_header X-Real-IP $remote_addr;
       }

       location / {
           return 404;
       }
   }
   ```
   将服务器公网 IPv4（`curl ifconfig.me`）填入自建应用详情页的 **「开发者接口 → 企业可信 IP」**。
4. **填入信递**：填写 `CorpID`、`AgentId`、`Secret`、`ToUser`（默认 `@all`）及反代地址（如 `https://wecom.example.com`，不加 `/cgi-bin`）→ 点击 **「发送测试」**。

##### 企微微信插件远程 Ping / Pong 巡检（可选）
配合部署在固定 IP VPS 上的轻量级零依赖 Go 桥接服务（[`bridge/README.md`](bridge/README.md)），可在个人微信「微信插件」或企业微信中直接发送指令，实时查看一台或多台备用机的运行健康状态（纯文本 + Emoji 排版，完整兼容微信插件；巡检过程与短信转发完全隔离，不写入转发日志，也不计入今日转发统计）：

- **支持指令**（不区分大小写）：
  - `Ping`：并发巡检全部已注册设备，返回**摘要视图**（在线状态、电量、RTT 延迟、SIM 卡状态、今日转发统计与异常提醒）。
  - `Ping <设备名>`（支持空格指定多台）：命中单台设备时返回**完整健康体检详情**（设备型号与版本、运行时长、三重监听与熄屏守护状态、双卡运营商/网络制式、Wi-Fi/流量与权限省电体检等）；命中多台时返回摘要视图。
  - `Help`：查看指令说明与所有已注册设备及当前在线状态。
  - `Forget <设备名>`：从服务端持久化列表中移除已下线的旧设备记录。
- **App 端开启方式**：在「企业微信自建应用」通道编辑器中展开 **「远程 Ping / Pong 巡检」**，打开 **「启用企微远程 Ping 巡检」**，填写与 VPS 端一致的 **Bridge 鉴权密钥**（`BRIDGE_SECRET`）。**Bridge WebSocket 地址**可留空，应用会依据上方的 `API 地址` 自动推导（`https://wecom.example.com` → `wss://wecom.example.com/ws`，自定义端口 HTTP 反代如 `http://wecom.example.com:8080` → `ws://wecom.example.com:8080/ws`），也可手动覆盖。
- **回调配置要点**：企业微信管理后台「接收消息 → 设置 API 接收」的 URL **必须填写 `/wecom/callback`**（如 `https://wecom.example.com/wecom/callback`，切勿误填 `/healthz`，否则会提示 `openapi回调地址请求不通过`）；请先在企微页面生成 `Token` 与 `EncodingAESKey`、填入 VPS 配置并启动 `smsrelay-bridge` + 重载 Nginx，最后再回到企微后台点击 **保存**。
- **完整部署指南**：Go + systemd、Docker 与宝塔面板（BT Panel）Nginx 反向代理配置详见 [`bridge/README.md`](bridge/README.md)。

#### 3. 企业微信群机器人 / 飞书自定义机器人 / 通用 Webhook
- **企业微信群机器人**：在群内添加机器人获取 Webhook URL，支持 `markdown` / `text`。
- **飞书自定义机器人**：填写 Webhook URL，可选填写安全设置的签名密钥（`signSecret`），内置 HMAC-SHA256 自动加签与事件配色卡片。
- **通用 Webhook**：编辑器内点击 **Bark / Server酱 / 钉钉 / PushPlus** 预设按钮一键填充模板，替换自己的 Key/URL 即可使用。

---

### 三、SIM 卡自定义名称、规则模板与多机迁移

- **编辑 SIM 卡名称**：进入 **「设置 → 设备标识」**，在 **「SIM 1 自定义名称」** / **「SIM 2 自定义名称」** 中填写别名（如 `主卡-移动`、`副卡-银行`），留空则自动恢复显示系统识别的运营商信息。修改后会同步生效于总览状态条、规则卡片、日志详情及推送消息的 `{sim}` 变量。
- **模板变量速查**（支持单花括号 `{var}` 与双花括号 `{{var}}`）：

  | 变量 | 含义 |
  | --- | --- |
  | `{device}` | 设备备注名 |
  | `{event}` / `{event_type}` | 事件中文名 / 枚举名 |
  | `{sender}` | 发送方号码 / 来电号码 |
  | `{sim}` | 卡槽名（优先使用自定义 SIM 名称） |
  | `{otp}` | 智能提取的验证码 |
  | `{content}` | 短信或事件正文 |
  | `{time}` | 格式化时间（`yyyy-MM-dd HH:mm:ss`） |
  | `{battery}` | 电量百分比（如 `20%`） |

- **多机配置迁移**：在旧手机 **「设置 → 数据与备份 → 导入 / 导出」** 导出 JSON（迁移自用时可取消勾选「脱敏导出密钥」），发送到新手机后点击导入即可一键同步全部通道、规则与设置（含自定义 SIM 名称）。

---

## 目录结构

```text
app/src/main/java/com/smsrelay/app/
├── model/       # 数据模型（EventType / ChannelConfig / ForwardRule / RelayEvent / ForwardLog / AppSettings）
├── contracts/   # 核心接口契约（RelayRepository / PushDispatcher / RuleEngine / DeviceHealthProvider / EventPipelineContract）
├── domain/      # 领域逻辑（OtpExtractor / TemplateRenderer / DefaultRuleEngine）
├── push/        # 5 大推送通道与 OkHttp 工厂（Telegram / WeComApp / WeComBot / FeishuBot / GenericWebhook）
├── data/        # SQLite 持久化仓库与 JSON 导入导出编解码（RelayDatabaseHelper / ConfigJsonCodec / DefaultRelayRepository）
├── receiver/    # 广播接收器（SmsReceiver / CallStateReceiver / BootReceiver / ScreenOffWakeupReceiver）
├── service/     # 前台服务、三重监听、熄屏锁、远程 Ping 桥接与离线重试（RelayForegroundService / SmsContentObserver / SmsNotificationListenerService / WakeLockGuard / BatteryMonitor / TelemetryCollector / WeComPingBridgeManager / EventPipeline / ForwardWorker）
└── ui/          # Jetpack Compose Material 3 界面（theme / components / viewmodel / screens）

bridge/          # 配套零依赖 Go 企业微信远程 Ping / Pong 巡检桥接服务（含 Dockerfile / systemd / Nginx 示例）
```

---

## 常见问题排查

| 现象 | 排查建议 |
| --- | --- |
| 华为/荣耀收不到验证码短信 | 关闭系统「信息 → 设置 → 高级 → 验证码安全保护」，并开启「通知使用权（短信兜底）」 |
| 亮屏转发正常，黑屏不转发 | 确认「设置 → 熄屏防休眠守护」已开启；关闭系统省电模式；在系统启动管理中将信递设为「手动管理」并允许后台活动 |
| Telegram 测试超时 | 避免使用国内受阻的 `*.workers.dev`，改为给 Cloudflare Worker 绑定自己的域名（Custom Domain） |
| 企微自建应用报 `60020` | 出口 IP 未加入企微可信 IP 白名单，需通过固定公网 IP 服务器反代并在后台填写该 IPv4 |
| 企微远程 Ping 回调报 `openapi回调地址请求不通过` | 确认企微「设置 API 接收」URL 以 `/wecom/callback` 结尾（而非 `/healthz`），且已先将 `Token`/`EncodingAESKey` 写入服务端配置、启动 `smsrelay-bridge` 并重载 Nginx 后再点击保存 |
| 模拟短信正常但真实短信无记录 | 检查首页权限体检卡是否全部就绪，以及「设置 → 监听事件 → 监听短信」是否开启 |

---

## 许可证

本项目基于 [GNU General Public License v3.0](LICENSE) 开源。请遵守当地法律法规及电信/即时通讯平台服务条款。
