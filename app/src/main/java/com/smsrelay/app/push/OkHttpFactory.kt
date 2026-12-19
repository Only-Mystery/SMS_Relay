package com.smsrelay.app.push

import com.smsrelay.app.model.ProxyType
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

object OkHttpFactory {

    val JSON_MEDIA_TYPE: MediaType = "application/json; charset=utf-8".toMediaType()
    val TEXT_MEDIA_TYPE: MediaType = "text/plain; charset=utf-8".toMediaType()

    const val DEFAULT_CONNECT_TIMEOUT_SECONDS = 15L
    const val DEFAULT_READ_TIMEOUT_SECONDS = 20L
    const val DEFAULT_WRITE_TIMEOUT_SECONDS = 20L
    const val DEFAULT_CALL_TIMEOUT_SECONDS = 30L
    const val DEFAULT_SNIPPET_MAX_LENGTH = 240

    val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(DEFAULT_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(DEFAULT_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(DEFAULT_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(DEFAULT_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun createClient(
        base: OkHttpClient = baseClient,
        proxyType: ProxyType = ProxyType.NONE,
        proxyHost: String = "",
        proxyPort: Int = 0,
        proxyUsername: String = "",
        proxyPassword: String = ""
    ): OkHttpClient {
        val trimmedHost = proxyHost.trim()
        if (proxyType == ProxyType.NONE || trimmedHost.isEmpty() || proxyPort !in 1..65535) {
            return base
        }

        val javaProxyType = when (proxyType) {
            ProxyType.HTTP -> Proxy.Type.HTTP
            ProxyType.SOCKS -> Proxy.Type.SOCKS
            ProxyType.NONE -> Proxy.Type.DIRECT
        }

        val builder = base.newBuilder()
            .proxy(Proxy(javaProxyType, InetSocketAddress.createUnresolved(trimmedHost, proxyPort)))

        if (proxyType == ProxyType.HTTP && proxyUsername.isNotBlank()) {
            val credential = Credentials.basic(proxyUsername, proxyPassword)
            builder.proxyAuthenticator(Authenticator { _, response ->
                if (response.request.header("Proxy-Authorization") != null) {
                    null
                } else {
                    response.request.newBuilder()
                        .header("Proxy-Authorization", credential)
                        .build()
                }
            })
        }

        return builder.build()
    }

    fun normalizeBaseUrl(rawUrl: String, defaultUrl: String): String {
        val trimmed = rawUrl.trim().ifBlank { defaultUrl }
        return trimmed.trimEnd('/')
    }

    fun truncateSnippet(body: String?, maxLength: Int = DEFAULT_SNIPPET_MAX_LENGTH): String? {
        if (body.isNullOrBlank()) return null
        val compact = body.trim().replace(Regex("""\s+"""), " ")
        return if (compact.length <= maxLength) compact else compact.take(maxLength) + "…"
    }

    fun friendlyNetworkError(throwable: Throwable, usingProxy: Boolean = false): String {
        val proxyHint = if (usingProxy) "，请检查代理服务器地址、端口及认证信息" else ""
        return when (throwable) {
            is UnknownHostException -> "域名解析失败：无法连接到 ${throwable.message ?: "目标服务器"}$proxyHint"
            is SocketTimeoutException -> "请求超时：服务器响应过慢$proxyHint"
            is ConnectException -> "连接被拒绝或网络不可达$proxyHint"
            is SSLException -> "TLS/SSL 安全连接失败：${throwable.message ?: "证书校验异常"}$proxyHint"
            is SocketException -> "网络连接中断：${throwable.message ?: "连接异常"}$proxyHint"
            is InterruptedIOException -> "请求已超时或被中断$proxyHint"
            else -> "网络请求失败：${throwable.message ?: throwable::class.java.simpleName}$proxyHint"
        }
    }
}
