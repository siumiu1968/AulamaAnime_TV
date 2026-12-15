package com.jing.sakura.player

import com.jing.sakura.home.PreviewTimer

/** Counts time actually playing, rather than buffering or waiting for focus dwell. */
internal class PreviewContinuationClock(private var thresholdMs: Long = PreviewTimer.AutoEnter.defaultMs) {
    private var accumulatedMs = 0L
    private var playingSinceMs: Long? = null
    private var continued = false

    fun update(nowMs: Long, playing: Boolean): Boolean {
        val previous = playingSinceMs
        if (previous != null) accumulatedMs += (nowMs - previous).coerceAtLeast(0L)
        playingSinceMs = nowMs.takeIf { playing && !continued }
        if (continued || !playing || accumulatedMs < thresholdMs) return false
        continued = true
        playingSinceMs = null
        return true
    }

    fun reset(thresholdMs: Long = this.thresholdMs) {
        this.thresholdMs = thresholdMs
        accumulatedMs = 0L
        playingSinceMs = null
        continued = false
    }
}
