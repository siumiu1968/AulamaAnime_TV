package com.jing.sakura.player.sr

import com.jing.sakura.player.Tv4kMode
import java.util.ArrayDeque

/** The three measured AniLuma4K filters. A manual change starts a fresh budget. */
internal val Tv4kMode.streamerFilter: Int
    get() = when (this) {
        Tv4kMode.QUALITY -> 29
        Tv4kMode.BALANCED -> 12
        Tv4kMode.FAST -> 11
        else -> 0
    }

internal class StreamerBudget(private val initial: Tv4kMode) {
    var mode = initial
        private set
    private var pressure = 0
    private var grace = 12 // Allow the decoder surface switch and initial shader submissions to settle.
    private var hot = false
    private var stableSinceMs = -1L
    private var lastSampleMs = -1L
    private var retryAfterMs = 20_000L
    private var lastDipMs = -1L

    init { require(initial.streamerFilter != 0) }

    fun resume() {
        pressure = 0
        grace = 12
        lastDipMs = -1L
        stableSinceMs = -1L // Seeking restarts the clean run, not the retry schedule.
    }

    /** Called on the GL thread. Only a load-induced step from Quality to Balanced is reversible. */
    fun sample(leadNs: Long, periodNs: Long, disrupted: Boolean, thermal: Int, nowMs: Long): Tv4kMode {
        if (mode == Tv4kMode.OFF || thermal >= 3) return lower(Tv4kMode.OFF)
        val warming = thermal >= 2 && !hot
        hot = thermal >= 2
        if (warming && mode != Tv4kMode.FAST) return lower(Tv4kMode.FAST)
        // The decoder has a fixed release horizon even when anime timestamps are sparse.
        // A 12 fps scene does not double the shader work per frame relative to 24 fps.
        val budgetNs = minOf(periodNs, 41_708_333L)
        if (initial == Tv4kMode.QUALITY && mode == Tv4kMode.BALANCED) {
            // A pause or buffering gap cannot earn a retry. Require spare capacity before
            // returning to the heavier shader, and keep protection active from its first frame.
            val dip = leadNs < budgetNs + budgetNs / 8
            val repeated = dip && lastDipMs >= 0 && nowMs - lastDipMs < 1_000L
            if (dip) lastDipMs = nowMs
            if (thermal != 0 || disrupted || pressure > 1 || leadNs < budgetNs * 3 / 4 || repeated) {
                stableSinceMs = -1L
            } else if (stableSinceMs < 0 || nowMs - lastSampleMs > 125L) {
                stableSinceMs = if (dip) -1L else nowMs
            } else if (!dip && pressure == 0 && nowMs - stableSinceMs >= retryAfterMs) {
                mode = Tv4kMode.QUALITY
                retryAfterMs = minOf(retryAfterMs * 2, 300_000L)
                return mode
            }
            lastSampleMs = nowMs
        }
        if (grace > 0) { grace--; return mode }
        // A small loss of scheduling headroom is not a missed frame.
        pressure = when {
            disrupted -> pressure + 5
            leadNs < budgetNs / 4 -> pressure + if (mode == Tv4kMode.FAST) 2 else 5
            mode != Tv4kMode.FAST && leadNs < budgetNs * 3 / 4 -> pressure + 2
            mode != Tv4kMode.FAST && leadNs < budgetNs -> pressure + 1
            else -> maxOf(0, pressure - 1)
        }
        if (pressure < 8 && leadNs >= -2 * periodNs) return mode
        return lower(if (mode == Tv4kMode.FAST) Tv4kMode.OFF else mode.fallback())
    }

    private fun lower(next: Tv4kMode): Tv4kMode {
        mode = next
        lastDipMs = -1L
        stableSinceMs = -1L
        grace = 36 // let submissions using the previous program drain
        pressure = 0
        return mode
    }
}

/**
 * A SurfaceTexture can coalesce callbacks and discard an older image. Match its actual
 * timestamp to the corresponding Media3 deadline. Never advance audio or synthesise a PTS.
 */
internal class StreamerFrames {
    data class Frame(val stampNs: Long, val dueNs: Long, val generation: Long)

    private val queued = ArrayDeque<Frame>()
    private var lastStamp = Long.MIN_VALUE
    private var disrupted = false
    @Volatile var generation = 0L
        private set

    @Synchronized fun submit(nowNs: Long, dueNs: Long): Long {
        // A unique monotonic timestamp releases the decoder image immediately to the
        // texture. Only the final window buffer gets the future presentation time.
        val stamp = maxOf(nowNs, lastStamp + 1)
        lastStamp = stamp
        if (queued.size == 8) { queued.removeFirst(); disrupted = true }
        queued.addLast(Frame(stamp, dueNs, generation))
        return stamp
    }

    @Synchronized fun take(stampNs: Long): Frame? {
        while (queued.isNotEmpty()) {
            val first = queued.first
            if (first.stampNs > stampNs) return null
            queued.removeFirst()
            if (first.stampNs == stampNs) return first
            disrupted = true
        }
        return null
    }

    @Synchronized fun markDrop() { disrupted = true }

    @Synchronized fun consumeDrop(): Boolean = disrupted.also { disrupted = false }

    @Synchronized fun reset() {
        generation++
        queued.clear()
        disrupted = false
    }
}

/** A blocked swap can also stop the decoder submitting new frames. Check from
 * Media3's render loop, even when no new frame callback arrives. */
internal class StreamerProgress {
    private var submitted = Long.MIN_VALUE
    @Volatile private var presented = Long.MIN_VALUE
    private var observed = Long.MIN_VALUE
    private var waitingSince = -1L

    fun submit(stamp: Long) { submitted = stamp }
    fun present(stamp: Long) { presented = stamp }
    fun pause() { waitingSince = -1L }
    fun reset() { pause(); submitted = Long.MIN_VALUE }

    fun stalled(nowMs: Long, playing: Boolean): Boolean {
        val last = presented
        if (!playing || submitted <= last) {
            pause()
            return false
        }
        if (waitingSince < 0L || observed != last) {
            observed = last
            waitingSince = nowMs
        }
        return nowMs - waitingSince >= 2_500L
    }
}
