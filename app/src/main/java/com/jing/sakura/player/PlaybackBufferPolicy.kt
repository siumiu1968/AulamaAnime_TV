package com.jing.sakura.player

/** Durations are playout time, so at 2x we need twice as much encoded media. */
internal class PlaybackBufferPolicy {
    private var stalled = false
    private var lastStallMs: Long? = null
    private var recoveryMs = 2_500L

    fun thresholdMs(rebuffering: Boolean, nowMs: Long): Long {
        if (rebuffering && !stalled) {
            recoveryMs = if (lastStallMs?.let { nowMs - it < 60_000 } == true) 5_000 else 2_500
            lastStallMs = nowMs
        }
        stalled = rebuffering
        return when {
            rebuffering -> recoveryMs
            lastStallMs?.let { nowMs - it < 60_000 } == true -> 2_500L
            else -> 900L
        }
    }

    fun started() { stalled = false }
}

internal fun playoutBufferMs(bufferedUs: Long, speed: Float): Long =
    (bufferedUs / 1_000.0 / speed.coerceAtLeast(0.1f)).toLong()

/** Leave headroom for the decoder, artwork and the current media queue. */
internal fun hasPlaybackHeadroom(): Boolean {
    val runtime = Runtime.getRuntime()
    return runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory() >= 32L * 1024 * 1024
}

internal fun sharedLinkSlowed(previousRate: Long, bytes: Long, elapsedNanos: Long): Boolean =
    elapsedNanos >= 100_000_000L &&
        bytes * 1_000_000_000L / elapsedNanos < previousRate * 3 / 5

internal fun parallelism(bytesPerSecond: Long, bufferedMs: Long, headroom: Boolean): Int = when {
    !headroom || bufferedMs >= 15_000 || bytesPerSecond >= 2_000_000 -> 1
    bufferedMs >= 7_000 || bytesPerSecond >= 1_000_000 -> 2
    bytesPerSecond >= 500_000 -> 3
    else -> 4
}
