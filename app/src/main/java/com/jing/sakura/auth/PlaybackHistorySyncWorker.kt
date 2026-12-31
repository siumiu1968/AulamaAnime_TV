package com.jing.sakura.auth

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.koin.core.context.GlobalContext
import java.io.IOException
import java.util.concurrent.TimeUnit

class PlaybackHistorySyncWorker(
    appContext: Context,
    workerParameters: WorkerParameters
) : CoroutineWorker(appContext, workerParameters) {
    override suspend fun doWork(): Result {
        val koin = runCatching { GlobalContext.get() }.getOrNull() ?: return Result.retry()
        val repository = koin.get<AulamaAuthRepository>()
        val accountKey = repository.session.value?.account?.email.orEmpty()
        if (accountKey.isBlank()) return Result.success()

        val queue = koin.get<PlaybackHistorySyncQueue>()
        val sent = flushPlaybackHistory(
            queue.pendingForAccount(accountKey),
            upload = { repository.syncPlaybackHistory(it, accountKey) },
            acknowledge = { queue.removeIfCurrent(accountKey, it) }
        )
        val sameViewer = repository.session.value?.account?.email == accountKey
        return if (!sent && sameViewer) Result.retry() else Result.success()
    }
}

internal suspend fun flushPlaybackHistory(
    pending: List<QueuedPlaybackHistory>,
    upload: suspend (PlaybackHistoryPayload) -> Boolean,
    acknowledge: (PlaybackHistoryPayload) -> Unit
): Boolean {
    var complete = true
    for (row in pending) {
        currentCoroutineContext().ensureActive()
        val sent = try {
            upload(row.payload)
        } catch (_: IOException) {
            // Keep this checkpoint and the rest of the batch for WorkManager's backoff.
            currentCoroutineContext().ensureActive()
            return false
        }
        if (sent) acknowledge(row.payload) else complete = false
    }
    return complete
}

object PlaybackHistorySyncScheduler {
    private const val UNIQUE_WORK = "aulama-playback-history-sync"

    fun enqueue(context: Context, periodicSave: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<PlaybackHistorySyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            UNIQUE_WORK,
            if (periodicSave) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE,
            request
        )
    }
}
