package com.jing.sakura.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.TvLanguagePreferences
import kotlin.math.ceil

/** The playhead follows the video. Only the fill inside it follows the remote's hold clock. */
class SpeedBoostOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val cap = resources.getDimensionPixelSize(R.dimen.lb_playback_transport_progressbar_bar_height) / 2
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = Color.WHITE }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 14f * resources.displayMetrics.scaledDensity.coerceIn(dp, 1.25f * dp)
        typeface = ResourcesCompat.getFont(context, R.font.resource_han_rounded_hk_heavy)
    }
    private val baseline = -(label.ascent() + label.descent()) / 2f
    private val textWidth = label.measureText("2×")
    private val pillWidth = textWidth + 40f * dp
    private val pillBackground = 0xff191925.toInt()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // Composite the translucent track colours on the pill base once. This keeps
        // white glyph edges from showing through when the dark label replaces them.
        val colors = PlayerProgressStyleSpec.gradientColors.map { ColorUtils.compositeColors(it, pillBackground) }
        shader = LinearGradient(0f, 0f, pillWidth, 0f, colors.toIntArray(), null, Shader.TileMode.CLAMP)
    }
    private val chargeMask = Path()
    private val arrows = Path().apply {
        for (x in floatArrayOf(0f, 7f * dp)) {
            moveTo(x, -5f * dp)
            lineTo(x + 6.5f * dp, 0f)
            lineTo(x, 5f * dp)
            close()
        }
    }

    // Keep the glyphs and icon on one grid. Filtering lets the whole label follow
    // fractional playhead movement, even as the charge boundary changes its colour.
    private val boostMask = labelMask(locked = false)
    private val lockMask = labelMask(locked = true)

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88787a85.toInt() }
    private val played = Paint(Paint.ANTI_ALIAS_FLAG)
    private var seekBounds: Rect? = null
    private var position = -1f
    private var charge = 0f
    private var lockedAt = 0L
    private var reducedMotion = false

    fun showBoost(seekBar: View?) {
        animate().cancel()
        val root = parent as? View
        seekBounds = if (root != null && seekBar != null) {
            PlayerProgressStyler.restingTransportBounds(seekBar, root)?.takeIf {
                it.centerY() in root.height / 2 until root.height && it.width() > pillWidth
            }
        } else null
        played.shader = null
        reducedMotion = TvOptions.simpleMotion
        lockedAt = 0L
        position = -1f
        charge = 0f
        alpha = 1f
        visibility = VISIBLE
        describe()
        invalidate()
    }

    fun updateCharge(value: Float, positionMs: Long, durationMs: Long) {
        charge = value.coerceIn(0f, 1f)
        position = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else -1f
        invalidate()
    }

    fun lockBoost() {
        charge = 1f
        lockedAt = SystemClock.uptimeMillis()
        describe()
        invalidate()
    }

    fun hideBoost() {
        animate().cancel()
        if (reducedMotion) visibility = GONE else {
            animate().alpha(0f).setDuration(100L).withEndAction { visibility = GONE }.start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (lockedAt == 0L) {
            drawTimeline(canvas, 1f)
            return
        }
        // A brief closed lock at the playhead, then a static, unobtrusive corner mark.
        val elapsed = SystemClock.uptimeMillis() - lockedAt
        val fade = if (reducedMotion) 1f else ((elapsed - 200L) / 160f).coerceIn(0f, 1f)
        if (fade < 1f) {
            drawTimeline(canvas, 1f - fade)
            postInvalidateOnAnimation()
        }
        if (fade > 0f) drawCorner(canvas, fade)
    }

    private fun drawTimeline(canvas: Canvas, opacity: Float) {
        val bar = seekBounds
        val start = if (bar != null) bar.left + cap.toFloat() else 47f * dp
        val end = if (bar != null) bar.right - cap.toFloat() else width - 47f * dp
        val y = bar?.exactCenterY() ?: (height - 64f * dp)
        val x = if (position < 0f) width / 2f else start + (end - start) * position
        val saved = if (opacity < 1f) canvas.saveLayerAlpha(
            0f, y - 16f * dp, width.toFloat(), y + 16f * dp, (255 * opacity).toInt()
        ) else canvas.save()
        canvas.translate(0f, y)
        if (position >= 0f) {
            if (played.shader == null) {
                played.shader = LinearGradient(start, 0f, end, 0f, PlayerProgressStyleSpec.gradientColors,
                    null, Shader.TileMode.CLAMP)
            }
            val r = 2f * dp
            canvas.drawRoundRect(start, -r, end, r, r, r, track)
            canvas.drawRoundRect(start, -r, x, r, r, r, played)
        }
        val t = if (reducedMotion) 1f else (charge / .08f).coerceAtMost(1f)
        val open = 1f - (1f - t) * (1f - t)
        val radius = (7f + 7f * open) * dp
        val w = 14f * dp + (pillWidth - 14f * dp) * open
        // Grow inwards near either edge instead of clipping the label at episode boundaries.
        val left = (x - w / 2f).coerceIn(start - 7f * dp, maxOf(start - 7f * dp, end + 7f * dp - w))
        canvas.translate(left, 0f)
        ink.color = pillBackground
        canvas.drawRoundRect(0f, -radius, w, radius, radius, radius, ink)
        // Reveal a full-size rounded shape. A narrow roundRect would protrude past the left cap.
        if (open < 1f) {
            fill.alpha = ((1f - open) * 255).toInt()
            canvas.drawRoundRect(0f, -radius, w, radius, radius, radius, fill)
            fill.alpha = 255
        }
        if (open > .75f && charge < 1f) drawPillLabel(canvas, w, open, Color.WHITE)
        // Move a full-radius cap through the pill. The outer shape clips the left edge
        // even when the charge is narrower than a single radius.
        if (charge < 1f) {
            chargeMask.rewind()
            chargeMask.addRoundRect(-2f * radius, -radius, w * charge, radius,
                radius, radius, Path.Direction.CW)
            canvas.clipPath(chargeMask)
        }
        canvas.drawRoundRect(0f, -radius, w, radius, radius, radius, fill)
        if (open > .75f) drawPillLabel(canvas, w, open, 0xff0c0b19.toInt())
        canvas.restoreToCount(saved)
    }

    private fun labelMask(locked: Boolean): Bitmap {
        val mask = Bitmap.createBitmap(ceil(pillWidth).toInt(), ceil(28f * dp).toInt(), Bitmap.Config.ALPHA_8)
        mask.density = Bitmap.DENSITY_NONE
        val canvas = Canvas(mask)
        val x = (mask.width - textWidth) / 2f - 9f * dp
        canvas.translate(x, mask.height / 2f)
        canvas.drawText("2×", 0f, baseline, label)
        canvas.translate(textWidth + 4f * dp, 0f)
        if (locked) drawLock(canvas) else canvas.drawPath(arrows, ink)
        return mask
    }

    private fun drawPillLabel(canvas: Canvas, width: Float, open: Float, color: Int) {
        val saved = canvas.save()
        canvas.translate(width / 2f, 0f)
        canvas.scale(open, open)
        ink.color = color
        ink.alpha = ((open - .75f) * 4f * 255).toInt()
        val mask = if (lockedAt == 0L) boostMask else lockMask
        canvas.drawBitmap(mask, -mask.width / 2f, -mask.height / 2f, ink)
        canvas.restoreToCount(saved)
    }

    private fun drawCorner(canvas: Canvas, opacity: Float) {
        val saved = canvas.save()
        // Anchor the outer edge, so scaling the contents preserves equal top and right insets.
        val inset = 24f * dp
        canvas.translate(width - inset, inset)
        canvas.scale(.9f, .9f)
        canvas.translate(-8f * dp, 11f * dp)
        val w = textWidth + 18f * dp
        ink.color = Color.BLACK
        ink.alpha = (64 * opacity).toInt()
        canvas.drawRoundRect(-w - 8f * dp, -11f * dp, 8f * dp, 11f * dp, 11f * dp, 11f * dp, ink)
        ink.color = Color.WHITE
        ink.alpha = (148 * opacity).toInt()
        label.color = ink.color
        canvas.drawText("2×", -textWidth, baseline, label)
        canvas.translate(-w, 0f)
        drawLock(canvas)
        canvas.restoreToCount(saved)
    }

    private fun drawLock(canvas: Canvas) {
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 2f * dp
        canvas.drawArc(3.5f * dp, -6f * dp, 10.5f * dp, 3f * dp, 180f, 180f, false, ink)
        ink.style = Paint.Style.FILL
        canvas.drawRoundRect(dp, -2f * dp, 13f * dp, 6f * dp, 2f * dp, 2f * dp, ink)
    }

    private fun describe() {
        val locked = lockedAt != 0L
        contentDescription = when (TvLanguagePreferences.get(context).language.value) {
            TvLanguage.English -> if (locked) "2× locked. Press Back to unlock" else "2× · Hold 3s to lock"
            TvLanguage.Cantonese -> if (locked) "2 倍速已鎖定，撳返回解除" else "2 倍速，撳住 3 秒鎖定"
            TvLanguage.Traditional -> if (locked) "2 倍速已鎖定，按返回解除" else "2 倍速，長按 3 秒鎖定"
            TvLanguage.Simplified -> if (locked) "2 倍速已锁定，按返回解除" else "2 倍速，长按 3 秒锁定"
        }
    }
}
