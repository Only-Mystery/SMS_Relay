package com.smsrelay.app.push

import com.smsrelay.app.contracts.PushResult
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.RelayEvent
import com.smsrelay.app.model.WeComBotMsgType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

class WeComBotSender(
    private val baseClient: OkHttpClient = OkHttpFactory.baseClient
) {

    suspend fun send(
        config: ChannelPayload.WeComBot,
        formattedTitle: String,
        formattedContent: String,
        event: RelayEvent
    ): PushResult = withContext(Dispatchers.IO) {
        val webhookUrl = config.webhookUrl.trim()
        if (webhookUrl.isEmpty()) {
            return@withContext PushResult(success = false, errorMessage = "请先填写企业微信群机器人 Webhook 地址")
        }
        if (!webhookUrl.startsWith("https://", ignoreCase = true) &&
            !webhookUrl.startsWith("http://", ignoreCase = true)
        ) {
            return@withContext PushResult(success = false, errorMessage = "Webhook 地址必须以 http:// 或 https:// 开头")
        }

        val payload = when (config.msgType) {
            WeComBotMsgType.MARKDOWN -> {
                val md = buildString {
                    if (formattedTitle.isNotBlank()) {
                        append("### ").append(formattedTitle.trim())
                    }
                    if (!event.otpCode.isNullOrBlank()) {
                        if (isNotEmpty()) append("\n")
                        append("> **验证码：**<font color=\"info\">")
                            .append(event.otpCode.trim())
                            .append("</font>")
                    }
                    if (formattedContent.isNotBlank()) {
                        if (isNotEmpty()) append("\n\n")
                        append(formattedContent.trim())
                    }
                }
                JSONObject().apply {
                    put("msgtype", WeComBotMsgType.MARKDOWN.wireValue)
                    put("markdown", JSONObject().put("content", md))
                }
            }
            WeComBotMsgType.TEXT -> {
                val text = buildString {
                    if (formattedTitle.isNotBlank()) append(formattedTitle.trim())
                    if (!event.otpCode.isNullOrBlank()) {
                        if (isNotEmpty()) append("\n")
                        append("验证码：${event.otpCode.trim()}")
                    }
                    if (formattedContent.isNotBlank()) {
                        if (isNotEmpty()) append("\n\n")
                        append(formattedContent.trim())
                    }
                }
                JSONObject().apply {
                    put("msgtype", WeComBotMsgType.TEXT.wireValue)
                    put("text", JSONObject().put("content", text))
                }
            }
        }

        val request = Request.Builder()
            .url(webhookUrl)
            .post(payload.toString().toRequestBody(OkHttpFactory.JSON_MEDIA_TYPE))
            .build()

        try {
            baseClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                val snippet = OkHttpFactory.truncateSnippet(rawBody)
                val json = parseJsonObject(rawBody)
                val errCode = if (json != null && json.has("errcode")) json.optInt("errcode", -1) else null
                val errMsg = json?.optString("errmsg")?.takeIf { it.isNotBlank() }

                if (response.isSuccessful && errCode == 0) {
                    PushResult(
                        success = true,
                        httpCode = response.code,
                        rawResponseSnippet = snippet
                    )
                } else {
                    PushResult(
                        success = false,
                        httpCode = response.code,
                        errorMessage = mapWeComBotError(errCode ?: response.code, errMsg),
                        rawResponseSnippet = snippet
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            PushResult(success = false, errorMessage = OkHttpFactory.friendlyNetworkError(e))
        } catch (e: IllegalArgumentException) {
            PushResult(
                success = false,
                errorMessage = "企业微信群机器人 Webhook 地址无效：${e.message ?: "请检查 URL 格式"}"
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

    private fun mapWeComBotError(errCode: Int, errMsg: String?): String {
        val detail = if (!errMsg.isNullOrBlank()) "（$errMsg）" else ""
        return when (errCode) {
            93000 -> "企业微信群机器人 Webhook Key 无效或机器人已被移除$detail"
            45009 -> "企业微信群机器人触发频率限制（每分钟最多 20 条）$detail"
            40058 -> "企业微信群机器人消息内容超过长度限制$detail"
            40008 -> "企业微信群机器人消息类型无效$detail"
            else -> "企业微信群机器人发送失败 (errcode=$errCode)$detail"
        }
    }
}
