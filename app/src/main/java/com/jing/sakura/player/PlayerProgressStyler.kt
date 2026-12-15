package com.jing.sakura.player

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import androidx.leanback.widget.SeekBar
import com.jing.sakura.R
import java.util.WeakHashMap
import kotlin.math.roundToInt

internal object PlayerProgressStyleSpec {
    const val SIDE_INSET_DP = 8

    val gradientColors = intArrayOf(
        0xFF49D6FF.toInt(),
        0xFF6A74FF.toInt(),
        0xFFD753FF.toInt(),
        0xFFFF4E8B.toInt()
    )
}

/** Applies Aulama branding to Leanback's final SeekBar without replacing its seek behavior. */
internal object PlayerProgressStyler {
    private val styledSeekBars = WeakHashMap<SeekBar, Boolean>()

    fun apply(root: View) {
        val seekBar = root.findViewById<SeekBar>(androidx.leanback.R.id.playback_progress) ?: return
        val density = root.resources.displayMetrics.density
        (seekBar.layoutParams as? ViewGroup.MarginLayoutParams)?.let { params ->
            val inset = (PlayerProgressStyleSpec.SIDE_INSET_DP * density).toInt()
            params.marginStart = maxOf(params.marginStart, inset)
            params.marginEnd = maxOf(params.marginEnd, inset)
            seekBar.layoutParams = params
            // Leanback draws the track half a bar-height inside the view, even
            // when focused. Use its integer pixel inset for the whole row.
            val cap = root.resources.getDimensionPixelSize(
                R.dimen.lb_playback_transport_progressbar_bar_height
            ) / 2
            val end = params.marginEnd + cap
            root.findViewById<View>(R.id.transport_actions)
                ?.setPaddingRelative(params.marginStart + cap, 0, end, 0)
            val timeRow = root.findViewById<View>(androidx.leanback.R.id.total_time)?.parent as? View
            (timeRow?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { timeParams ->
                timeParams.marginEnd = end
                timeRow.layoutParams = timeParams
            }
        }
        if (styledSeekBars.put(seekBar, true) == null) {
            seekBar.addOnLayoutChangeListener { view, left, _, right, _, _, _, _, _ ->
                applyGradient(view as SeekBar, (right - left).toFloat())
                positionPrompts(view)
            }
        }
        seekBar.post {
            applyGradient(seekBar, seekBar.width.toFloat())
            positionPrompts(seekBar)
        }
    }

    // Leanback translates the controls off-screen while a panel opens. Use the
    // settled layout for both the panel's return path and the skip prompt.
    fun restingTransportBounds(control: View, root: View = control.rootView): Rect? {
        if (control.width <= 0 || control.height <= 0) return null
        var child = control
        var left = 0
        var top = 0
        while (child !== root) {
            val parent = child.parent as? View ?: return null
            left += child.left - parent.scrollX
            top += child.top - parent.scrollY
            // The transport's own inset is part of the layout, unlike focus/overlay translation.
            if (child.id == R.id.transport_row) top += child.translationY.roundToInt()
            child = parent
        }
        return Rect(left, top, left + control.width, top + control.height)
    }

    fun positionPrompts(view: View) {
        val root = view.rootView.findViewById<ViewGroup>(R.id.playback_root) ?: return
        val prompts = root.findViewById<View>(R.id.player_skip_actions) ?: return
        val time = root.findViewById<View>(R.id.total_time) ?: return
        if (root.height == 0 || time.height == 0) return
        val top = restingTransportBounds(time, root)?.top ?: return
        if (top !in root.height / 2 until root.height) return
        val gap = (9 * root.resources.displayMetrics.density).roundToInt()
        val margin = root.height - top + gap - prompts.paddingBottom
        val params = prompts.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (params.bottomMargin != margin) {
            params.bottomMargin = margin
            prompts.layoutParams = params
        }
    }

    private fun applyGradient(seekBar: SeekBar, width: Float) {
        if (width <= 0f) return
        runCatching {
            val field = SeekBar::class.java.getDeclaredField("mProgressPaint").apply {
                isAccessible = true
            }
            val paint = field.get(seekBar) as Paint
            paint.shader = LinearGradient(
                0f,
                0f,
                width,
                0f,
                PlayerProgressStyleSpec.gradientColors,
                null,
                Shader.TileMode.CLAMP
            )
            seekBar.invalidate()
        } // If the library changes its paint implementation, retain its native colours.
    }
}
