package com.jing.sakura.player.mac

import java.io.EOFException

// A cancelled seek may still occupy the Mac's single handshake slot. Only
// retry an early EOF, before a writer can consume any of the queued samples.
internal inline fun <T> openMacVideoChannel(
    cancelled: () -> Boolean,
    wait: (Long) -> Unit = { Thread.sleep(it) },
    open: () -> T,
): T {
    var retries = 0
    while (!cancelled()) {
        try {
            return open()
        } catch (e: EOFException) {
            if (cancelled() || retries >= 2) throw e
            wait(if (retries++ == 0) 300L else 800L)
        }
    }
    throw InterruptedException()
}

/** Main-thread, per episode. A successful handshake alone does not prove
 * that the Mac can deliver video. Keep the backoff until we see its output. */
internal class MacReconnect {
    private var attempts = 0
    private var consecutiveFailures = 0
    private var nextAt = 0L
    private var restoredAt: Long? = null
    var pending = false
        private set

    private var checkSlotAt = 0L

    fun due(now: Long) = now >= checkSlotAt && (!pending || now >= nextAt)

    fun waitForSlot(now: Long) {
        pending = false
        consecutiveFailures = 0
        checkSlotAt = now + 15_000L
    }

    fun restored(now: Long) {
        checkSlotAt = 0L
        if (!pending) return
        pending = false
        consecutiveFailures = 0
        restoredAt = now
    }

    // First interruption requests a fresh session immediately. Warn only
    // after three failed recovery attempts and keep trying in the background.
    fun interrupted(now: Long): Boolean {
        if (restoredAt?.let { now - it >= 30_000L } == true) attempts = 0
        restoredAt = null
        if (pending) consecutiveFailures++
        pending = true
        nextAt = now + delays[attempts]
        attempts = (attempts + 1).coerceAtMost(delays.lastIndex)
        return consecutiveFailures == 3
    }

    private companion object {
        val delays = longArrayOf(0, 2_000, 5_000, 10_000, 20_000, 30_000)
    }
}
