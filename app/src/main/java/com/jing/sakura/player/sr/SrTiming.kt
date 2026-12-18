package com.jing.sakura.player.sr

/** Compare against Media3's media clock, not wall time since the start of an episode. */
internal class SrTiming {
    companion object { const val PREROLL = 28 }

    private var primedAt = -1L
    private var queued = 0
    val ready get() = queued >= 2
    private var sent = Long.MIN_VALUE
    private var lagSince = -1L
    private var lastDisplay = -1L
    private var sentAt = -1L
    private var fedAt = -1L

    fun onInput(nowMs: Long) {
        if (fedAt < 0) fedAt = nowMs
    }

    fun prime(count: Int, drained: Boolean, nowMs: Long, waitingForSource: Boolean = false): Boolean {
        if (primedAt < 0) {
            when {
                count >= PREROLL || drained -> primedAt = nowMs
                waitingForSource -> fedAt = -1L
                else -> check(fedAt < 0 || nowMs - fedAt < 8_000) { "4K preroll stalled" }
            }
        }
        return primedAt >= 0
    }

    fun canSend(ptsUs: Long, positionUs: Long): Boolean =
        !ready || ptsUs <= positionUs + 400_000

    fun onQueued(ptsUs: Long, nowMs: Long) {
        queued++
        sent = ptsUs
        if (sentAt < 0) sentAt = nowMs
    }

    fun onDisplayed(nowMs: Long) { lastDisplay = nowMs }

    fun checkProgress(positionUs: Long, nowMs: Long, playing: Boolean) {
        if (primedAt < 0) return
        // Media3 waits for the first submissions even while buffering. A wedged
        // hardware input queue must not keep it there indefinitely after a seek.
        check(ready || nowMs - primedAt < 3_500) { "4K decoder input stalled" }
        if (!playing) {
            lagSince = -1L
            if (sentAt >= 0) sentAt = nowMs
            if (fedAt >= 0) fedAt = nowMs
            lastDisplay = -1L
            return
        }
        val behind = sent != Long.MIN_VALUE && positionUs - sent > 300_000
        if (!behind) lagSince = -1L
        else if (lagSince < 0) lagSince = nowMs
        else check(nowMs - lagSince < 250) { "4K frames behind audio" }
        val reference = maxOf(lastDisplay, sentAt, fedAt)
        check(reference < 0 || nowMs - reference < 3_500) { "4K display stalled" }
    }
}

/** Validate timestamps as well as metadata. HLS streams often omit FRAME-RATE. */
internal class SrCadence {
    var verified = false
        private set
    private var base = 0L
    private var last = Long.MIN_VALUE
    private var intervals = 0

    fun accept(timeUs: Long): Boolean {
        if (last != Long.MIN_VALUE && timeUs <= last) return false
        if (last == Long.MIN_VALUE || timeUs - last > 100_000) {
            verified = false
            base = timeUs
            intervals = 0
        } else {
            intervals++
        }
        last = timeUs
        if (intervals < 7) return true
        val average = (timeUs - base) / intervals
        intervals = 0
        base = timeUs
        verified = average in 41_350L..42_000L
        return verified
    }
}

/**
 * Resilient cadence tracker for Google TV Streamer's hardware MediaCodec -> GL path.
 * Supports 12–60fps and VFR anime (e.g. 24fps + 30fps OP/ED CGI) without dropping out of 4K.
 */
internal class StreamerCadence(initialPeriodNs: Long = 41_708_333L) {
    var verified = false
        private set
    @Volatile var periodNs = initialPeriodNs.coerceIn(16_000_000L, 84_000_000L)
        private set
    private var last = Long.MIN_VALUE
    private var base = 0L
    private var intervals = 0

    fun accept(timeUs: Long) {
        if (last == Long.MIN_VALUE || timeUs <= last || timeUs - last > 120_000L) {
            base = timeUs
            intervals = 0
            last = timeUs
            return
        }
        intervals++
        last = timeUs
        if (intervals >= 5) {
            val avgUs = (timeUs - base) / intervals
            if (avgUs in 15_000L..85_000L) {
                verified = true
                periodNs = (avgUs * 1_000L).coerceIn(16_000_000L, 84_000_000L)
            }
            base = timeUs
            intervals = 0
        }
    }
}
