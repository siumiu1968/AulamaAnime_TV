package com.jing.sakura.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.jing.sakura.R
import com.jing.sakura.compose.common.ChineseText
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.TvLanguagePreferences

/** Keep the crisp black shadow independent of the 4K gradient, matching PlayerTitleView. */
internal class ChipCaptionView(context: Context, attrs: AttributeSet) : TextView(context, attrs) {
    private var gradientColors: IntArray? = null
    private var gradient: Shader? = null
    private var gradientWidth = 0f

    fun setGradientColors(colors: IntArray?) {
        if (gradientColors.contentEquals(colors)) return
        gradientColors = colors
        gradient = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val colors = gradientColors
        val length = layout?.takeIf { it.lineCount > 0 }?.getLineWidth(0) ?: 0f
        if (colors == null || length <= 0f) return super.onDraw(canvas)
        if (gradient == null || length != gradientWidth) {
            gradientWidth = length
            gradient = LinearGradient(0f, 0f, length, 0f, colors, null, Shader.TileMode.CLAMP)
        }
        // First pass paints the crisp black drop shadow without being tinted by the gradient shader.
        super.onDraw(canvas)
        paint.clearShadowLayer()
        paint.shader = gradient
        try {
            super.onDraw(canvas)
        } finally {
            paint.shader = null
            paint.setShadowLayer(shadowRadius, shadowDx, shadowDy, shadowColor)
        }
    }
}

/** The transport presenter owns clicks, key events and action descriptions. */
class ControlChip(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private val language = TvLanguagePreferences.get(context).language.value
    private val shape = GradientDrawable().apply {
        cornerRadius = resources.getDimension(R.dimen.player_control_chip_height) / 2f
    }
    // Keep the shader off the solid drawable even after a 4K frame has been drawn.
    private val activeFill by lazy(LazyThreadSafetyMode.NONE) {
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, qualityFill).apply {
            cornerRadius = resources.getDimension(R.dimen.player_control_chip_height) / 2f
        }
    }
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

    internal fun setActionAvailable(available: Boolean) {
        if (isEnabled == available) return
        if (!available && hasFocus()) {
            // Request the stable play/pause target before Android can pick a different row.
            ((parent as? ViewGroup)?.parent as? PrimaryControlsDock)?.playPause?.requestFocus()
        }
        isEnabled = available
        isFocusable = available
        isClickable = available
        alpha = if (available) 1f else 0.42f
        paintState()
    }

    override fun performClick(): Boolean = isEnabled && super.performClick()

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
        val short = quality?.caption ?: compactChipLabel(full, language)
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
        val iconSize = (22f * density).toInt()
        image?.takeIf { it.layoutParams.width != iconSize }?.let { icon ->
            icon.layoutParams = icon.layoutParams.apply {
                width = iconSize
                height = iconSize
            }
        }
        val heightPx = resources.getDimensionPixelSize(R.dimen.player_control_chip_height)
        val base = resources.getDimensionPixelSize(R.dimen.player_secondary_chip_width)
        val text = when {
            macQuality -> QualityPill.MAC_BOTH.caption
            quality != null -> ChineseText.convert("畫質", language)
            else -> label.text.toString()
        }
        // Reserve the widest caption for each quality mode, plus 12dp on either side.
        val wanted = if (transport) heightPx else
            maxOf(base, kotlin.math.ceil(maxOf(label.paint.measureText(text),
                label.paint.measureText(label.text.toString())) + 48f * density).toInt())
        if (layoutParams.width != wanted || layoutParams.height != heightPx) {
            layoutParams.width = wanted
            layoutParams.height = heightPx
            requestLayout()
        }
        // Leanback spaces centres. Both neighbours can grow independently.
        fun spaceBetween(left: ControlChip?, right: ControlChip?) {
            if (left == null || right == null) return
            val params = left.layoutParams as ViewGroup.MarginLayoutParams
            // Offset Leanback's centre spacing so changing a caption keeps the same gap on both sides.
            val centres = resources.getDimensionPixelSize(androidx.leanback.R.dimen.lb_control_icon_width) +
                resources.getDimensionPixelSize(androidx.leanback.R.dimen.lb_playback_controls_child_margin_default)
            val gap = (params.width + right.layoutParams.width) / 2 - centres +
                resources.getDimensionPixelSize(R.dimen.player_control_chip_gap)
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
        // The focus fill changes, but the visible height stays identical across both docks.
        paintState()
    }

    private fun paintState() {
        val focused = isEnabled && isFocused
        val ink = 0xff11121a.toInt()
        val enhanced = when (quality) {
            null, QualityPill.OFF, QualityPill.MAC_IDLE -> false
            else -> true
        }
        val uhd = quality == QualityPill.LOCAL || quality == QualityPill.MAC_4K || quality == QualityPill.MAC_BOTH
        background = if (uhd && !focused) activeFill else {
            shape.setColor(if (focused) Color.WHITE else 0x44232630)
            shape
        }
        image?.setColorFilter(when {
            !isEnabled -> 0xff808692.toInt()
            focused -> ink
            else -> Color.WHITE
        })
        caption?.apply {
            setTextColor(if (focused) ink else Color.WHITE)
            // Keep the black shadow independent of the gradient shader, matching PlayerTitleView and transport time labels.
            val chipCaption = this as? ChipCaptionView
            if (chipCaption != null) {
                paint.shader = null
                chipCaption.setGradientColors(if (enhanced && !focused && text.isNotEmpty()) qualityColors else null)
            } else {
                paint.shader = if (enhanced && !focused && text.isNotEmpty()) {
                    LinearGradient(0f, 0f, paint.measureText(text, 0, text.length), 0f,
                        qualityColors, null, Shader.TileMode.CLAMP)
                } else null
            }
            when {
                focused || transport -> setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                else -> setShadowLayer(4f, 0f, 1.5f, 0xff000000.toInt())
            }
        }
    }
    internal companion object {
        val qualityFill = intArrayOf(0x4c1d3047, 0x52452b39)
        val qualityColors = intArrayOf(
            0xff5ef5ef.toInt(), 0xff86caff.toInt(), 0xffccabff.toInt(),
            0xffff91cf.toInt(), 0xffffd88b.toInt()
        )

        fun compactChipLabel(full: String, language: TvLanguage): String = when {
            full.startsWith("播放速度") -> full.substringAfterLast(" ")
            full == "Subtitles" || full.startsWith("Subtitles · ") -> "Subs"
            language == TvLanguage.English && full in listOf("選擇集數", "Episodes") -> "Eps"
            full == "Source" -> "Source"
            full == "選擇集數" -> "集數"
            full == "切換線路" -> "線路"
            else -> full
        }
    }
}

class PrimaryControlsDock(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    internal val playPause get() = (getChildAt(0) as? ViewGroup)?.getChildAt(1)

    override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
        val start = views.size
        super.addFocusables(views, direction, focusableMode)
        // Leanback's ControlBar adds its remembered child directly for vertical moves,
        // even if a switch to a shorter line has since disabled that button.
        if ((direction == FOCUS_DOWN || direction == FOCUS_UP) &&
            views.size == start + 1 && !views[start].isFocusable) {
            views.removeAt(start)
            playPause?.addFocusables(views, direction, focusableMode)
        }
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
