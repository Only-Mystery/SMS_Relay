package com.smsrelay.app.service

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.smsrelay.app.AppContainerHolder
import com.smsrelay.app.data.DefaultRelayRepository
import com.smsrelay.app.model.ChannelDeliveryResult
import com.smsrelay.app.model.DeliveryStatus
import java.util.concurrent.TimeUnit

class ForwardWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val logId = inputData.getString(KEY_LOG_ID)
        val channelId = inputData.getString(KEY_CHANNEL_ID)
        val initialAttempt = inputData.getInt(KEY_ATTEMPT_COUNT, 1)

        if (logId.isNullOrBlank() || channelId.isNullOrBlank()) {
            return Result.failure()
        }

        val container = AppContainerHolder.instance
            ?: return if (runAttemptCount < 3) Result.retry() else Result.failure()

        val repository = container.repository
        (repository as? DefaultRelayRepository)?.ensureLoaded()

        val settings = repository.settings.value
        val maxRetries = settings.maxRetries.coerceIn(0, 6)
        val currentAttempt = initialAttempt + runAttemptCount + 1

        val pipeline = container.eventPipeline as? EventPipeline
        if (pipeline != null) {
            val outcome = pipeline.executeWorkerRetry(
                logId = logId,
                channelId = channelId,
                currentAttempt = currentAttempt,
                maxRetries = maxRetries
            )
            return when (outcome) {
                WorkerRetryOutcome.SUCCESS -> Result.success()
                WorkerRetryOutcome.RETRY -> Result.retry()
                WorkerRetryOutcome.TERMINAL_FAILURE -> Result.failure()
            }
        }

        // Fallback if a non-default EventPipeline implementation is wired.
        val log = repository.getLogById(logId) ?: return Result.failure()
        val channel = repository.channels.value.firstOrNull { it.id == channelId }
            ?: return Result.failure()
        if (!channel.enabled) return Result.failure()

        val pushResult = container.pushDispatcher.send(
            channel = channel,
            event = log.event,
            formattedTitle = log.event.title,
            formattedContent = log.event.content
        )

        val willRetry = !pushResult.success && (runAttemptCount + 1) < maxRetries
        val status = when {
            pushResult.success -> DeliveryStatus.SUCCESS
            willRetry -> DeliveryStatus.RETRYING
            else -> DeliveryStatus.FAILED
        }
        repository.updateDeliveryResult(
            logId = logId,
            result = ChannelDeliveryResult(
                channelId = channel.id,
                channelName = channel.name,
                channelType = channel.type,
                status = status,
                latencyMs = pushResult.latencyMs,
                httpCode = pushResult.httpCode,
                errorMessage = pushResult.errorMessage,
                attemptCount = currentAttempt,
                timestamp = System.currentTimeMillis()
            )
        )

        return when {
            pushResult.success -> Result.success()
            willRetry -> Result.retry()
            else -> Result.failure()
        }
    }

    companion object {
        const val KEY_LOG_ID = "log_id"
        const val KEY_CHANNEL_ID = "channel_id"
        const val KEY_ATTEMPT_COUNT = "attempt_count"

        fun enqueue(
            context: Context,
            logId: String,
            channelId: String,
            attemptCount: Int = 1,
            initialDelaySeconds: Long = 10L
        ) {
            try {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

                val data = workDataOf(
                    KEY_LOG_ID to logId,
                    KEY_CHANNEL_ID to channelId,
                    KEY_ATTEMPT_COUNT to attemptCount
                )

                val request = OneTimeWorkRequestBuilder<ForwardWorker>()
                    .setConstraints(constraints)
                    .setInputData(data)
                    .setInitialDelay(initialDelaySeconds, TimeUnit.SECONDS)
                    .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL,
                        15L,
                        TimeUnit.SECONDS
                    )
                    .addTag("forward_retry")
                    .addTag("log_$logId")
                    .build()

                val uniqueWorkName = "retry_${logId}_${channelId}"
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    uniqueWorkName,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            } catch (_: Exception) {
                // Swallow WorkManager scheduling issues in restricted/test environments.
            }
        }
    }
}

enum class WorkerRetryOutcome {
    SUCCESS,
    RETRY,
    TERMINAL_FAILURE
}
