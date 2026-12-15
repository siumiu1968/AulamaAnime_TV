package com.jing.sakura.player

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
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
        // Leanback uses its secondary layout in both transport rows.
        val dock = (parent as? android.view.View)?.parent as? android.view.View
        if (dock?.id == androidx.leanback.R.id.controls_dock) {
            caption?.visibility = GONE
            val density = resources.displayMetrics.density
            val diameter = (40f*density).toInt()
            layoutParams = layoutParams.apply {
                width = diameter
                height = diameter
                // Leanback rewrites marginStart for both bars. Only tighten the transport buttons.
                (this as? ViewGroup.MarginLayoutParams)?.marginEnd = -(26f * density).toInt()
            }
            image?.let { it.layoutParams = it.layoutParams.apply { width = (23f*density).toInt(); height = width } }
        }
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
        val short = when {
            full.startsWith("播放速度") -> full.substringAfterLast(" ")
            full.startsWith("畫質") || full.startsWith("4K") -> "畫質"
            full == "選擇集數" -> "集數"
            full == "切換線路" -> "線路"
            else -> full
        }
        caption?.text = ChineseText.convert(short, language)
        super.setContentDescription(ChineseText.convert(full, language))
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
        val fg = if (isFocused) 0xff11121a.toInt() else Color.WHITE
        shape.setColor(if (isFocused) Color.WHITE else 0x70232630)
        image?.setColorFilter(fg)
        caption?.setTextColor(fg)
    }
}
