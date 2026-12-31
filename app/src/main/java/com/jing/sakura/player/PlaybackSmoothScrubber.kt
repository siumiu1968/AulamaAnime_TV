package com.jing.sakura.player

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Pure 60fps continuous scrubbing state machine for TV D-pad left/right on the progress bar.
 *
 * - Single short taps glide smoothly over [TAP_GLIDE_MS] with cubic ease-out while committing the
 *   target seek immediately.
 * - Continuous holds (native `repeatCount > 0`, physical hold past [HOLD_ENGAGE_MS], and HDMI-CEC
 *   DOWN/UP pulse streams) animate at display cadence. Request occasional full-frame previews,
 *   then seek precisely on release. Preview samples never replace the confirmed target.
 */
internal class PlaybackSmoothScrubber {
    data class FrameOutput(
        val visualPositionMs: Long,
        val commitSeekMs: Long?,
        val keepAnimating: Boolean,
        val previewMs: Long? = null
    )

    private var active = false
    private var confirmedMs: Long? = null
    private var direction = 0
    private var device = 0
    private var nativeDownTime = 0L
    private var nativeRepeat = false
    private var keyPhysicallyDown = false
    private var physicalHold = false
    private var downReceivedAtMs = 0L
    private var pulses = 0
    private var pulseIntervalMs = 0L
    private var holding = false
    private var holdStartedAtMs = 0L
    private var lastKeyEventAtMs = 0L
    private var lastKeyReceivedAtMs = 0L
    private var lastFrameAtMs = 0L

    private var durationMs = 0L
    private var visualPosMs = 0.0

    private var tapAnimating = false
    private var tapStartMs = 0.0
    private var tapTargetMs = 0.0
    private var tapStartedAtMs = 0L
    private var tapDurationMs = TAP_GLIDE_MS

    private var lastCommittedSeekMs = -1L
    private var lastCommitAtMs = 0L
    private var pendingFinalCommit = false

    val isActive: Boolean get() = active
    val isHolding: Boolean get() = holding
    val currentVisualPositionMs: Long get() = visualPosMs.roundToLong()

    fun onKeyDown(
        direction: Int,
        downTimeMs: Long,
        eventTimeMs: Long,
        repeatCount: Int,
        currentPositionMs: Long,
        durationMs: Long,
        nowMs: Long,
        deviceId: Int = 0,
        simpleMotion: Boolean = false
    ): FrameOutput {
        confirmedMs?.let { return FrameOutput(it, null, false) }
        this.durationMs = durationMs.coerceAtLeast(0L)
        if (!active) {
            visualPosMs = currentPositionMs.coerceIn(0L, this.durationMs).toDouble()
            lastCommittedSeekMs = currentPositionMs
            lastCommitAtMs = nowMs
            active = true
        }

        val sameKey = direction == this.direction && deviceId == device && eventTimeMs >= lastKeyEventAtMs
        // HDMI-CEC may refresh downTime on each repeat. While no UP intervened,
        // this is one continuous hold, not a new tap on top of the moving thumb.
        val isNativeRepeat = sameKey && repeatCount > 0 && (keyPhysicallyDown || downTimeMs == nativeDownTime)
        val isCecPulse = sameKey && !nativeRepeat && eventTimeMs - lastKeyEventAtMs <= CEC_PULSE_GAP_MS
        if (isCecPulse) pulseIntervalMs = eventTimeMs - lastKeyEventAtMs
        lastKeyEventAtMs = eventTimeMs
        lastKeyReceivedAtMs = nowMs

        if (!isNativeRepeat && !isCecPulse) {
            this.direction = direction
            device = deviceId
            nativeDownTime = downTimeMs
            nativeRepeat = false
            keyPhysicallyDown = true
            physicalHold = false
            downReceivedAtMs = nowMs
            pulses = 1
            holding = false
            holdStartedAtMs = nowMs
            lastFrameAtMs = nowMs
            return startTapGlide(direction, nowMs, simpleMotion)
        }

        nativeRepeat = isNativeRepeat
        if (isNativeRepeat) {
            keyPhysicallyDown = true
            physicalHold = false
        }
        nativeDownTime = downTimeMs
        pulses++

        if (!holding && !isNativeRepeat && pulses < CEC_HOLD_PULSES) {
            keyPhysicallyDown = true
            downReceivedAtMs = nowMs
            return startTapGlide(direction, nowMs, simpleMotion)
        }

        tapAnimating = false
        if (!holding) {
            holding = true
            holdStartedAtMs = nowMs
            lastFrameAtMs = nowMs
            pendingFinalCommit = true
        }
        return FrameOutput(
            visualPositionMs = visualPosMs.roundToLong(),
            commitSeekMs = null,
            keepAnimating = true
        )
    }

