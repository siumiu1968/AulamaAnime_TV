package com.jing.sakura.player

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.roundToInt

/** Same 48-unit SVG geometry and independent clocks as the web player. */
internal class PlayerLoadingRing(private val reducedMotion: Boolean = false) : Drawable(), Animatable {
    private val ease = PathInterpolator(.4f, 0f, .2f, 1f)
    private val appear = PathInterpolator(0f, 0f, .58f, 1f)
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidateSelf() }
    }
    private var opacity = 255
    private var still = reducedMotion
    private val circle = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onBoundsChange(bounds: Rect) {
        val side = minOf(bounds.width(), bounds.height()).toFloat()
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        paint.strokeWidth = side * 4.5f / 48f
        val radius = side * 19f / 48f
        circle.set(cx - radius, cy - radius, cx + radius, cy + radius)
        paint.shader = SweepGradient(cx, cy, intArrayOf(
            0xff61e9ff.toInt(), 0xff679bff.toInt(), 0xffb789ff.toInt(),
            0xffff79b8.toInt(), 0xffffbd85.toInt(), 0xff61e9ff.toInt()
        ), floatArrayOf(0f, .21f, .43f, .66f, .83f, 1f))
    }

    override fun start() {
        still = reducedMotion || (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())
        if (!still && !clock.isStarted) clock.start()
        invalidateSelf()
    }

    override fun stop() = clock.cancel()
    override fun isRunning() = clock.isRunning

    override fun draw(canvas: Canvas) = drawAt(canvas, if (clock.isStarted) clock.currentPlayTime else 0L)

    internal fun drawAt(canvas: Canvas, millis: Long) {
        // player-loading-sweep eases each half separately. The tail travels
        // 14 units while growing, then catches up by the end of the turn.
        val half = millis % 1350L / 675f
        val growing = half < 1f
        val t = ease.getInterpolation(if (growing) half else half - 1f)
        val length = if (still) 72f else if (growing) 8f + 80f * t else 88f - 80f * t
        val offset = if (still) 12f else if (growing) 14f * t else 14f + (119.38f - 14f) * t
        val turn = if (still) 0f else millis % 1600L * 360f / 1600f
        val alpha = if (still || millis >= 160L) opacity else
            (opacity * appear.getInterpolation(millis / 160f)).roundToInt()
        val save = canvas.save()
        canvas.rotate(turn, circle.centerX(), circle.centerY())
        paint.alpha = (alpha * .12f).roundToInt()
        canvas.drawOval(circle, paint)
        paint.alpha = alpha
        canvas.drawArc(circle, offset * 360f / 119.38f, length * 360f / 119.38f, false, paint)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
    override fun getAlpha() = opacity
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated by Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
