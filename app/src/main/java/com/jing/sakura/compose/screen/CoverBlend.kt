package com.jing.sakura.compose.screen

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** Sample the visible edge once, then let texture filtering blend eight bands. */
internal fun coverBlend(bitmap: Bitmap, viewport: IntSize, width: Int): ImageBitmap {
    val cols = 96
    val bands = 8
    val pixels = IntArray(cols * bands)
    val scale = maxOf(width.toFloat()/bitmap.width, viewport.height.toFloat()/bitmap.height)
    val visibleWidth = width / scale
    val left = (bitmap.width - visibleWidth) / 2f
    val edge = (viewport.width - width).coerceAtLeast(1).toFloat()
    for (band in 0 until bands) {
        var red = 0
        var green = 0
        var blue = 0
        for (y in 0..7) for (x in 0..7) {
            val sx = (left + visibleWidth * (x + .5f) / 46).toInt().coerceIn(0, bitmap.width - 1)
            val sy = (viewport.height / scale * (band + (y + .5f) / 8) / bands).toInt().coerceIn(0, bitmap.height - 1)
            val color = bitmap.getPixel(sx, sy)
            red += Color.red(color)
            green += Color.green(color)
            blue += Color.blue(color)
        }
        for (col in 0 until cols) {
            val x = (col + .5f) * viewport.width / cols
            val u = (x / edge).coerceIn(0f,1f)
            val mask = ((x-edge)/(width*.29f)).coerceIn(0f,1f)
            val opacity = (1f-mask)*(1f-mask)*(1f+1.15f*mask)
            val mix = .37f * u * u * u
            fun channel(sum: Int, base: Int) = (base + (sum/64f - base)*mix).roundToInt()
            pixels[band*cols+col] = Color.argb((255*opacity).roundToInt(), channel(red,9), channel(green,9), channel(blue,13))
        }
    }
    return Bitmap.createBitmap(pixels, cols, bands, Bitmap.Config.ARGB_8888).asImageBitmap()
}