    fun onKeyUp(direction: Int, deviceId: Int, eventTimeMs: Long, nowMs: Long): FrameOutput? {
        if (!active || confirmedMs != null || this.direction != direction || device != deviceId) return null
        keyPhysicallyDown = false
        if (nativeRepeat || physicalHold) {
            val wasHolding = holding
            holding = false
            nativeRepeat = false
            physicalHold = false
            this.direction = 0
            if (wasHolding) {
                val target = visualPosMs.roundToLong().coerceIn(0L, durationMs)
                val commit = flushCommitIfNeeded(target, nowMs)
                return FrameOutput(target, commit, keepAnimating = false)
            }
            return null
        }
        // HDMI-CEC bridges send UP right after each DOWN during a hold; let onFrame() end the hold
        // cleanly once pulses stop for CEC_RELEASE_GRACE_MS.
        if (eventTimeMs - lastKeyEventAtMs > CEC_PULSE_GAP_MS) {
            val wasHolding = holding
            holding = false
            this.direction = 0
            if (wasHolding) {
                val target = visualPosMs.roundToLong().coerceIn(0L, durationMs)
                val commit = flushCommitIfNeeded(target, nowMs)
                return FrameOutput(target, commit, keepAnimating = false)
            }
        }
        return null
    }

    fun onFrame(nowMs: Long): FrameOutput? {
        if (!active || confirmedMs != null) return null
        val dtMs = (nowMs - lastFrameAtMs).coerceIn(0L, MAX_FRAME_DT_MS)
        lastFrameAtMs = nowMs

        // If the remote key is still physically held past HOLD_ENGAGE_MS (before Android's 400-500ms
        // OS repeat delay even fires), transition seamlessly into continuous 60fps velocity glide.
        if (!holding && keyPhysicallyDown && direction != 0 && nowMs - downReceivedAtMs >= HOLD_ENGAGE_MS) {
            holding = true
            physicalHold = true
            tapAnimating = false
            holdStartedAtMs = nowMs
            pendingFinalCommit = true
        }

        if (holding) {
            val watchdog = when {
                nativeRepeat -> NATIVE_HOLD_WATCHDOG_MS
                physicalHold -> PHYSICAL_HOLD_WATCHDOG_MS
                else -> CEC_RELEASE_GRACE_MS
            }
            if (nowMs - lastKeyReceivedAtMs > watchdog) {
                holding = false
                nativeRepeat = false
                physicalHold = false
                keyPhysicallyDown = false
                this.direction = 0
                val target = visualPosMs.roundToLong().coerceIn(0L, durationMs)
                val commit = flushCommitIfNeeded(target, nowMs)
                return FrameOutput(target, commit, keepAnimating = false)
            }
            val heldMs = (nowMs - holdStartedAtMs).coerceAtLeast(0L)
            val velocity = PlaybackSeekPolicy.heldVelocityMsPerSec(durationMs, heldMs)
            // A CEC bridge emits DOWN/UP pairs. Stop moving after one expected interval
            // even while waiting out the release grace, especially on long movies.
            val movingMs = if (nativeRepeat || physicalHold) dtMs else {
                val age = nowMs - lastKeyReceivedAtMs
                (pulseIntervalMs - age + dtMs).coerceIn(0L, dtMs)
            }
            visualPosMs = (visualPosMs + direction * velocity * (movingMs / 1000.0))
                .coerceIn(0.0, durationMs.toDouble())
            val pos = visualPosMs.roundToLong()
            val hitEdge = (direction > 0 && pos >= durationMs) || (direction < 0 && pos <= 0L)
            pendingFinalCommit = pos != lastCommittedSeekMs
            val finalCommit = if (hitEdge) flushCommitIfNeeded(pos, nowMs) else null
            val preview = if (!hitEdge && movingMs > 0 && nowMs - lastCommitAtMs >= PREVIEW_INTERVAL_MS) {
                lastCommitAtMs = nowMs
                pos
            } else null
            return FrameOutput(pos, finalCommit, keepAnimating = !hitEdge, previewMs = preview)
        }

        if (tapAnimating) {
            val elapsed = (nowMs - tapStartedAtMs).coerceAtLeast(0L)
            val u = if (tapDurationMs <= 0L) 1.0 else (elapsed.toDouble() / tapDurationMs).coerceIn(0.0, 1.0)
            val inv = 1.0 - u
            val eased = 1.0 - inv * inv * inv
            visualPosMs = (tapStartMs + (tapTargetMs - tapStartMs) * eased).coerceIn(0.0, durationMs.toDouble())
            if (u >= 1.0) {
                tapAnimating = false
                visualPosMs = tapTargetMs
            }
            return FrameOutput(
                visualPositionMs = visualPosMs.roundToLong(),
                commitSeekMs = null,
                keepAnimating = tapAnimating || keyPhysicallyDown
            )
        }

        if (keyPhysicallyDown && direction != 0) {
            return FrameOutput(
                visualPositionMs = visualPosMs.roundToLong(),
                commitSeekMs = null,
                keepAnimating = true
            )
        }

        return null
    }

