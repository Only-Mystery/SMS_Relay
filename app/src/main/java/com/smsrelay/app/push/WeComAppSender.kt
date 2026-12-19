package com.smsrelay.app.push

import com.smsrelay.app.contracts.PushResult
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.RelayEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

class WeComAppSender(
    private val baseClient: OkHttpClient = OkHttpFactory.baseClient,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    data class CachedToken(
        val accessToken: String,
        val expiresAtMs: Long
    )

    private val tokenCache = ConcurrentHashMap<String, CachedToken>()
    private val keyLocks = ConcurrentHashMap<String, Mutex>()

    fun clearTokenCache() {
        tokenCache.clear()
    }

    suspend fun send(
        config: ChannelPayload.WeComApp,
        formattedTitle: String,
        formattedContent: String,
        event: RelayEvent
    ): PushResult = withContext(Dispatchers.IO) {
        val corpId = config.corpId.trim()
        val corpSecret = config.corpSecret.trim()
        val agentId = config.agentId.trim().toIntOrNull()
        val toUser = config.toUser.trim().ifBlank { ChannelPayload.WeComApp.DEFAULT_TO_USER }

        if (corpId.isEmpty()) {
            return@withContext PushResult(success = false, errorMessage = "请先填写企业微信 CorpID")
        }
        if (corpSecret.isEmpty()) {
            return@withContext PushResult(success = false, errorMessage = "请先填写企业微信应用 Secret")
        }
        if (agentId == null) {
            return@withContext PushResult(success = false, errorMessage = "企业微信 AgentID 必须为数字")
        }

        val baseUrl = OkHttpFactory.normalizeBaseUrl(
            config.apiBaseUrl,
            ChannelPayload.WeComApp.DEFAULT_API_BASE_URL
        )
        val cacheKey = "$baseUrl|$corpId|$corpSecret"

        val textContent = buildString {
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

        try {
            var tokenResult = getAccessToken(baseUrl, corpId, corpSecret, cacheKey, forceRefresh = false)
            if (tokenResult.failure != null) {
                return@withContext tokenResult.failure
            }

            val firstAttempt = postMessage(baseUrl, tokenResult.token!!, agentId, toUser, textContent)
            if (firstAttempt.errCode in TOKEN_EXPIRED_CODES) {
                tokenCache.remove(cacheKey)
                tokenResult = getAccessToken(baseUrl, corpId, corpSecret, cacheKey, forceRefresh = true)
                if (tokenResult.failure != null) {
                    return@withContext tokenResult.failure
                }
                return@withContext postMessage(baseUrl, tokenResult.token!!, agentId, toUser, textContent).result
            }

            firstAttempt.result
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            PushResult(success = false, errorMessage = OkHttpFactory.friendlyNetworkError(e))
        } catch (e: IllegalArgumentException) {
            PushResult(
                success = false,
                errorMessage = "企业微信 API 地址无效：${e.message ?: "请检查自定义反代 URL"}"
            )
        }
    }

    private data class TokenOutcome(
        val token: String? = null,
        val failure: PushResult? = null
    )

    private data class SendOutcome(
        val errCode: Int?,
        val result: PushResult
    )

    private suspend fun getAccessToken(
        baseUrl: String,
        corpId: String,
        corpSecret: String,
        cacheKey: String,
        forceRefresh: Boolean
    ): TokenOutcome {
        if (!forceRefresh) {
            val cached = tokenCache[cacheKey]
            if (cached != null && (cached.expiresAtMs - clock()) >= REFRESH_MARGIN_MS) {
                return TokenOutcome(token = cached.accessToken)
            }
        }

        val mutex = keyLocks.computeIfAbsent(cacheKey) { Mutex() }
        return mutex.withLock {
            if (!forceRefresh) {
                val cached = tokenCache[cacheKey]
                if (cached != null && (cached.expiresAtMs - clock()) >= REFRESH_MARGIN_MS) {
                    return@withLock TokenOutcome(token = cached.accessToken)
                }
            }

            val url = "$baseUrl/cgi-bin/gettoken".toHttpUrlOrNull()
                ?.newBuilder()
                ?.addQueryParameter("corpid", corpId)
                ?.addQueryParameter("corpsecret", corpSecret)
                ?.build()
                ?: return@withLock TokenOutcome(
                    failure = PushResult(success = false, errorMessage = "企业微信 API Base URL 格式错误")
                )

            val request = Request.Builder().url(url).get().build()
            baseClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                val snippet = OkHttpFactory.truncateSnippet(rawBody)
                val json = parseJsonObject(rawBody)
                val errCode = json?.optInt("errcode", -1) ?: -1
                val accessToken = json?.optString("access_token").orEmpty()

                if (response.isSuccessful && errCode == 0 && accessToken.isNotBlank()) {
                    val expiresInSeconds = json?.optLong("expires_in", 7200L) ?: 7200L
                    val expiresAtMs = clock() + (expiresInSeconds * 1000L)
                    tokenCache[cacheKey] = CachedToken(accessToken, expiresAtMs)
                    TokenOutcome(token = accessToken)
                } else {
                    val errMsg = json?.optString("errmsg")?.takeIf { it.isNotBlank() }
                    TokenOutcome(
                        failure = PushResult(
                            success = false,
                            httpCode = response.code,
                            errorMessage = mapWeComError(errCode, errMsg, isTokenStep = true),
                            rawResponseSnippet = snippet
                        )
                    )
                }
            }
        }
    }

    private fun postMessage(
        baseUrl: String,
        accessToken: String,
        agentId: Int,
        toUser: String,
        textContent: String
    ): SendOutcome {
        val url = "$baseUrl/cgi-bin/message/send".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("access_token", accessToken)
            ?.build()
            ?: return SendOutcome(
                errCode = null,
                result = PushResult(success = false, errorMessage = "企业微信 API Base URL 格式错误")
            )

        val payload = JSONObject().apply {
            put("touser", toUser)
            put("msgtype", "text")
            put("agentid", agentId)
            put("text", JSONObject().put("content", textContent))
            put("enable_duplicate_check", 0)
        }

        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(OkHttpFactory.JSON_MEDIA_TYPE))
            .build()

        baseClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            val snippet = OkHttpFactory.truncateSnippet(rawBody)
            val json = parseJsonObject(rawBody)
            val errCode = if (json != null && json.has("errcode")) json.optInt("errcode", -1) else null
            val errMsg = json?.optString("errmsg")?.takeIf { it.isNotBlank() }

            return if (response.isSuccessful && errCode == 0) {
                SendOutcome(
                    errCode = 0,
                    result = PushResult(
                        success = true,
                        httpCode = response.code,
                        rawResponseSnippet = snippet
                    )
                )
            } else {
                SendOutcome(
                    errCode = errCode,
                    result = PushResult(
                        success = false,
                        httpCode = response.code,
                        errorMessage = mapWeComError(errCode ?: response.code, errMsg, isTokenStep = false),
                        rawResponseSnippet = snippet
                    )
                )
            }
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

    private fun mapWeComError(errCode: Int, errMsg: String?, isTokenStep: Boolean): String {
        val detail = if (!errMsg.isNullOrBlank()) "（$errMsg）" else ""
        return when (errCode) {
            60020 -> IP_BLOCKED_MESSAGE
            40001 -> "企业微信凭据无效，请检查 CorpSecret 是否正确$detail"
            40013 -> "企业微信 CorpID 无效$detail"
            40014 -> "企业微信 access_token 无效，请检查应用凭据$detail"
            42001 -> "企业微信 access_token 已过期$detail"
            40056 -> "企业微信 AgentID 无效$detail"
            45009 -> "企业微信接口调用超过频率限制$detail"
            60011 -> "企业微信应用无权限操作目标成员$detail"
            81013 -> "接收人账号无效，请检查 ToUser 配置（默认 @all）$detail"
            else -> {
                val stage = if (isTokenStep) "获取 Token 失败" else "消息发送失败"
                "企业微信$stage (errcode=$errCode)$detail"
            }
        }
    }

    companion object {
        const val REFRESH_MARGIN_MS = 120_000L
        const val IP_BLOCKED_MESSAGE =
            "企业微信拦截了当前出口 IP，请配置自定义反代地址或在企微后台添加可信 IP"
        val TOKEN_EXPIRED_CODES: Set<Int> = setOf(40001, 40014, 42001)
    }
}
