package com.jing.sakura.player

/** Aligns playback timestamps across lines whose video streams carry different leading offsets. */
internal object PlaybackLineOffsetPolicy {
    private const val END_CLAMP_MARGIN_MS = 1_500L

    fun shiftPositionMs(
        positionMs: Long,
        fromOffsetMs: Long,
        toOffsetMs: Long,
        targetDurationMs: Long = 0L
    ): Long {
        val shifted = (positionMs.coerceAtLeast(0L) - fromOffsetMs + toOffsetMs).coerceAtLeast(0L)
        return if (targetDurationMs > 0L) {
            shifted.coerceAtMost((targetDurationMs - END_CLAMP_MARGIN_MS).coerceAtLeast(0L))
        } else {
            shifted
        }
    }
}
