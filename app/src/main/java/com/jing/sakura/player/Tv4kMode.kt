package com.jing.sakura.player

import androidx.annotation.StringRes
import com.jing.sakura.R

internal enum class Tv4kEffectStrategy {
    NONE,
    MATRIX,
    LINES,
    LANCZOS
}

internal data class Tv4kEffectPlan(
    val strategy: Tv4kEffectStrategy,
    val targetWidth: Int,
    val targetHeight: Int
) {
    val bypass: Boolean
        get() = strategy == Tv4kEffectStrategy.NONE
}

internal data class Tv4kTrackConstraint(
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBitrate: Int
)

internal enum class Tv4kMode(
    @StringRes val labelRes: Int,
    val targetWidth: Int,
    val targetHeight: Int,
    val strategy: Tv4kEffectStrategy,
    val droppedFrameLimit: Int,
    val trackConstraint: Tv4kTrackConstraint
) {
    OFF(
        labelRes = R.string.player_4k_mode_off,
        targetWidth = 0,
        targetHeight = 0,
        strategy = Tv4kEffectStrategy.NONE,
        droppedFrameLimit = Int.MAX_VALUE,
        trackConstraint = HD_TRACK_CONSTRAINT
    ),
    RESOURCE_SAVER(
        labelRes = R.string.player_4k_mode_resource_saver,
        targetWidth = 2560,
        targetHeight = 1440,
        strategy = Tv4kEffectStrategy.MATRIX,
        droppedFrameLimit = 36,
        trackConstraint = HD_TRACK_CONSTRAINT
    ),
    FAST(
        labelRes = R.string.player_4k_mode_fast,
        targetWidth = 3840,
        targetHeight = 2160,
        strategy = Tv4kEffectStrategy.MATRIX,
        droppedFrameLimit = 24,
        trackConstraint = FAST_4K_TRACK_CONSTRAINT
    ),
    BALANCED(
        labelRes = R.string.player_4k_mode_balanced,
        targetWidth = 3840,
        targetHeight = 2160,
        strategy = Tv4kEffectStrategy.LINES,
        droppedFrameLimit = 12,
        trackConstraint = BALANCED_4K_TRACK_CONSTRAINT
    ),
    QUALITY(
        labelRes = R.string.player_4k_mode_quality,
        targetWidth = 3840,
        targetHeight = 2160,
        strategy = Tv4kEffectStrategy.LANCZOS,
        droppedFrameLimit = 8,
        trackConstraint = QUALITY_4K_TRACK_CONSTRAINT
    );

    val isEnabled: Boolean
        get() = this != OFF

    val effectPlan: Tv4kEffectPlan
        get() = Tv4kEffectPlan(strategy, targetWidth, targetHeight)

    fun planFor(width: Int, height: Int, constrained: Boolean, hdr: Boolean): Tv4kEffectPlan {
        // Native UHD and HDR stay on the decoder/display path. On a small box the
        // saver mode also avoids an intermediate 1440p texture and lets the TV scale.
        if (hdr || width >= 3840 || height >= 2160 ||
            this == RESOURCE_SAVER && (constrained || width >= targetWidth || height >= targetHeight))
            return OFF.effectPlan
        if (this == BALANCED && (width > 1920 || height > 1080)) return FAST.effectPlan
        return effectPlan
    }

    fun fallback(): Tv4kMode = when (this) {
        QUALITY -> BALANCED
        BALANCED -> FAST
        FAST -> RESOURCE_SAVER
        RESOURCE_SAVER, OFF -> OFF
    }
}

private val HD_TRACK_CONSTRAINT = Tv4kTrackConstraint(
    maxWidth = 1920,
    maxHeight = 1080,
    maxBitrate = 8_500_000
)
private val FAST_4K_TRACK_CONSTRAINT = Tv4kTrackConstraint(
    maxWidth = 3840,
    maxHeight = 2160,
    maxBitrate = 22_000_000
)
private val BALANCED_4K_TRACK_CONSTRAINT = Tv4kTrackConstraint(
    maxWidth = 3840,
    maxHeight = 2160,
    maxBitrate = 30_000_000
)
private val QUALITY_4K_TRACK_CONSTRAINT = Tv4kTrackConstraint(
    maxWidth = 3840,
    maxHeight = 2160,
    maxBitrate = 42_000_000
)

internal object Tv4kRuntimePolicy {
    fun effectiveMode(
        requested: Tv4kMode,
        supports4kOutput: Boolean,
        isLowRamDevice: Boolean
    ): Tv4kMode = when {
        requested == Tv4kMode.OFF -> Tv4kMode.OFF
        !supports4kOutput -> Tv4kMode.OFF
        isLowRamDevice && requested == Tv4kMode.QUALITY -> Tv4kMode.BALANCED
        isLowRamDevice && requested == Tv4kMode.BALANCED -> Tv4kMode.FAST
        else -> requested
    }
}

/** Media3 reports dropped frames in batches, including small batches on decoder flush. */
internal class DropWindow {
    private var start = -1L
    private var count = 0

    fun reset() { start = -1L; count = 0 }

    fun overloaded(now: Long, dropped: Int, elapsedMs: Long, mode: Tv4kMode): Boolean {
        if (!mode.isEnabled || dropped <= 0) return false
        if (start < 0L || now - start > 5000L) { count = 0; start = now }
        if (elapsedMs > 5000L && dropped * 1000L < elapsedMs * 2L) return false
        count += dropped
        return count >= mode.droppedFrameLimit
    }
}
