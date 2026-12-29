package com.jing.sakura.compose.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

private object ArtworkAccentCache {
    private const val PREFERENCES_NAME = "artwork_accent_cache"
    private const val INDEX_KEY = "cached_keys"
    private const val MAX_ENTRIES = 160
    private val colors = ConcurrentHashMap<String, Int>()

    fun peek(key: String): Color? = colors[key]?.let { Color(it) }

    fun get(context: Context, key: String): Color? {
        peek(key)?.let { return it }
        val storageKey = storageKey(key)
        val preferences = context.applicationContext.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE
        )
        if (!preferences.contains(storageKey)) return null
        return Color(preferences.getInt(storageKey, 0)).also {
            colors[key] = it.toArgb()
        }
    }

    @Synchronized
    fun put(context: Context, key: String, color: Color) {
        colors[key] = color.toArgb()
        val preferences = context.applicationContext.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE
        )
        val storageKey = storageKey(key)
        val keys = preferences.getString(INDEX_KEY, "")
            .orEmpty()
            .lineSequence()
            .filter(String::isNotBlank)
            .filterNot { it == storageKey }
            .toMutableList()
            .apply { add(storageKey) }
        val expired = keys.take((keys.size - MAX_ENTRIES).coerceAtLeast(0))
        val retained = keys.takeLast(MAX_ENTRIES)
        preferences.edit().apply {
            expired.forEach(::remove)
            putInt(storageKey, color.toArgb())
            putString(INDEX_KEY, retained.joinToString("\n"))
        }.apply()
    }

    private fun storageKey(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { byte -> "%02x".format(byte) }
        return "accent_$digest"
    }
}

@Composable
fun rememberArtworkAccent(
    imageUrl: String, enabled: Boolean = true, animate: Boolean = true, posterWidthPx: Int = 320
): Color = rememberArtworkAccentState(imageUrl, enabled, animate, posterWidthPx).value

@Composable
internal fun rememberArtworkAccentState(
    imageUrl: String, enabled: Boolean, animate: Boolean, posterWidthPx: Int = 320
): State<Color> {
    val context = LocalContext.current
    val accent = remember(imageUrl) { mutableStateOf(initialArtworkAccent(imageUrl)) }

    LaunchedEffect(imageUrl, enabled, posterWidthPx) {
        if (!enabled || imageUrl.isBlank()) return@LaunchedEffect
        loadArtworkAccent(context, imageUrl, posterWidthPx)?.let { accent.value = it }
    }

    if (!animate) return accent
    return animateColorAsState(
        targetValue = accent.value,
        animationSpec = tween(durationMillis = 240),
        label = "artwork-accent"
    )
}

internal fun initialArtworkAccent(url: String) = ArtworkAccentCache.peek(url) ?: fallbackArtworkAccent(url)

internal suspend fun loadArtworkAccent(context: Context, imageUrl: String, posterWidthPx: Int = 320): Color? {
    if (imageUrl.isBlank()) return null
    ArtworkAccentCache.peek(imageUrl)?.let { return it }
    withContext(Dispatchers.IO) { ArtworkAccentCache.get(context, imageUrl) }?.let { return it }
    // Reuse the card's on-disk image. The small palette must not replace the display bitmap.
    val request = posterImageRequest(context, imageUrl, posterWidthPx).newBuilder()
        .allowHardware(false)
        .memoryCachePolicy(CachePolicy.DISABLED)
        .size(72, 72)
        .build()
    val result = runCatching { context.imageLoader.execute(request) }.getOrNull()
    val drawable = (result as? SuccessResult)?.drawable ?: return null
    return cacheArtworkAccent(context, imageUrl, drawable.toBitmap())
}

internal suspend fun cacheArtworkAccent(context: Context, url: String, bitmap: Bitmap): Color? {
    val existing = withContext(Dispatchers.IO) { ArtworkAccentCache.get(context, url) }
    if (existing != null) return existing
    val color = withContext(Dispatchers.Default) {
        runCatching { extractArtworkAccent(bitmap) }.getOrNull()
    } ?: return null
    withContext(Dispatchers.IO) { ArtworkAccentCache.put(context, url, color) }
    return color
}

private fun extractArtworkAccent(source: Bitmap): Color? {
    val bitmap = Bitmap.createScaledBitmap(source, 24, 24, true)
    val hueBuckets = Array(24) { FloatArray(5) }
    val hsv = FloatArray(3)

    for (y in 0 until bitmap.height) {
        for (x in 0 until bitmap.width) {
            val pixel = bitmap.getPixel(x, y)
            if (AndroidColor.alpha(pixel) < 160) continue
            AndroidColor.colorToHSV(pixel, hsv)
            val saturation = hsv[1]
            val value = hsv[2]
            if (value < 0.18f || saturation < 0.22f) continue

            val bucket = ((hsv[0] / 15f).toInt()).coerceIn(hueBuckets.indices)
            val weight = saturation.toDouble().pow(1.45).toFloat() * value
            hueBuckets[bucket][0] += AndroidColor.red(pixel) * weight
            hueBuckets[bucket][1] += AndroidColor.green(pixel) * weight
            hueBuckets[bucket][2] += AndroidColor.blue(pixel) * weight
            hueBuckets[bucket][3] += weight
            hueBuckets[bucket][4] += 1f
        }
    }

    if (bitmap !== source) bitmap.recycle()
    val winningBucket = hueBuckets.maxByOrNull { it[3] * (1f + it[4] / 40f) }
        ?.takeIf { it[3] > 0f }
        ?: return null
    val weight = winningBucket[3]
    val color = AndroidColor.rgb(
        (winningBucket[0] / weight).toInt().coerceIn(0, 255),
        (winningBucket[1] / weight).toInt().coerceIn(0, 255),
        (winningBucket[2] / weight).toInt().coerceIn(0, 255)
    )
    AndroidColor.colorToHSV(color, hsv)
    hsv[1] = hsv[1].coerceIn(0.62f, 0.9f)
    hsv[2] = hsv[2].coerceIn(0.82f, 1f)
    return Color(AndroidColor.HSVToColor(hsv))
}

private fun fallbackArtworkAccent(key: String): Color {
    val palette = listOf(
        Color(0xFF6FA8FF),
        Color(0xFF9C82FF),
        Color(0xFFFF65A3),
        Color(0xFFFFB45C),
        Color(0xFF61D89B),
        Color(0xFFE97974)
    )
    return palette[(key.hashCode() and Int.MAX_VALUE) % palette.size]
}
