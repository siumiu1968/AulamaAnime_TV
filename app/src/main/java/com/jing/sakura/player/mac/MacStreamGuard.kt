package com.jing.sakura.player.mac

internal fun supportsMacSpeed(speed: Float) = speed in 0.5f..3f

/** Playback state is delivered on the main thread. A READY shorter than a
 * polling interval must still end the previous buffering interval. */
internal class MacStreamGuard {
    private var bufferingSince: Long? = null

    private var sampleAt = -1L
    private var samplePosition = 0L
    private var sampleDrops = 0
    private var sampleRendered: Int? = null
    private var healthyWindows = 0

    private var lastWindowSlow = false
    private var decoderAt = -1L
    private var decoderDrops = 0
    private var decoderRendered: Int? = null

    private var retryUsed = false
    private var stableSince: Long? = null

    fun newSpeedSession() {
        retryUsed = false
        stableSince = null
    }

    // A seek or pause cannot rearm a failed retry. Only sustained healthy
    // assisted playback (or leaving fast playback) grants another attempt.
    fun retryAtSpeed(now: Long, speed: Float, stable: Boolean, buffered: Long): Boolean {
        if (retryUsed || !stable || speed <= 1f || speed > 2f || buffered < 20_000) {
            stableSince = null
            return false
        }
        val start = stableSince ?: now.also { stableSince = it }
        if (now - start < 12_000L) return false
        retryUsed = true
        return true
    }

    fun resetRate() {
        stableSince = null
        decoderAt = -1L
        decoderRendered = null
        resetClock()
    }

    private fun resetClock() {
        sampleAt = -1L
        sampleRendered = null
        lastWindowSlow = false
        healthyWindows = 0
    }

    // At 2x a decoder can discard late pictures yet still show a smooth 24 fps.
    // Only discount those drops with measured output. Clock stalls still count.
    private fun smooth(before: Int?, after: Int?, elapsed: Long): Boolean =
        before != null && after != null && (after - before) * 1000L >= 20L * elapsed

    fun behind(now: Long, position: Long, speed: Float, dropped: Int, bufferedMs: Long,
               rendered: Int? = null): Boolean {
        if (speed <= 1f || bufferedMs < 5_000) {
            resetRate()
            return false
        }
        if (rendered != null && (rendered < (sampleRendered ?: 0) || rendered < (decoderRendered ?: 0))) {
            resetRate()
        }
        // READY/BUFFERING can alternate many times per second when the decoder is
        // overloaded. Only count actual drops across those edges, never time spent waiting.
        if (decoderAt < 0 || dropped < decoderDrops || now - decoderAt >= 6_000) {
            val overloaded = decoderAt >= 0 && now > decoderAt &&
                (dropped - decoderDrops) * 1000L > (now - decoderAt) * 16 &&
                !smooth(decoderRendered, rendered, now - decoderAt)
            decoderAt = now
            decoderDrops = dropped
            decoderRendered = rendered
            if (overloaded) return true
        }
        if (bufferingSince != null) return false
        if (sampleAt < 0 || position < samplePosition || dropped < sampleDrops) {
            resetClock()
            sampleAt = now
            samplePosition = position
            sampleDrops = dropped
            sampleRendered = rendered
            return false
        }
        val elapsed = now - sampleAt
        if (elapsed < 6_000) return false
        val progress = (position - samplePosition) / (elapsed * speed)
        val lost = (dropped - sampleDrops) * 1000L
        val delivered = smooth(sampleRendered, rendered, elapsed)
        val slow = progress < 0.85f || (lost > elapsed * 6 && !delivered)
        if (retryUsed) {
            healthyWindows = if (!slow && delivered) healthyWindows + 1 else 0
            if (healthyWindows >= 5) retryUsed = false
        }
        // A burst of late pictures after a seek can cost one sample. Confirm
        // moderate lag twice. A near-stall or severe decoder overload cannot wait.
        val bypass = slow && (lastWindowSlow || progress < 0.55f || speed > 2f)
        lastWindowSlow = slow
        sampleAt = now
        samplePosition = position
        sampleDrops = dropped
        sampleRendered = rendered
        return bypass
    }

    fun playback(buffering: Boolean, now: Long) {
        stableSince = null
        resetClock()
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
