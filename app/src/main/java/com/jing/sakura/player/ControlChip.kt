package com.jing.sakura.player

import android.content.Context
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.ChineseText
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.TvLanguagePreferences

/** The transport presenter owns clicks, key events and action descriptions. */
class ControlChip(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private val language = TvLanguagePreferences.get(context).language.value
    private val shape = GradientDrawable().apply { cornerRadius = 32f * resources.displayMetrics.density }
    private var caption: TextView? = null
    private var image: ImageView? = null
    private var transport = false
    private var quality: QualityPill? = null
    private var speed = false
    private val macQuality get() = quality?.assisted == true || quality == QualityPill.MAC_IDLE

    override fun onFinishInflate() {
        super.onFinishInflate()
        background = shape
        image = findViewById(androidx.leanback.R.id.icon)
        caption = findViewById<TextView>(R.id.transport_caption)?.also {
            it.typeface = ResourcesCompat.getFont(context, if (language == TvLanguage.Simplified)
                R.font.resource_han_rounded_cn_heavy else R.font.resource_han_rounded_hk_heavy)
        }
        paintState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sizeControl()
        paintState()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val bar = parent as? ViewGroup ?: return
        // Pin the two outside edges through every frame of focus scaling.
        val dock = (bar.parent as? ViewGroup)?.id
        pivotX = when {
            dock == R.id.controls_dock && bar.getChildAt(0) === this -> 0f
            dock == R.id.secondary_controls_dock && bar.getChildAt(bar.childCount - 1) === this -> width.toFloat()
            else -> width / 2f
        }
        pivotY = height / 2f
    }

    override fun setContentDescription(description: CharSequence?) {
        val full = description?.toString().orEmpty()
        val previousQuality = quality
        quality = QualityPill.fromDescription(full)
        speed = full.startsWith("播放速度")
        val short = quality?.caption ?: when {
            speed -> full.substringAfterLast(" ")
            language == TvLanguage.English && full in listOf("選擇集數", "Episodes") -> "Eps"
            full == "Subtitles" -> "Subs"
            full == "選擇集數" -> "集數"
            full == "切換線路" -> "線路"
            else -> full
        }
        caption?.text = ChineseText.convert(short, language)
        val wasTransport = transport
        sizeControl()
        if (quality != previousQuality || transport != wasTransport) paintState()
        super.setContentDescription(ChineseText.convert(full, language))
    }

    private fun sizeControl() {
        val row = parent as? ViewGroup ?: return
        val dock = (row.parent as? ViewGroup)?.id ?: return
        val primary = dock == R.id.controls_dock
        if (!primary && dock != R.id.secondary_controls_dock) return
        val index = row.indexOfChild(this)
        val label = caption ?: return
        val density = resources.displayMetrics.density
        transport = primary && !speed
        label.visibility = if (transport) GONE else VISIBLE
        val iconSize = ((if (transport) 23f else 19f) * density).toInt()
        image?.takeIf { it.layoutParams.width != iconSize }?.let { icon ->
            icon.layoutParams = icon.layoutParams.apply {
                width = iconSize
                height = iconSize
            }
        }
        val heightPx = ((if (primary) 40f else 35f) * density).toInt()
        val base = resources.getDimensionPixelSize(R.dimen.player_secondary_chip_width)
        val text = when {
            macQuality -> QualityPill.MAC_BOTH.caption
            quality != null -> ChineseText.convert("畫質", language)
            speed -> label.text.toString()
            else -> ""
        }
        // Icon 19dp, gap 5dp and 11dp of space on either side of the group.
        val wanted = if (transport) heightPx else
            maxOf(base, kotlin.math.ceil(label.paint.measureText(text) + 46f * density).toInt())
        if (layoutParams.width != wanted || layoutParams.height != heightPx) {
            layoutParams.width = wanted
            layoutParams.height = heightPx
            requestLayout()
        }
        // Leanback spaces centres. Both neighbours can grow independently.
        fun spaceBetween(left: ControlChip?, right: ControlChip?) {
            if (left == null || right == null) return
            val params = left.layoutParams as ViewGroup.MarginLayoutParams
            // An 80dp centre spacing minus 72dp leaves 8dp even when the rate label grows.
            val inset = if (primary) (72f * density).toInt() else base
            val gap = (params.width + right.layoutParams.width) / 2 - inset +
                if (right.macQuality) (5f * density).toInt() else 0
            if (params.marginEnd != gap) {
                params.marginEnd = gap
                left.requestLayout()
            }
        }
        spaceBetween(row.getChildAt(index - 1) as? ControlChip, this)
        spaceBetween(this, row.getChildAt(index + 1) as? ControlChip)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, rect: Rect?) {
        super.onFocusChanged(gainFocus, direction, rect)
        paintState()
        val scale = if (gainFocus && !TvOptions.simpleMotion) 1.09f else 1f
        animate().scaleX(scale).scaleY(scale)
            .translationY(if (gainFocus && !TvOptions.simpleMotion) -1.5f * resources.displayMetrics.density else 0f)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.7f))
            .setDuration(if (TvOptions.simpleMotion) 0L else if (gainFocus) 155L else 110L).start()
    }

    private fun paintState() {
        val focused = isFocused
        val ink = 0xff11121a.toInt()
        val enhanced = when (quality) {
            null, QualityPill.OFF, QualityPill.MAC_IDLE -> false
            else -> true
        }
        // Keep the circular controls legible even over a white video frame.
        shape.setColor(when {
            focused -> Color.WHITE
            transport || speed -> 0xad11131d.toInt()
            else -> 0x70232630
        })
        image?.setColorFilter(when {
            focused -> ink
            transport -> 0xffe9ecf3.toInt()
            else -> Color.WHITE
        })
        caption?.apply {
            setTextColor(if (focused) ink else Color.WHITE)
            // Bind to the glyphs, not the fixed-width pill. Leanback can reuse this view
            // for a shorter caption before the next layout pass.
            paint.shader = if (enhanced && !focused && text.isNotEmpty()) {
                LinearGradient(0f, 0f, paint.measureText(text, 0, text.length), 0f,
                    qualityColors, null, Shader.TileMode.CLAMP)
            } else null
            if (focused || transport) setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            else setShadowLayer(3f, 0f, 1f, 0xa0000000.toInt())
        }
    }
    private companion object {
        val qualityColors = intArrayOf(
            0xff5ef5ef.toInt(), 0xff86caff.toInt(), 0xffccabff.toInt(),
            0xffff91cf.toInt(), 0xffffd88b.toInt()
        )
    }
}

// Leanback measures its row before changing the gaps between button centres.
// Anchor the actual last button, even on the frame a long Mac caption shrinks.
class SecondaryControlsDock(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val row = getChildAt(0) as? ViewGroup ?: return
        val last = row.getChildAt(row.childCount - 1) ?: return
        row.offsetLeftAndRight(width - paddingRight - row.left - last.right)
    }
}
