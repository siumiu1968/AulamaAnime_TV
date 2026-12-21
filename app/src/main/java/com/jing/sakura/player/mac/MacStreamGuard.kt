package com.jing.sakura.player.mac

internal fun supportsMacSpeed(speed: Float) = speed in 0.5f..3f

/** Playback state is delivered on the main thread. A READY shorter than a
 * polling interval must still end the previous buffering interval. */
internal class MacStreamGuard {
    private var bufferingSince: Long? = null

    private var sampleAt = -1L
    private var samplePosition = 0L
    private var sampleDrops = 0

    fun resetRate() { sampleAt = -1L }

    // Measure the actual playback clock. A 60 Hz display may intentionally present fewer
    // frames at 3x, so a lower presentation rate alone does not indicate a slow stream.
    fun behind(now: Long, position: Long, speed: Float, dropped: Int, bufferedMs: Long): Boolean {
        if (bufferingSince != null || speed <= 1f || bufferedMs < 5_000) {
            resetRate()
            return false
        }
        if (sampleAt < 0 || position < samplePosition || dropped < sampleDrops) {
            sampleAt = now
            samplePosition = position
            sampleDrops = dropped
            return false
        }
        val elapsed = now - sampleAt
        if (elapsed < 6_000) return false
        val slow = position - samplePosition < elapsed * speed * 0.85f ||
            (dropped - sampleDrops) * 1000L > elapsed * 6
        sampleAt = now
        samplePosition = position
        sampleDrops = dropped
        return slow
    }

    fun playback(buffering: Boolean, now: Long) {
        resetRate()
        bufferingSince = if (buffering) now else null
    }

    // A source change may spend most of the first interval loading a remote keyframe.
    // Only actual decoder input buys more time. A hung renderer still has a hard limit.
    fun stalled(now: Long, lastFrame: Long = 0L): Boolean = bufferingSince?.let { start ->
        now - maxOf(start, lastFrame) >= 12_000L || now - start >= 30_000L
    } ?: false

    // A seek opens a fresh authenticated stream. Never renew a retired stream
    // while its replacement is buffering. The Mac enforces its own 90 s limit.
    fun lease(accepted: Long?, now: Long): Lease = when {
        accepted == null || bufferingSince != null -> Lease.WAIT
        now - accepted >= 75_000L -> Lease.EXPIRED
        now - accepted >= 45_000L -> Lease.RENEW
        else -> Lease.WAIT
    }

    enum class Lease { WAIT, RENEW, EXPIRED }
}
