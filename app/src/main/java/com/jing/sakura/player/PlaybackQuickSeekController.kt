package com.jing.sakura.player

import kotlin.math.abs

/**
 * Pure state machine for silent ±5s quick-seeking when the TV player controls overlay is hidden.
 *
 * - Local playback commits tap 1 immediately. Mac playback coalesces the first tap too,
 *   because each seek replaces the network and decoder session.
 * - Rapid repeated taps within [BURST_WINDOW_MS] accumulate from the virtual target position
 *   (immune to stale ExoPlayer `currentPosition` while buffering) and coalesce decoder seeks via
 *   [COALESCE_COMMIT_MS] locally or [MAC_COALESCE_MS] when reopening the network decoder.
 * - Reversing direction mid-burst steps cleanly from the current virtual target rather than
 *   discarding pending steps.
 * - Held key repeats (`repeatCount > 0`) throttle to [HOLD_REPEAT_INTERVAL_MS] and flush
 *   immediately on key release.
 */
internal class PlaybackQuickSeekController {
    data class StepResult(
        val direction: Int,
        val targetPositionMs: Long,
        val displayedDeltaSec: Int,
        val commitImmediately: Boolean,
        val debounceCommitDelayMs: Long?,
        val pulseCount: Int
    )

    private var activeDirection = 0
    private var lastStepAtMs = Long.MIN_VALUE
    private var virtualTargetMs = 0L
    private var displayedDeltaSec = 0
    private var pulseCount = 0
    private var pendingCommitTargetMs: Long? = null
    private var heldRepeatActive = false

    val hasPendingCommit: Boolean get() = pendingCommitTargetMs != null

    fun onKeyDown(
        direction: Int,
        repeatCount: Int,
        currentPositionMs: Long,
        durationMs: Long,
        nowMs: Long,
        coalesceFirst: Boolean = false
    ): StepResult? {
        if ((direction != -1 && direction != 1) || durationMs <= 0L) return null

        val inBurst = activeDirection != 0 &&
            lastStepAtMs != Long.MIN_VALUE &&
            nowMs >= lastStepAtMs &&
            nowMs - lastStepAtMs <= BURST_WINDOW_MS

        if (repeatCount > 0) {
            if (inBurst && direction == activeDirection && nowMs - lastStepAtMs < HOLD_REPEAT_INTERVAL_MS) {
                return null
            }
            heldRepeatActive = true
        } else {
            heldRepeatActive = false
        }

        val sameDirectionBurst = inBurst && direction == activeDirection
        val basePos = when {
            inBurst -> virtualTargetMs
            pendingCommitTargetMs != null -> pendingCommitTargetMs!!
            else -> currentPositionMs
        }.coerceIn(0L, durationMs)

        val nextTarget = (basePos + direction * STEP_MS).coerceIn(0L, durationMs)
        val moved = nextTarget != basePos

        if (sameDirectionBurst) {
            if (moved) {
                displayedDeltaSec += direction * STEP_SEC
            }
            pulseCount += 1
        } else {
            activeDirection = direction
            displayedDeltaSec = direction * STEP_SEC
            pulseCount = 1
        }

        virtualTargetMs = nextTarget
        lastStepAtMs = nowMs

        if (!moved && sameDirectionBurst && pendingCommitTargetMs == null) {
            // Already clamped at 0 or duration: keep visual pulse without issuing redundant seeks.
            return StepResult(
                direction = direction,
                targetPositionMs = nextTarget,
                displayedDeltaSec = displayedDeltaSec,
                commitImmediately = false,
                debounceCommitDelayMs = null,
                pulseCount = pulseCount
            )
        }

        val immediate = !coalesceFirst && repeatCount == 0 && !sameDirectionBurst
        return if (immediate) {
            pendingCommitTargetMs = null
            StepResult(
                direction = direction,
                targetPositionMs = nextTarget,
                displayedDeltaSec = displayedDeltaSec,
                commitImmediately = true,
                debounceCommitDelayMs = null,
                pulseCount = pulseCount
            )
        } else {
            pendingCommitTargetMs = nextTarget
            StepResult(
                direction = direction,
                targetPositionMs = nextTarget,
                displayedDeltaSec = displayedDeltaSec,
                commitImmediately = false,
                debounceCommitDelayMs = when {
                    coalesceFirst -> MAC_COALESCE_MS
                    heldRepeatActive -> HOLD_COMMIT_WATCHDOG_MS
                    else -> COALESCE_COMMIT_MS
                },
                pulseCount = pulseCount
            )
        }
    }

    /** Flushes immediately when releasing a held repeat; rapid discrete taps finish via debounce. */
    fun onKeyUp(direction: Int): Long? {
        if (direction != activeDirection || !heldRepeatActive) return null
        heldRepeatActive = false
        return consumePendingCommit()
    }

    fun consumePendingCommit(): Long? {
        val target = pendingCommitTargetMs ?: return null
        pendingCommitTargetMs = null
        return target
    }

    fun reset() {
        activeDirection = 0
        lastStepAtMs = Long.MIN_VALUE
        virtualTargetMs = 0L
        displayedDeltaSec = 0
        pulseCount = 0
        pendingCommitTargetMs = null
        heldRepeatActive = false
    }

    companion object {
        const val STEP_SEC = 5
        const val STEP_MS = STEP_SEC * 1_000L
        const val BURST_WINDOW_MS = 900L
        const val COALESCE_COMMIT_MS = 200L
        const val MAC_COALESCE_MS = 550L
        const val HOLD_REPEAT_INTERVAL_MS = 160L
        const val HOLD_COMMIT_WATCHDOG_MS = 240L
        const val OVERLAY_HIDE_DELAY_MS = 750L

        fun formatDelta(displayedDeltaSec: Int): String {
            val sec = abs(displayedDeltaSec)
            return if (displayedDeltaSec < 0) "-${sec}s" else "+${sec}s"
        }
    }
}
