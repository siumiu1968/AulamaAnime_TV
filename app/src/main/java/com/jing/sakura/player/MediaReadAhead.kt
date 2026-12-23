package com.jing.sakura.player

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import java.io.InterruptedIOException
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** One bounded, cancellable GET. Never run a speculative request on the player's loader thread. */
internal class MediaReadAhead private constructor(
    private val call: Call, limit: Long, accept: (Response) -> Boolean
) {
    var bytesPerSecond = 0L
        private set

    private val task = FutureTask<Response?> {
        val started = System.nanoTime()
        call.execute().use { response ->
            val body = response.body ?: return@use null
            if (!accept(response) || body.contentLength() > limit) return@use null
            val source = body.source()
            if (source.request(limit + 1)) return@use null
            val buffer = Buffer()
            source.readAll(buffer)
            if (buffer.size == 0L || body.contentLength().let { it >= 0 && it != buffer.size }) return@use null
            bytesPerSecond = buffer.size * 1_000_000_000L / (System.nanoTime() - started).coerceAtLeast(1L)
            response.newBuilder().body(buffer.asResponseBody(body.contentType(), buffer.size)).build()
        }
    }

    fun cancel() {
        call.cancel()
        task.cancel(true)
    }

    fun take(waitMs: Long): Response? = try {
        task.get(waitMs, TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        cancel()
        Thread.currentThread().interrupt()
        throw InterruptedIOException("Media load interrupted")
    } catch (_: TimeoutException) {
        cancel()
        null
    } catch (_: ExecutionException) {
        null
    } catch (_: CancellationException) {
        null
    }

    companion object {
        // Initial stream plus at most three workers, then up to four after takeover. No backlog.
        private val workers = ThreadPoolExecutor(0, 4, 10, TimeUnit.SECONDS, SynchronousQueue()) {
            task: Runnable -> Thread(task, "TV media fetch").apply { isDaemon = true }
        }

        fun start(client: OkHttpClient, request: Request, limit: Long,
                  accept: (Response) -> Boolean): MediaReadAhead? {
            val pending = MediaReadAhead(client.newCall(request), limit, accept)
            return try {
                workers.execute(pending.task)
                pending
            } catch (_: RejectedExecutionException) {
                null
            }
        }
    }
}

internal fun Response.identityEncoding() =
    header("Content-Encoding")?.equals("identity", ignoreCase = true) != false
