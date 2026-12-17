package com.jing.sakura.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.TvLanguagePreferences

/** Draw from the remote's hold clock, so a late frame cannot finish charging early. */
class SpeedBoostOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE610111B.toInt() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 19f * resources.displayMetrics.scaledDensity
        typeface = ResourcesCompat.getFont(context, R.font.resource_han_rounded_hk_heavy)
    }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val bounds = RectF()
    private val filled = RectF()
    private val clip = Path()
    private val arrows = Path()
    private var charge = 0f
    private var locked = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        bounds.set(0f, 0f, w.toFloat(), h.toFloat())
        fill.shader = LinearGradient(0f, 0f, bounds.right, 0f,
            intArrayOf(0xff88e6ff.toInt(), 0xffc5afff.toInt(), 0xffff93c9.toInt()),
            null, Shader.TileMode.CLAMP)
        arrows.rewind()
        val y = h / 2f
        for (offset in floatArrayOf(-24f, -15f)) {
            val x = w / 2f + offset * density
            arrows.moveTo(x, y - 6f * density)
            arrows.lineTo(x + 8f * density, y)
            arrows.lineTo(x, y + 6f * density)
            arrows.close()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        canvas.drawRoundRect(bounds, radius, radius, track)
        drawLabel(canvas, Color.WHITE)
        if (charge <= 0f) return
        filled.set(0f, 0f, width * charge, bounds.bottom)
        clip.rewind()
        clip.addRoundRect(bounds, radius, radius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clip)
        canvas.drawRoundRect(filled, radius, radius, fill)
        // Keep the part of the label over the light fill dark, even mid-transition.
        clip.rewind()
        clip.addRoundRect(filled, radius, radius, Path.Direction.CW)
        canvas.clipPath(clip)
        drawLabel(canvas, 0xFF141322.toInt())
        canvas.restoreToCount(save)
    }

    private fun drawLabel(canvas: Canvas, tint: Int) {
        val x = width / 2f
        val y = height / 2f
        label.color = tint
        canvas.drawText("2×", x + 12f * density, y - (label.ascent() + label.descent()) / 2f, label)
        icon.color = tint
        icon.style = Paint.Style.FILL
        if (!locked) {
            canvas.drawPath(arrows, icon)
        } else {
            val cx = x - 16f * density
            canvas.drawRoundRect(cx - 7f * density, y - 2f * density, cx + 7f * density,
                y + 8f * density, 2.5f * density, 2.5f * density, icon)
            icon.style = Paint.Style.STROKE
            canvas.drawArc(cx - 4.5f * density, y - 9f * density, cx + 4.5f * density,
                y + 4f * density, 180f, 180f, false, icon)
        }
    }

    private fun describe() {
        contentDescription = when (TvLanguagePreferences.get(context).language.value) {
            TvLanguage.Cantonese -> if (locked) "2 倍速已鎖定，撳返回解除" else "2 倍速，撳住 3 秒鎖定"
            TvLanguage.Traditional -> if (locked) "2 倍速已鎖定，按返回解除" else "2 倍速，長按 3 秒鎖定"
            TvLanguage.Simplified -> if (locked) "2 倍速已锁定，按返回解除" else "2 倍速，长按 3 秒锁定"
        }
    }

    fun updateCharge(value: Float, isLocked: Boolean) {
        charge = value.coerceIn(0f, 1f)
        if (isLocked && !locked) {
            locked = true
            describe()
            animate().cancel()
            animate().alpha(.86f).translationY(-8f * density)
                .setDuration(if (TvOptions.simpleMotion) 0L else 180L).start()
        }
        invalidate()
    }

    fun showBoost() {
        animate().cancel()
        charge = 0f
        locked = false
        describe()
        visibility = VISIBLE
        alpha = 0f
        translationY = if (TvOptions.simpleMotion) 0f else -6f * density
        animate().alpha(1f).translationY(0f).setDuration(if (TvOptions.simpleMotion) 0L else 130L).start()
        invalidate()
    }

    fun hideBoost() {
        animate().cancel()
        animate().alpha(0f).setDuration(if (TvOptions.simpleMotion) 0L else 100L)
            .withEndAction { visibility = GONE }.start()
    }
}
