package com.jing.sakura.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Shader
import android.util.AttributeSet
import android.widget.TextView
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import com.jing.sakura.compose.screen.artworkBrush
import com.jing.sakura.compose.screen.readableArtworkAccent

/** Keep the existing black shadow independent of the artwork gradient, including during marquee. */
internal class PlayerTitleView(context: Context, attrs: AttributeSet) : TextView(context, attrs) {
    private var accent = Color.Unspecified
    private var gradient: Shader? = null
    private var gradientWidth = 0f

    fun setArtworkAccent(color: Color) {
        if (color == accent) return
        accent = color
        gradient = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val length = layout?.takeIf { it.lineCount > 0 }?.getLineWidth(0) ?: 0f
        if (length <= 0f || accent == Color.Unspecified) return super.onDraw(canvas)
        if (gradient == null || length != gradientWidth) {
            gradientWidth = length
            val brush = artworkBrush(readableArtworkAccent(accent), length) as ShaderBrush
            gradient = brush.createShader(Size(length, height.toFloat()))
        }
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
