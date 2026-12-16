package com.jing.sakura

import android.content.SharedPreferences
import coil.disk.DiskCache
import coil.intercept.Interceptor
import coil.request.ImageResult
import coil.request.SuccessResult
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val DAY_MS = 86_400_000L
internal const val POSTER_IDLE_MS = 30 * DAY_MS

/** Coil owns the image files and enforces the size limit. Track usage across app launches. */
internal class PosterCache(
    private val disk: DiskCache,
    private val usage: SharedPreferences,
    private val io: CoroutineScope
) : Interceptor {
    private val loading = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private var lastSweep = 0L

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        // Only poster requests set an explicit disk key. Leave avatars and local artwork alone.
        val key = request.diskCacheKey ?: return chain.proceed(request)
        val done = CompletableDeferred<Unit>()
        while (true) {
            val pending = loading.putIfAbsent(key, done) ?: break
            pending.await()
        }
        try {
            // A thumbnail and its backdrop share bytes but need different decoded sizes.
            val result = chain.proceed(request)
            if (result is SuccessResult) io.launch { record(key) }
            return result
        } finally {
            loading.remove(key)
            done.complete(Unit)
        }
    }

    // Never scan the index, open files or write preferences on the UI thread.
    @Synchronized
    internal fun record(key: String? = null, now: Long = System.currentTimeMillis()) {
        val seenAt = key?.let { usage.getLong(it, 0L) } ?: 0L
        val refresh = key != null && (seenAt == 0L || now - seenAt !in 0 until DAY_MS)
        val sweep = lastSweep == 0L || now - lastSweep !in 0 until DAY_MS
        if (!refresh && !sweep) return
        val edit = usage.edit()
        if (refresh) edit.putLong(key, now)
        if (sweep) {
            lastSweep = now
            for ((id, seen) in usage.all) {
                // Hits are coalesced for a day. Leave that margin before expiring a file.
                if (id == key || seen !is Long || now - seen < POSTER_IDLE_MS + DAY_MS ||
                    loading.containsKey(id)) continue
                // LRU eviction or the OS may already have removed the image.
                runCatching { disk.remove(id) }.onSuccess { edit.remove(id) }
            }
        }
        edit.apply()
    }
}
