package com.jing.sakura.player

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.animation.LinearInterpolator
import android.widget.TextView

internal data class CountdownActionVisualStyle(
    val surfaceColor: Int,
    val labelColor: Int,
    val labelShadowColor: Int?
)

internal object CountdownActionVisualPolicy {
    fun resolve(
        isFocused: Boolean,
        isPressed: Boolean,
        countdownActive: Boolean
    ): CountdownActionVisualStyle {
        val usesLightSurface = !countdownActive && (isFocused || isPressed)
        return CountdownActionVisualStyle(
            surfaceColor = when {
                usesLightSurface -> 0xFFFFFFFF.toInt()
                countdownActive -> 0xD9171C25.toInt()
                else -> 0x99171C25.toInt()
            },
            labelColor = when {
                usesLightSurface -> 0xFF08090B.toInt()
                countdownActive -> 0xFFFFFFFF.toInt()
                else -> 0xE8FFFFFF.toInt()
            },
            labelShadowColor = if (countdownActive) 0xB8000000.toInt() else null
        )
    }
}

/** TV action button with a visible left-to-right auto-advance countdown. */
// This view runs under the platform Leanback theme, which does not provide an AppCompat theme.
@android.annotation.SuppressLint("AppCompatCustomView")
class CountdownActionButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : TextView(context, attrs, defStyleAttr) {
    private val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    }
    private val bounds = RectF()
    private var progress = 0f
    private var animator: ValueAnimator? = null

    init {
        background = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
        outlineProvider = null
        clipToOutline = false
        setWillNotDraw(false)
    }

    fun startCountdown(durationMs: Long, onComplete: () -> Unit) {
        cancelCountdown()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs.coerceAtLeast(1L)
            interpolator = LinearInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    if (!cancelled) onComplete()
                }
            })
            start()
        }
    }

    fun cancelCountdown() {
        animator?.cancel()
        animator = null
        progress = 0f
        invalidate()
    }

    /** Stops the countdown without emptying the bar, for while the prompt fades away. */
    fun freezeCountdown() {
        animator?.cancel()
        animator = null
        invalidate()
    }

    /** Empties a bar left over from a frozen countdown when no countdown is running. */
    fun clearIdleProgress() {
        if (animator == null && progress != 0f) {
            progress = 0f
            invalidate()
        }
    }

    fun pauseCountdown() {
        animator?.takeIf { it.isStarted && !it.isPaused }?.pause()
    }

    fun resumeCountdown() {
        animator?.takeIf { it.isPaused }?.resume()
    }

    override fun onDraw(canvas: Canvas) {
        val countdownActive = animator != null || progress > 0f
        val visualStyle = CountdownActionVisualPolicy.resolve(
            isFocused = isFocused,
            isPressed = isPressed,
            countdownActive = countdownActive
        )
        drawSurface(canvas, visualStyle.surfaceColor, progress)

        val label = text.toString()
        val labelPaint = paint
        val x = (width - labelPaint.measureText(label)) / 2f
        val metrics = labelPaint.fontMetrics
        val y = (height - metrics.ascent - metrics.descent) / 2f
        labelPaint.color = visualStyle.labelColor
        visualStyle.labelShadowColor?.let { shadowColor ->
            labelPaint.setShadowLayer(dp(2f), 0f, dp(1f), shadowColor)
        }
        canvas.drawText(label, x, y, labelPaint)
        labelPaint.clearShadowLayer()
    }

    internal fun drawSurface(canvas: Canvas, surfaceColor: Int, progress: Float) {
        // Leave one physical pixel for edge coverage during the TV focus scale animation.
        bounds.set(1.5f, 1.5f, width - 1.5f, height - 1.5f)
        val radius = bounds.height() / 2f
        surfacePaint.color = surfaceColor
        if (progress <= 0f) {
            canvas.drawRoundRect(bounds, radius, radius, surfacePaint)
        } else {
            // Paint the silhouette once. SRC_ATOP preserves its anti-aliased alpha at
            // both ends instead of clipping and painting the same curved edge twice.
            val save = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            canvas.drawRoundRect(bounds, radius, radius, surfacePaint)
            progressPaint.shader = fillShader()
            if (progress >= 1f) {
                canvas.drawPaint(progressPaint)
            } else {
                // Like the 2× pill, keep a full-radius tip even for a very short fill.
                // SRC_ATOP trims the extra width at the left to the button silhouette.
                val fillEdge = bounds.left + bounds.width() * progress
                val start = bounds.left - 2f * radius
                canvas.drawRoundRect(start, bounds.top, fillEdge, bounds.bottom, radius, radius, progressPaint)
                val glowWidth = dp(GLOW_WIDTH_DP)
                val offset = fillEdge - glowWidth
                canvas.translate(offset, 0f)
                progressPaint.shader = glowShader(glowWidth)
                canvas.drawRoundRect(start - offset, bounds.top, glowWidth, bounds.bottom, radius, radius, progressPaint)
            }
            canvas.restoreToCount(save)
        }
    }

    private var cachedFillShader: Shader? = null
    private var cachedFillWidth = -1
    private var cachedGlowShader: Shader? = null
    private var cachedGlowWidth = -1f

    // Shaders are cached so the countdown does not allocate on every frame on older TV boxes.
    private fun fillShader(): Shader {
        val cached = cachedFillShader
        if (cached != null && cachedFillWidth == width) return cached
        return LinearGradient(
            0f,
            0f,
            width.toFloat(),
            0f,
            intArrayOf(0xFF4AD8FF.toInt(), 0xFF7A68FF.toInt(), 0xFFFF4E91.toInt()),
            null,
            Shader.TileMode.CLAMP
        ).also {
            cachedFillShader = it
            cachedFillWidth = width
        }
    }

    private fun glowShader(glowWidth: Float): Shader {
        val cached = cachedGlowShader
        if (cached != null && cachedGlowWidth == glowWidth) return cached
        return LinearGradient(
            0f,
            0f,
            glowWidth,
            0f,
            intArrayOf(0x00FFFFFF, 0x66FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.85f, 1f),
            Shader.TileMode.CLAMP
        ).also {
            cachedGlowShader = it
            cachedGlowWidth = glowWidth
        }
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        cancelCountdown()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private companion object {
        const val GLOW_WIDTH_DP = 26f
    }
}
