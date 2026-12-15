package com.jing.sakura.compose.screen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val PROJECT_URL = "https://github.com/siumiu1968/AulamaAnime_TV"

@Composable
internal fun StarCode() {
    val code by produceState<Bitmap?>(null) {
        value = withContext(Dispatchers.Default) { projectQrBitmap() }
    }
    Box(Modifier.size(284.dp).clip(RoundedCornerShape(23.dp)), contentAlignment = Alignment.Center) {
        code?.let {
            Image(it.asImageBitmap(), PROJECT_URL, Modifier.size(284.dp))
            Icon(Icons.Rounded.Star, null, Modifier.size(31.dp), tint = Color(0xffffd362))
        }
    }
}

// Never cache or log single-use pairing data. Leave the centre of the login QR intact.
@Composable
internal fun ScanCode(url: String, size: Int = 284, description: String = "QR Code") {
    val code by produceState<Bitmap?>(null, url) {
        value = null
        value = withContext(Dispatchers.Default) { runCatching { qrBitmap(url, false) }.getOrNull() }
    }
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(23.dp)), contentAlignment = Alignment.Center) {
        if (code == null) LoadingLight(Modifier.size(108.dp, 46.dp))
        AnimatedVisibility(code != null, enter = fadeIn(tween(motion(230)))) {
            code?.let { Image(it.asImageBitmap(), description, Modifier.size(size.dp)) }
        }
    }
}

internal fun projectQrBitmap(): Bitmap = qrBitmap(PROJECT_URL, true)

private fun qrBitmap(value: String, star: Boolean): Bitmap {
    val bits = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H, EncodeHintType.MARGIN to 4))
    val n = bits.width
    val side = n * 14
    val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(14f, 14f)
    val end = n.toFloat()
    val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    ink.shader = LinearGradient(0f, 0f, end, end, 0xffd4fcff.toInt(), 0xfff9deff.toInt(), Shader.TileMode.CLAMP)
    canvas.drawPaint(ink)
    ink.shader = LinearGradient(4f, 4f, end - 4, end - 4, intArrayOf(0xff073450.toInt(),
        0xff312282.toInt(), 0xff641554.toInt()), null, Shader.TileMode.CLAMP)
    for (y in 4 until n - 4) for (x in 4 until n - 4) {
        if (!bits[x,y] || (x < 11 && (y < 11 || y >= n - 11)) || (x >= n - 11 && y < 11)) continue
        val cx = x + .5f
        val cy = y + .5f
        canvas.drawCircle(cx, cy, .49f, ink)
        if (bits[x+1,y]) canvas.drawRect(cx, cy - .49f, cx + 1, cy + .49f, ink)
        if (bits[x,y+1]) canvas.drawRect(cx - .49f, cy, cx + .49f, cy + 1, ink)
    }
    fun finder(x: Float, y: Float) {
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 1f
        canvas.drawRoundRect(x + .5f, y + .5f, x + 6.5f, y + 6.5f, 1.5f, 1.5f, ink)
        ink.style = Paint.Style.FILL
        canvas.drawRoundRect(x + 2, y + 2, x + 5, y + 5, .94f, .94f, ink)
    }
    finder(4f, 4f)
    finder(end - 11, 4f)
    finder(4f, end - 11)
    if (!star) return bitmap
    ink.shader = null
    ink.color = 0xfff1eeff.toInt()
    canvas.drawCircle(end / 2, end / 2, 4.12f, ink)
    ink.color = 0xff241c55.toInt()
    canvas.drawCircle(end / 2, end / 2, 3.46f, ink)
    return bitmap
}
