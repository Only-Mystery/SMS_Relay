package com.smsrelay.app.push

import com.smsrelay.app.contracts.PushResult
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.ProxyType
import com.smsrelay.app.model.RelayEvent
import com.smsrelay.app.model.TelegramParseMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

class TelegramSender(
    private val baseClient: OkHttpClient = OkHttpFactory.baseClient
) {

    suspend fun send(
        config: ChannelPayload.Telegram,
        formattedTitle: String,
        formattedContent: String,
        event: RelayEvent
    ): PushResult = withContext(Dispatchers.IO) {
        val token = config.botToken.trim()
        val chatId = config.chatId.trim()
        if (token.isEmpty()) {
            return@withContext PushResult(success = false, errorMessage = "请先填写 Telegram Bot Token")
        }
        if (chatId.isEmpty()) {
            return@withContext PushResult(success = false, errorMessage = "请先填写 Telegram Chat ID")
        }

        val usingProxy = config.proxyType != ProxyType.NONE &&
            config.proxyHost.isNotBlank() &&
            config.proxyPort in 1..65535
        if (config.proxyType != ProxyType.NONE && !usingProxy) {
            return@withContext PushResult(
                success = false,
                errorMessage = "代理配置不完整，请填写有效的代理主机和端口 (1-65535)"
            )
        }

        val baseUrl = OkHttpFactory.normalizeBaseUrl(
            config.apiBaseUrl,
            ChannelPayload.Telegram.DEFAULT_API_BASE_URL
        )
        val endpoint = "$baseUrl/bot$token/sendMessage"
        val messageText = formatMessage(config.parseMode, formattedTitle, formattedContent, event.otpCode)

        val payloadJson = JSONObject().apply {
            put("chat_id", chatId)
            put("text", messageText)
            put("disable_notification", config.disableNotification)
            put("disable_web_page_preview", true)
            when (config.parseMode) {
                TelegramParseMode.HTML -> put("parse_mode", TelegramParseMode.HTML.wireValue)
                TelegramParseMode.MARKDOWN_V2 -> put("parse_mode", TelegramParseMode.MARKDOWN_V2.wireValue)
                TelegramParseMode.PLAIN -> Unit
            }
        }

        val client = OkHttpFactory.createClient(
            base = baseClient,
            proxyType = config.proxyType,
            proxyHost = config.proxyHost,
            proxyPort = config.proxyPort,
            proxyUsername = config.proxyUsername,
            proxyPassword = config.proxyPassword
        )

        val request = Request.Builder()
            .url(endpoint)
            .post(payloadJson.toString().toRequestBody(OkHttpFactory.JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                val snippet = OkHttpFactory.truncateSnippet(rawBody)
                val parsed = parseJsonObject(rawBody)
                val ok = parsed?.optBoolean("ok", false) ?: false

                if (response.isSuccessful && ok) {
                    return@withContext PushResult(
                        success = true,
                        httpCode = response.code,
                        rawResponseSnippet = snippet
                    )
                }

                val errorCode = parsed?.optInt("error_code", response.code) ?: response.code
                val description = parsed?.optString("description")?.takeIf { it.isNotBlank() }
                val retryAfter = parsed?.optJSONObject("parameters")?.optInt("retry_after", 0) ?: 0
                val friendlyError = mapTelegramError(errorCode, description, retryAfter, usingProxy)
                PushResult(
                    success = false,
                    httpCode = response.code,
                    errorMessage = friendlyError,
                    rawResponseSnippet = snippet
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            PushResult(
                success = false,
                errorMessage = OkHttpFactory.friendlyNetworkError(e, usingProxy = usingProxy)
            )
        } catch (e: IllegalArgumentException) {
            PushResult(
                success = false,
                errorMessage = "Telegram API 地址无效：${e.message ?: "请检查 URL 格式"}"
            )
        }
    }

    private fun parseJsonObject(raw: String): JSONObject? {
        if (raw.isBlank()) return null
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun mapTelegramError(
        errorCode: Int,
        description: String?,
        retryAfterSeconds: Int,
        usingProxy: Boolean
    ): String {
        val descSuffix = if (!description.isNullOrBlank()) "（$description）" else ""
        return when (errorCode) {
            401 -> "Bot Token 无效或已失效，请检查 @BotFather 发放的 Token$descSuffix"
            403 -> "机器人无权向该会话发送消息（请确认已启动机器人或已加入群组）$descSuffix"
            404 -> "请求路径不存在，请检查自定义 API Base URL 或 Bot Token$descSuffix"
            407 -> "代理服务器需要认证，请检查代理用户名和密码$descSuffix"
            429 -> {
                val waitHint = if (retryAfterSeconds > 0) "，建议 ${retryAfterSeconds} 秒后重试" else ""
                "Telegram 请求频率受限$waitHint$descSuffix"
            }
            400 -> {
                if (description?.contains("chat not found", ignoreCase = true) == true) {
                    "未找到指定 Chat ID，请确认 Chat ID 正确且已向机器人发送过消息$descSuffix"
                } else {
                    "Telegram 请求参数或格式错误$descSuffix"
                }
            }
            else -> {
                val proxyNote = if (usingProxy) "（当前已启用代理）" else ""
                "Telegram 发送失败 (HTTP $errorCode)$descSuffix$proxyNote"
            }
        }
    }

    companion object {
        private val MARKDOWN_V2_SPECIAL_CHARS = setOf(
            '_', '*', '[', ']', '(', ')', '~', '`', '>', '#', '+', '-', '=', '|', '{', '}', '.', '!'
        )

        fun escapeHtml(text: String): String {
            return buildString(text.length + 16) {
                for (ch in text) {
                    when (ch) {
                        '&' -> append("&amp;")
                        '<' -> append("&lt;")
                        '>' -> append("&gt;")
                        else -> append(ch)
                    }
                }
            }
        }

        fun escapeMarkdownV2(text: String): String {
            return buildString(text.length + 16) {
                for (ch in text) {
                    if (ch == '\\' || ch in MARKDOWN_V2_SPECIAL_CHARS) {
                        append('\\')
                    }
                    append(ch)
                }
            }
        }

        fun formatMessage(
            parseMode: TelegramParseMode,
            title: String,
            content: String,
            otpCode: String?
        ): String {
            val cleanTitle = title.trim()
            val cleanContent = content.trim()
            val cleanOtp = otpCode?.trim()?.takeIf { it.isNotEmpty() }

            return when (parseMode) {
                TelegramParseMode.HTML -> buildString {
                    if (cleanTitle.isNotEmpty()) {
                        append("<b>").append(escapeHtml(cleanTitle)).append("</b>")
                    }
                    if (cleanOtp != null) {
                        if (isNotEmpty()) append("\n")
                        append("验证码：<code>").append(escapeHtml(cleanOtp)).append("</code>")
                    }
                    if (cleanContent.isNotEmpty()) {
                        if (isNotEmpty()) append("\n\n")
                        append(escapeHtml(cleanContent))
                    }
                }
                TelegramParseMode.MARKDOWN_V2 -> buildString {
                    if (cleanTitle.isNotEmpty()) {
                        append('*').append(escapeMarkdownV2(cleanTitle)).append('*')
                    }
                    if (cleanOtp != null) {
                        if (isNotEmpty()) append("\n")
                        append("验证码：`").append(escapeMarkdownV2(cleanOtp)).append('`')
                    }
                    if (cleanContent.isNotEmpty()) {
                        if (isNotEmpty()) append("\n\n")
                        append(escapeMarkdownV2(cleanContent))
                    }
                }
                TelegramParseMode.PLAIN -> buildString {
                    if (cleanTitle.isNotEmpty()) append(cleanTitle)
                    if (cleanOtp != null) {
                        if (isNotEmpty()) append("\n")
                        append("验证码：").append(cleanOtp)
                    }
                    if (cleanContent.isNotEmpty()) {
                        if (isNotEmpty()) append("\n\n")
                        append(cleanContent)
                    }
                }
            }
        }
    }
}
