package com.jing.sakura.player

/** Leanback owns the seek. Only change its step for a continuous stream of direction keys. */
internal class PlaybackHeldSeekController {
    private var direction = 0
    private var device = 0
    private var startedAt = 0L
    private var lastDown = 0L
    private var lastAccepted = 0L
    private var nativeDownTime = 0L
    private var nativeRepeat = false
    private var pulses = 0

    fun onKeyDown(
        direction: Int, downTimeMs: Long, eventTimeMs: Long, repeatCount: Int,
        durationMs: Long, deviceId: Int = 0
    ): Long? {
        val sameKey = direction == this.direction && deviceId == device && eventTimeMs >= lastDown
        val repeat = sameKey && repeatCount > 0 && downTimeMs == nativeDownTime
        // Some HDMI-CEC bridges emit a burst of independent DOWN/UP pairs with repeatCount=0.
        val pulse = sameKey && !nativeRepeat && eventTimeMs - lastDown <= PULSE_GAP_MS
        lastDown = eventTimeMs
        if (!repeat && !pulse) {
            this.direction = direction
            device = deviceId
            startedAt = eventTimeMs
            lastAccepted = eventTimeMs
            nativeDownTime = downTimeMs
            nativeRepeat = false
            pulses = 1
            return PlaybackSeekPolicy.incrementMs(durationMs)
        }

        nativeRepeat = repeat
        nativeDownTime = downTimeMs
        pulses++
        // Preserve individual taps until there is a sustained burst. Never seek on a timer.
        if (!repeat && pulses < 4) {
            lastAccepted = eventTimeMs
            return PlaybackSeekPolicy.incrementMs(durationMs)
        }
        if (eventTimeMs - lastAccepted < REPEAT_INTERVAL_MS) return null
        lastAccepted = eventTimeMs
        return PlaybackSeekPolicy.heldIncrementMs(durationMs, eventTimeMs - startedAt)
    }

    fun onKeyUp(direction: Int, deviceId: Int, eventTimeMs: Long) {
        if (this.direction == direction && device == deviceId &&
            (nativeRepeat || eventTimeMs - lastDown > PULSE_GAP_MS)) reset()
    }

    fun reset() { direction = 0 }

    private companion object {
        const val PULSE_GAP_MS = 400L
        const val REPEAT_INTERVAL_MS = 180L
    }
}
