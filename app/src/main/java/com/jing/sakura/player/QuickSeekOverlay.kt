package com.jing.sakura.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Lightweight, ultra-translucent circular ±5s quick-seek overlay for silent D-pad Left/Right
 * seeking while the player UI is hidden. Draws directly on Canvas with vsync-driven motion only
 * while active (zero idle work, zero heavy card border).
 */
class QuickSeekOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private val circleRadius = 48f * density
    private val rippleExpand = 22f * density
    private val slideOffset = 10f * density

    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.WHITE
    }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
        setShadowLayer(4f * density, 0f, 1.4f * density, 0xCC000000.toInt())
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 18.5f * scaledDensity
        color = Color.WHITE
        typeface = ResourcesCompat.getFont(context, R.font.resource_han_rounded_hk_heavy)
        setShadowLayer(4.5f * density, 0f, 1.5f * density, 0xCC000000.toInt())
    }
    private val chevronPath = Path()

    private var direction = 0 // -1 left, +1 right
    private var labelText = ""
    private var labelFit = 1f
    private var active = false
    private var enterStartedAt = 0L
    private var pulseStartedAt = 0L
    private var exitStartedAt = 0L // 0 means not exiting
    private var frameScheduled = false
    private var cachedCenterX = -1f
    private var cachedCenterY = -1f

    private val autoHideRunnable = Runnable {
        if (!active || exitStartedAt != 0L) return@Runnable
        if (TvOptions.simpleMotion) {
            hideNow()
        } else {
            exitStartedAt = SystemClock.uptimeMillis()
            scheduleFrame()
        }
    }

    private val frameTick = Runnable {
        frameScheduled = false
        if (!active) return@Runnable
        val now = SystemClock.uptimeMillis()
        if (exitStartedAt != 0L && now - exitStartedAt >= EXIT_MS) {
            hideNow()
            return@Runnable
        }
        invalidate()
        val animatingEnter = !TvOptions.simpleMotion && now - enterStartedAt < ENTER_MS
        val animatingPulse = !TvOptions.simpleMotion && now - pulseStartedAt < max(RIPPLE_MS, WAVE_MS)
        val animatingExit = exitStartedAt != 0L
        if (animatingEnter || animatingPulse || animatingExit) {
            scheduleFrame()
        }
    }

    init {
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun showStep(dir: Int, displayedDeltaSec: Int) {
        if (dir != -1 && dir != 1) return
        val now = SystemClock.uptimeMillis()
        val switchingOrFresh = !active || direction != dir || exitStartedAt != 0L
        direction = dir
        labelText = PlaybackQuickSeekController.formatDelta(displayedDeltaSec)
        // Leave room for the tap animation, including long accumulated jumps.
        labelFit = (circleRadius * 1.45f / labelPaint.measureText(labelText)).coerceAtMost(1f)
        active = true
        exitStartedAt = 0L
        pulseStartedAt = now
        if (switchingOrFresh) {
            enterStartedAt = now
            cachedCenterX = -1f
        }
        removeCallbacks(autoHideRunnable)
        postDelayed(autoHideRunnable, PlaybackQuickSeekController.OVERLAY_HIDE_DELAY_MS)
        if (visibility != VISIBLE) visibility = VISIBLE
        invalidate()
        if (!TvOptions.simpleMotion) scheduleFrame()
    }

    fun hideNow() {
        removeCallbacks(autoHideRunnable)
        removeCallbacks(frameTick)
        frameScheduled = false
        active = false
        exitStartedAt = 0L
        direction = 0
        if (visibility != GONE) visibility = GONE
    }

    override fun onDetachedFromWindow() {
        hideNow()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (!active || direction == 0 || width <= 0 || height <= 0) return
        val now = SystemClock.uptimeMillis()
        val simple = TvOptions.simpleMotion

        val enterP = if (simple) 1f else easeOutCubic(((now - enterStartedAt).toFloat() / ENTER_MS).coerceIn(0f, 1f))
        val exitP = if (exitStartedAt == 0L || simple) 0f
            else easeInQuad(((now - exitStartedAt).toFloat() / EXIT_MS).coerceIn(0f, 1f))
        val masterAlpha = (enterP * (1f - exitP)).coerceIn(0f, 1f)
        if (masterAlpha <= 0.004f) return

        val inset = width * EDGE_FRACTION
        val baseCx = if (direction < 0) inset else width - inset
        val cy = height * 0.50f
        val slideX = if (simple) 0f else direction * slideOffset * (1f - enterP)
        val cx = baseCx - slideX

        if (cachedCenterX != baseCx || cachedCenterY != cy) {
            cachedCenterX = baseCx
            cachedCenterY = cy
            circlePaint.shader = RadialGradient(
                0f, 0f, circleRadius,
                intArrayOf(0x52080B14, 0x3D080B14, 0x26080B14),
                floatArrayOf(0f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        val scale = if (simple) 1f else (0.80f + 0.20f * enterP) * (1f - 0.08f * exitP)

        val saved = canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(BADGE_SCALE, BADGE_SCALE)

        // Subtle outward ripple on every tap (especially crisp on rapid multi-taps).
        if (!simple && exitStartedAt == 0L) {
            val rp = ((now - pulseStartedAt).toFloat() / RIPPLE_MS).coerceIn(0f, 1f)
            if (rp < 1f) {
                val eased = easeOutCubic(rp)
                val rippleAlpha = ((1f - eased).pow(1.4f) * 0.26f * masterAlpha * 255f).toInt().coerceIn(0, 255)
                if (rippleAlpha > 0) {
                    ripplePaint.alpha = rippleAlpha
                    canvas.drawCircle(0f, 0f, circleRadius * 0.92f + rippleExpand * eased, ripplePaint)
                }
            }
        }

        canvas.scale(scale, scale)

        // Very translucent soft circle (no hard border).
        circlePaint.alpha = (masterAlpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawCircle(0f, 0f, circleRadius, circlePaint)

        // Directional 3-chevron wave above center.
        val waveP = if (simple) 1f else ((now - pulseStartedAt).toFloat() / WAVE_MS).coerceIn(0f, 1f)
        val chevronY = -12f * density
        val chevronHalfH = 6.2f * density
        val chevronTip = 5.4f * density
        val chevronSpacing = 9.5f * density
        val chevronBaseX = -chevronSpacing
        for (i in 0 until 3) {
            val waveOrder = if (direction > 0) i else (2 - i)
            val shimmer = if (simple || waveP >= 1f) {
                0.78f
            } else {
                val local = ((waveP - waveOrder * 0.16f) / 0.56f).coerceIn(0f, 1f)
                0.42f + 0.58f * sin(local * PI).toFloat()
            }
            val x = chevronBaseX + i * chevronSpacing
            chevronPaint.alpha = (masterAlpha * shimmer * 255f).toInt().coerceIn(0, 255)
            chevronPath.rewind()
            if (direction > 0) {
                chevronPath.moveTo(x - chevronTip * 0.45f, chevronY - chevronHalfH)
                chevronPath.lineTo(x + chevronTip * 0.55f, chevronY)
                chevronPath.lineTo(x - chevronTip * 0.45f, chevronY + chevronHalfH)
            } else {
                chevronPath.moveTo(x + chevronTip * 0.45f, chevronY - chevronHalfH)
                chevronPath.lineTo(x - chevronTip * 0.55f, chevronY)
                chevronPath.lineTo(x + chevronTip * 0.45f, chevronY + chevronHalfH)
            }
            canvas.drawPath(chevronPath, chevronPaint)
        }

        // Accumulated delta label (+5s / +10s / -5s) with snappy pop on each tap.
        val textPop = if (simple) 1f else {
            val tp = ((now - pulseStartedAt).toFloat() / POP_MS).coerceIn(0f, 1f)
            1f + 0.13f * sin(tp * PI).toFloat()
        }
        val textY = 17f * density - (labelPaint.ascent() + labelPaint.descent()) / 2f
        val textSaved = canvas.save()
        canvas.scale(textPop * labelFit, textPop * labelFit, 0f, 17f * density)
        labelPaint.alpha = (masterAlpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawText(labelText, 0f, textY, labelPaint)
        canvas.restoreToCount(textSaved)

        canvas.restoreToCount(saved)
    }

    private fun scheduleFrame() {
        if (frameScheduled) return
        frameScheduled = true
        postOnAnimation(frameTick)
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t
        return 1f - inv * inv * inv
    }

    private fun easeInQuad(t: Float): Float = t * t

    private companion object {
        const val EDGE_FRACTION = 0.15f
        const val BADGE_SCALE = 0.80f
        const val ENTER_MS = 150L
        const val EXIT_MS = 220L
        const val RIPPLE_MS = 340L
        const val WAVE_MS = 360L
        const val POP_MS = 180L
    }
}