    // Select DOWN and UP can be separated by a final CEC direction pulse or a delayed
    // release. Keep the frame the viewer confirmed, including a tap still gliding into place.
    fun freezeSelection() {
        if (active && confirmedMs == null) {
            confirmedMs = (if (tapAnimating) tapTargetMs else visualPosMs)
                .roundToLong().coerceIn(0L, durationMs)
        }
    }

    fun finishAndConsumeFinalSeek(cancelled: Boolean, deferred: Boolean = false): Long? {
        if (!cancelled) freezeSelection()
        val target = confirmedMs?.takeIf {
            !cancelled && (deferred || pendingFinalCommit || it != lastCommittedSeekMs)
        }
        reset()
        return target
    }

    fun reset() {
        active = false
        confirmedMs = null
        direction = 0
        device = 0
        nativeDownTime = 0L
        nativeRepeat = false
        keyPhysicallyDown = false
        physicalHold = false
        downReceivedAtMs = 0L
        pulses = 0
        pulseIntervalMs = 0L
        holding = false
        holdStartedAtMs = 0L
        lastKeyEventAtMs = 0L
        lastKeyReceivedAtMs = 0L
        lastFrameAtMs = 0L
        durationMs = 0L
        visualPosMs = 0.0
        tapAnimating = false
        tapStartMs = 0.0
        tapTargetMs = 0.0
        tapStartedAtMs = 0L
        lastCommittedSeekMs = -1L
        lastCommitAtMs = 0L
        pendingFinalCommit = false
    }

    private fun startTapGlide(direction: Int, nowMs: Long, simpleMotion: Boolean): FrameOutput {
        val step = PlaybackSeekPolicy.incrementMs(durationMs)
        val base = if (tapAnimating) tapTargetMs else visualPosMs
        val target = (base + direction * step).coerceIn(0.0, durationMs.toDouble())
        val targetLong = target.roundToLong()
        lastCommittedSeekMs = targetLong
        lastCommitAtMs = nowMs
        pendingFinalCommit = false
        if (simpleMotion || abs(target - visualPosMs) < 1.0) {
            tapAnimating = false
            visualPosMs = target
            return FrameOutput(targetLong, commitSeekMs = targetLong, keepAnimating = keyPhysicallyDown && target != base)
        }
        tapStartMs = visualPosMs
        tapTargetMs = target
        tapStartedAtMs = nowMs
        tapDurationMs = TAP_GLIDE_MS
        tapAnimating = true
        return FrameOutput(visualPosMs.roundToLong(), commitSeekMs = targetLong, keepAnimating = true)
    }

    private fun flushCommitIfNeeded(target: Long, nowMs: Long): Long? {
        if (!pendingFinalCommit && target == lastCommittedSeekMs) return null
        lastCommittedSeekMs = target
        lastCommitAtMs = nowMs
        pendingFinalCommit = false
        return target
    }

    companion object {
        const val PREVIEW_INTERVAL_MS = 180L
        const val TAP_GLIDE_MS = 120L
        const val HOLD_ENGAGE_MS = 150L
        const val CEC_PULSE_GAP_MS = 380L
        const val CEC_HOLD_PULSES = 3
        const val CEC_RELEASE_GRACE_MS = 260L
        const val NATIVE_HOLD_WATCHDOG_MS = 450L
        const val PHYSICAL_HOLD_WATCHDOG_MS = 12_000L
        const val MAX_FRAME_DT_MS = 64L
    }
}
