package com.smsrelay.app.push

import com.smsrelay.app.contracts.PushResult
import com.smsrelay.app.domain.TemplateRenderer
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.FeishuBotMsgType
import com.smsrelay.app.model.RelayEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class FeishuBotSender(
    private val baseClient: OkHttpClient = OkHttpFactory.baseClient,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000L }
) {

    suspend fun send(
        config: ChannelPayload.FeishuBot,
        formattedTitle: String,
        formattedContent: String,
        event: RelayEvent
    ): PushResult = withContext(Dispatchers.IO) {
        val webhookUrl = config.webhookUrl.trim()
        if (webhookUrl.isEmpty()) {
            return@withContext PushResult(success = false, errorMessage = "请先填写飞书群机器人 Webhook 地址")
        }
        if (!webhookUrl.startsWith("https://", ignoreCase = true) &&
            !webhookUrl.startsWith("http://", ignoreCase = true)
        ) {
            return@withContext PushResult(success = false, errorMessage = "Webhook 地址必须以 http:// 或 https:// 开头")
        }

        val payload = JSONObject().apply {
            val secret = config.signSecret.trim()
            if (secret.isNotEmpty()) {
                val timestamp = clockSeconds()
                put("timestamp", timestamp.toString())
                put("sign", computeSignature(timestamp, secret))
            }

            when (config.msgType) {
                FeishuBotMsgType.INTERACTIVE -> {
                    put("msg_type", FeishuBotMsgType.INTERACTIVE.wireValue)
                    put("card", buildInteractiveCard(formattedTitle, formattedContent, event))
                }
                FeishuBotMsgType.TEXT -> {
                    put("msg_type", FeishuBotMsgType.TEXT.wireValue)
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
                    put("content", JSONObject().put("text", text))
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
                val statusOk = isFeishuSuccess(json)

                if (response.isSuccessful && statusOk) {
                    PushResult(
                        success = true,
                        httpCode = response.code,
                        rawResponseSnippet = snippet
                    )
                } else {
                    val code = when {
                        json == null -> response.code
                        json.has("code") -> json.optInt("code", -1)
                        json.has("StatusCode") -> json.optInt("StatusCode", -1)
                        else -> response.code
                    }
                    val message = json?.optString("msg")?.takeIf { it.isNotBlank() }
                        ?: json?.optString("StatusMessage")?.takeIf { it.isNotBlank() }
                    PushResult(
                        success = false,
                        httpCode = response.code,
                        errorMessage = mapFeishuError(code, message),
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
                errorMessage = "飞书群机器人 Webhook 地址无效：${e.message ?: "请检查 URL 格式"}"
            )
        }
    }

    private fun buildInteractiveCard(
        formattedTitle: String,
        formattedContent: String,
        event: RelayEvent
    ): JSONObject {
        val headerColor = headerColorForEvent(event.type)
        val elements = JSONArray()

        val otp = event.otpCode?.trim()?.takeIf { it.isNotEmpty() }
        if (otp != null) {
            elements.put(
                JSONObject().apply {
                    put("tag", "div")
                    put(
                        "text",
                        JSONObject().apply {
                            put("tag", "lark_md")
                            put("content", "**验证码：$otp**")
                        }
                    )
                }
            )
            elements.put(JSONObject().put("tag", "hr"))
        }

        if (formattedContent.isNotBlank()) {
            elements.put(
                JSONObject().apply {
                    put("tag", "div")
                    put(
                        "text",
                        JSONObject().apply {
                            put("tag", "lark_md")
                            put("content", formattedContent.trim())
                        }
                    )
                }
            )
        }

        val noteParts = buildList {
            add(event.type.displayName)
            if (event.deviceAlias.isNotBlank()) add(event.deviceAlias.trim())
            val sim = TemplateRenderer.formatSimLabel(event)
            if (sim.isNotBlank()) add(sim)
            add(TemplateRenderer.formatTimestamp(event.timestamp))
        }
        elements.put(
            JSONObject().apply {
                put("tag", "note")
                put(
                    "elements",
                    JSONArray().put(
                        JSONObject().apply {
                            put("tag", "plain_text")
                            put("content", noteParts.joinToString(" · "))
                        }
                    )
                )
            }
        )

        return JSONObject().apply {
            put(
                "config",
                JSONObject().apply {
                    put("wide_screen_mode", true)
                    put("enable_forward", true)
                }
            )
            put(
                "header",
                JSONObject().apply {
                    put("template", headerColor)
                    put(
                        "title",
                        JSONObject().apply {
                            put("tag", "plain_text")
                            put("content", formattedTitle.trim().ifBlank { event.type.displayName })
                        }
                    )
                }
            )
            put("elements", elements)
        }
    }

    private fun isFeishuSuccess(json: JSONObject?): Boolean {
        if (json == null) return false
        if (json.has("code")) return json.optInt("code", -1) == 0
        if (json.has("StatusCode")) return json.optInt("StatusCode", -1) == 0
        return false
    }

    private fun parseJsonObject(raw: String): JSONObject? {
        if (raw.isBlank()) return null
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun mapFeishuError(code: Int, message: String?): String {
        val detail = if (!message.isNullOrBlank()) "（$message）" else ""
        return when (code) {
            19021 -> "飞书签名校验失败，请检查签名密钥与手机系统时间是否同步$detail"
            19022 -> "飞书机器人拦截了当前出口 IP，请检查机器人 IP 白名单设置$detail"
            19024 -> "消息未包含飞书机器人要求的自定义关键词$detail"
            9499, 11232 -> "飞书群机器人触发频率限制，请稍后重试$detail"
            else -> "飞书群机器人发送失败 (code=$code)$detail"
        }
    }

    companion object {
        fun computeSignature(timestampSeconds: Long, secret: String): String {
            val stringToSign = "$timestampSeconds\n$secret"
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(stringToSign.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            val signData = mac.doFinal(ByteArray(0))
            return Base64.getEncoder().encodeToString(signData)
        }

        fun headerColorForEvent(eventType: EventType): String {
            return when (eventType) {
                EventType.SMS -> "blue"
                EventType.CALL_INCOMING, EventType.CALL_MISSED -> "orange"
                EventType.BATTERY_LOW -> "red"
                EventType.BATTERY_CHARGING, EventType.BATTERY_DISCHARGING -> "indigo"
                EventType.TEST -> "green"
            }
        }
    }
}
