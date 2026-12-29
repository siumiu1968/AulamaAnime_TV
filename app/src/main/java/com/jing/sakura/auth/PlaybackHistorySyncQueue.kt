package com.jing.sakura.auth

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.security.MessageDigest

data class QueuedPlaybackHistory(
    val accountFingerprint: String,
    val payload: PlaybackHistoryPayload
) {
    // One offline checkpoint per episode. Advancing to episode 2 must not drop episode 1.
    internal val key get() = "$accountFingerprint:${payload.sourceTypeId}:${payload.animeId}:${payload.episodeId}"
}

internal fun MutableMap<String, QueuedPlaybackHistory>.retainCheckpoint(next: QueuedPlaybackHistory) {
    val prior = get(next.key)?.payload
    if (prior != null) {
        if (prior.updatedAt > next.payload.updatedAt) return
        val blank = next.payload.currentTimeSeconds == 0.0 && next.payload.durationSeconds == 0.0 && !next.payload.completed
        if (blank && (prior.currentTimeSeconds > 0.0 || prior.durationSeconds > 0.0 || prior.completed)) return
    }
    put(next.key, next)
}

class PlaybackHistorySyncQueue(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES,
        Context.MODE_PRIVATE
    )
    private val gson = Gson()
    private val queueType = object : TypeToken<LinkedHashMap<String, QueuedPlaybackHistory>>() {}.type

    @Synchronized
    fun enqueue(accountKey: String, payload: PlaybackHistoryPayload) {
        val fingerprint = fingerprint(accountKey)
        if (fingerprint.isBlank()) return
        val queue = readQueue()
        queue.retainCheckpoint(QueuedPlaybackHistory(fingerprint, payload))
        val retained = queue.values
            .sortedByDescending { it.payload.updatedAt }
            .take(MAX_PENDING_ITEMS)
            .associateByTo(linkedMapOf()) { it.key }
        writeQueue(retained)
    }

    @Synchronized
    fun pendingForAccount(accountKey: String): List<QueuedPlaybackHistory> {
        val fingerprint = fingerprint(accountKey)
        if (fingerprint.isBlank()) return emptyList()
        return readQueue().values
            .filter { it.accountFingerprint == fingerprint }
            .sortedBy { it.payload.updatedAt }
    }

    @Synchronized
    fun removeIfCurrent(accountKey: String, payload: PlaybackHistoryPayload) {
        val fingerprint = fingerprint(accountKey)
        if (fingerprint.isBlank()) return
        val queue = readQueue()
        val key = QueuedPlaybackHistory(fingerprint, payload).key
        if (queue[key]?.payload != payload) return
        queue.remove(key)
        writeQueue(queue)
    }

    private fun readQueue(): LinkedHashMap<String, QueuedPlaybackHistory> {
        val raw = preferences.getString(KEY_QUEUE, null) ?: return linkedMapOf()
        return runCatching {
            // Re-index legacy, per-show keys without discarding outstanding uploads.
            gson.fromJson<LinkedHashMap<String, QueuedPlaybackHistory>>(raw, queueType)
                ?.values?.associateByTo(linkedMapOf()) { it.key } ?: linkedMapOf()
        }.getOrElse { linkedMapOf() }
    }

    private fun writeQueue(queue: Map<String, QueuedPlaybackHistory>) {
        preferences.edit().putString(KEY_QUEUE, gson.toJson(queue)).commit()
    }

    private fun fingerprint(accountKey: String): String {
        val normalized = accountKey.trim().lowercase()
        if (normalized.isBlank()) return ""
        return MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val PREFERENCES = "aulama_playback_history_sync"
        private const val KEY_QUEUE = "pending_history"
        private const val MAX_PENDING_ITEMS = 200
    }
}
