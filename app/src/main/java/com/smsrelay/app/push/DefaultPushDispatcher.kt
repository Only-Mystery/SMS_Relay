package com.smsrelay.app.push

import com.smsrelay.app.contracts.PushDispatcher
import com.smsrelay.app.contracts.PushResult
import com.smsrelay.app.domain.TemplateRenderer
import com.smsrelay.app.model.AppSettings
import com.smsrelay.app.model.ChannelConfig
import com.smsrelay.app.model.ChannelPayload
import com.smsrelay.app.model.EventType
import com.smsrelay.app.model.RelayEvent
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import java.util.UUID

class DefaultPushDispatcher(
    private val baseClient: OkHttpClient = OkHttpFactory.baseClient,
    private val telegramSender: TelegramSender = TelegramSender(baseClient),
    private val weComAppSender: WeComAppSender = WeComAppSender(baseClient),
    private val weComBotSender: WeComBotSender = WeComBotSender(baseClient),
    private val feishuBotSender: FeishuBotSender = FeishuBotSender(baseClient),
    private val genericWebhookSender: GenericWebhookSender = GenericWebhookSender(baseClient)
) : PushDispatcher {

    override suspend fun send(
        channel: ChannelConfig,
        event: RelayEvent,
        formattedTitle: String,
        formattedContent: String
    ): PushResult {
        val startNanos = System.nanoTime()
        return try {
            val result = when (val payload = channel.payload) {
                is ChannelPayload.Telegram -> telegramSender.send(
                    config = payload,
                    formattedTitle = formattedTitle,
                    formattedContent = formattedContent,
                    event = event
                )
                is ChannelPayload.WeComApp -> weComAppSender.send(
                    config = payload,
                    formattedTitle = formattedTitle,
                    formattedContent = formattedContent,
                    event = event
                )
                is ChannelPayload.WeComBot -> weComBotSender.send(
                    config = payload,
                    formattedTitle = formattedTitle,
                    formattedContent = formattedContent,
                    event = event
                )
                is ChannelPayload.FeishuBot -> feishuBotSender.send(
                    config = payload,
                    formattedTitle = formattedTitle,
                    formattedContent = formattedContent,
                    event = event
                )
                is ChannelPayload.GenericWebhook -> genericWebhookSender.send(
                    config = payload,
                    formattedTitle = formattedTitle,
                    formattedContent = formattedContent,
                    event = event
                )
            }
            val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
            result.copy(
                latencyMs = elapsedMs,
                rawResponseSnippet = OkHttpFactory.truncateSnippet(result.rawResponseSnippet)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
            PushResult(
                success = false,
                latencyMs = elapsedMs,
                errorMessage = "通道调用异常：${e.message ?: e::class.java.simpleName}"
            )
        }
    }

    override suspend fun test(channel: ChannelConfig, deviceAlias: String): PushResult {
        val alias = deviceAlias.trim().ifBlank { AppSettings.DEFAULT_DEVICE_ALIAS }
        val testEvent = RelayEvent(
            id = "test-${UUID.randomUUID()}",
            type = EventType.TEST,
            title = "[$alias] 通道连通性测试",
            content = "这是一条来自「信递 · SmsRelay」的测试消息，收到即说明「${channel.name}」配置正常。",
            sender = "SmsRelay",
            simSlot = 0,
            simLabel = "测试",
            otpCode = "654321",
            timestamp = System.currentTimeMillis(),
            deviceAlias = alias
        )
        val formattedTitle = TemplateRenderer.buildTitle(testEvent, alias)
        val formattedContent = TemplateRenderer.render(
            event = testEvent,
            settings = AppSettings(deviceAlias = alias)
        )
        return send(
            channel = channel,
            event = testEvent,
            formattedTitle = formattedTitle,
            formattedContent = formattedContent
        )
    }
}
