package com.jing.sakura.player

import androidx.annotation.StringRes
import com.jing.sakura.R

internal enum class Tv4kEffectStrategy {
    NONE,
    MATRIX,
    LINES,
    LANCZOS,
    ANILUMA
}

internal data class Tv4kEffectPlan(
    val strategy: Tv4kEffectStrategy,
    val targetWidth: Int,
    val targetHeight: Int,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val units: Int = 0
) {
    val bypass: Boolean
        get() = strategy == Tv4kEffectStrategy.NONE

    val fused: Boolean
        get() = units > 0 && targetWidth == sourceWidth && targetHeight == sourceHeight
    val triple: Boolean
        get() = units > 0 && targetWidth >= sourceWidth * 3 && targetHeight >= sourceHeight * 3

    fun canSwapKernel(next: Tv4kEffectPlan): Boolean =
        units > 0 && next.units > 0 && copy(units = next.units) == next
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

    fun tvPlan(width: Int, height: Int, hdr: Boolean, frameRate: Float): Tv4kEffectPlan {
        if (!isEnabled || hdr || width !in 320..1920 || height !in 180..1080) return OFF.effectPlan
        val saver = this == RESOURCE_SAVER || frameRate > 36f
        val channels = when {
            frameRate > 36f -> 0
            this == QUALITY -> 32
            this == BALANCED -> 16
            else -> 8
        }
        // In saver mode integrate the predicted subpixels at source size and skip
        // the UHD buffers. For high frame rates use only the bounded five-tap pass.
        val scale = if (saver) 1f else minOf(3840f / width, 2160f / height)
        return Tv4kEffectPlan(
            Tv4kEffectStrategy.ANILUMA,
            (width * scale + 0.5f).toInt(), (height * scale + 0.5f).toInt(),
            width, height, channels
        )
    }

    // Retain the requested mode across episodes, but report what this clip actually uses.
    fun displayedFor(plan: Tv4kEffectPlan): Tv4kMode = when {
        plan.bypass -> OFF
        plan.strategy == Tv4kEffectStrategy.ANILUMA && plan.units == 0 -> RESOURCE_SAVER
        else -> this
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

/** Ignore warm-up, stalls and seeks. Two consecutive busy windows are required. */
internal class TvGpuBudget {
    private var start = 0L
    private var last = 0L
    private var expected = 0f
    private var frames = 0
    private var late = 0
    private var consecutive = 0

    fun reset() {
        last = 0L
        frames = 0
        late = 0
        consecutive = 0
    }

    fun record(now: Long, renderingNs: Long, fps: Float): Boolean {
        if (fps <= 0 || fps > 120 || !fps.isFinite()) {
            reset()
            return false
        }
        if (last == 0L || now - last > 500_000_000L || fps != expected) {
            reset()
            start = now
            last = now
            expected = fps
            return false
        }
        last = now
        frames++
        if (renderingNs * fps > 1_000_000_000f) late++
        val elapsed = now - start
        if (elapsed < 2_000_000_000L) return false
        val load = frames * 1.0e9 / elapsed / fps
        // Do not treat a static or variable-frame-rate scene as an overloaded GPU.
        val busy = late * 4 >= frames || (load < 0.90 && load > 0.25 && late * 12 >= frames)
        consecutive = if (busy) consecutive + 1 else 0
        frames = 0
        late = 0
        start = now
        return consecutive >= 2
    }
}

/** Undo Android's one-texel YUV filtering inset only for aligned, padded buffers.
 * The 1:1 decode pass reads texel centres. Letterbox/rotation crops must survive. */
internal object TvTextureCrop {
    fun align(matrix: FloatArray, width: Int, height: Int) {
        if (matrix[1] != 0f || matrix[4] != 0f) return
        alignAxis(matrix, 0, 12, width, false)
        alignAxis(matrix, 5, 13, height, true)
    }

    private fun alignAxis(m: FloatArray, scale: Int, shift: Int, size: Int, flip: Boolean) {
        val factor = if (flip) -m[scale] else m[scale]
        if (factor <= 0f || factor >= 1f || size <= 2) return
        val padded = ((size - 2) / factor + 0.5f).toInt()
        if (padded <= size || padded > size + 128 || padded % 8 != 0) return
        val edge = if (flip) size - 1f else 1f
        if (kotlin.math.abs(factor * padded - (size - 2)) > 0.001f ||
            kotlin.math.abs(m[shift] * padded - edge) > 0.001f) return
        val length = size.toFloat() / padded
        m[scale] = if (flip) -length else length
        m[shift] = if (flip) length else 0f
    }
}
