package com.smsrelay.app.push

import com.smsrelay.app.contracts.PushResult
import com.smsrelay.app.domain.TemplateRenderer
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.HttpMethod
import com.smsrelay.app.model.RelayEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class GenericWebhookSender(
    private val baseClient: OkHttpClient = OkHttpFactory.baseClient
) {

    suspend fun send(
        config: ChannelPayload.GenericWebhook,
        formattedTitle: String,
        formattedContent: String,
        event: RelayEvent
    ): PushResult = withContext(Dispatchers.IO) {
        val rawUrl = config.url.trim()
        if (rawUrl.isEmpty()) {
            return@withContext PushResult(success = false, errorMessage = "请先填写 Webhook 请求地址")
        }
        if (!rawUrl.startsWith("https://", ignoreCase = true) &&
            !rawUrl.startsWith("http://", ignoreCase = true)
        ) {
            return@withContext PushResult(success = false, errorMessage = "Webhook 地址必须以 http:// 或 https:// 开头")
        }

        val customHeaders = try {
            parseHeaders(config.headersJson)
        } catch (e: IllegalArgumentException) {
            return@withContext PushResult(
                success = false,
                errorMessage = "自定义请求头 JSON 格式错误：${e.message ?: "请检查语法"}"
            )
        }

        val replacements = TemplateRenderer.buildReplacements(
            event = event,
            formattedTitle = formattedTitle,
            formattedContent = formattedContent
        )

        val resolvedUrl = TemplateRenderer.substitutePlaceholders(rawUrl, replacements) { value ->
            urlEncode(value)
        }

        val requestBuilder = Request.Builder().url(resolvedUrl)
        var explicitContentType: String? = null
        customHeaders.forEach { (key, value) ->
            requestBuilder.header(key, value)
            if (key.equals("Content-Type", ignoreCase = true)) {
                explicitContentType = value
            }
        }

        when (config.method) {
            HttpMethod.GET -> {
                requestBuilder.get()
            }
            HttpMethod.POST -> {
                val rawTemplate = config.bodyTemplate.ifBlank {
                    ChannelPayload.GenericWebhook.DEFAULT_BODY_TEMPLATE
                }
                val isJsonBody = isJsonPayload(rawTemplate, explicitContentType)
                val bodyText = if (isJsonBody) {
                    TemplateRenderer.substitutePlaceholders(rawTemplate, replacements) { value ->
                        escapeJsonString(value)
                    }
                } else {
                    TemplateRenderer.substitutePlaceholders(rawTemplate, replacements)
                }

                val mediaType = explicitContentType?.toMediaTypeOrNull()
                    ?: if (isJsonBody) OkHttpFactory.JSON_MEDIA_TYPE else OkHttpFactory.TEXT_MEDIA_TYPE
                requestBuilder.post(bodyText.toRequestBody(mediaType))
            }
        }

        try {
            baseClient.newCall(requestBuilder.build()).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                val snippet = OkHttpFactory.truncateSnippet(rawBody)
                if (response.isSuccessful) {
                    PushResult(
                        success = true,
                        httpCode = response.code,
                        rawResponseSnippet = snippet
                    )
                } else {
                    PushResult(
                        success = false,
                        httpCode = response.code,
                        errorMessage = "Webhook 返回异常状态码 HTTP ${response.code}" +
                            (if (response.message.isNotBlank()) "（${response.message}）" else ""),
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
                errorMessage = "Webhook 请求参数或地址无效：${e.message ?: "请检查配置"}"
            )
        }
    }

    private fun parseHeaders(headersJson: String): Map<String, String> {
        val trimmed = headersJson.trim()
        if (trimmed.isEmpty() || trimmed == "{}") return emptyMap()
        val json = try {
            JSONObject(trimmed)
        } catch (e: Exception) {
            throw IllegalArgumentException(e.message ?: "无法解析 JSON 对象")
        }
        val result = LinkedHashMap<String, String>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next().trim()
            if (key.isEmpty()) continue
            val value = json.opt(key)?.toString().orEmpty()
            result[key] = value
        }
        return result
    }

    private fun isJsonPayload(template: String, contentType: String?): Boolean {
        if (contentType != null) {
            if (contentType.contains("json", ignoreCase = true)) return true
            if (contentType.startsWith("text/", ignoreCase = true) ||
                contentType.contains("x-www-form-urlencoded", ignoreCase = true)
            ) {
                return false
            }
        }
        val trimmed = template.trim()
        return trimmed.startsWith('{') || trimmed.startsWith('[')
    }

    companion object {
        fun escapeJsonString(value: String): String {
            val quoted = JSONObject.quote(value)
            return if (quoted.length >= 2 && quoted.startsWith('"') && quoted.endsWith('"')) {
                quoted.substring(1, quoted.length - 1)
            } else {
                quoted
            }
        }

        fun urlEncode(value: String): String {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
        }
    }
}
