package com.jing.sakura.player.mac

/** Playback state is delivered on the main thread. A READY shorter than a
 * polling interval must still end the previous buffering interval. */
internal class MacStreamGuard {
    private var bufferingSince: Long? = null

    fun playback(buffering: Boolean, now: Long) {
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
