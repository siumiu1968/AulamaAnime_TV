package com.jing.sakura.compose.screen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import coil.imageLoader
import coil.size.Precision
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.posterImageRequest
import com.jing.sakura.data.AnimeData
import com.jing.sakura.home.homeRowShouldLoop
import com.jing.sakura.http.posterBackups
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

internal class CoverFrame(val url: String, val image: ImageBitmap, val blend: ImageBitmap, val width: Dp)

internal fun List<AnimeData>.nearbyCovers(item: AnimeData, loop: Boolean = homeRowShouldLoop(size)): List<String> {
    val index = indexOfFirst { it === item }.takeIf { it >= 0 }
        ?: indexOfFirst { it.id == item.id && it.sourceId == item.sourceId }
    if (index < 0) return emptyList()
    return listOfNotNull(item.imageUrl, getOrNull(if (loop && index == lastIndex) 0 else index + 1)?.imageUrl,
        getOrNull(if (loop && index == 0) lastIndex else index - 1)?.imageUrl).distinct()
}

// Jobs belong to the visible page, not to one selection. Moving onto a neighbour
// reuses its in-flight decode and its blend. Leaving the row cancels unused work.
private suspend fun coverBitmap(
    context: Context, image: String, constrained: Boolean, alternatives: List<String>? = null
): Bitmap? {
    val request = posterImageRequest(context, image, if (constrained) 720 else 1100, 1580,
        posterAlternates = alternatives)
        // This request is a size limit. Upsampling here would make a small source look
        // full-size to the layout and cause a second resize when the TV draws it.
        .newBuilder().precision(Precision.INEXACT).allowHardware(false).build()
    return (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
}

// Share the hero request and palette. Coil retains the bitmap only within its normal memory budget.
internal suspend fun prefetchFinaleArt(context: Context, url: String) {
    val bitmap = coverBitmap(context, url, TvOptions.constrained) ?: return
    bitmap.prepareToDraw()
    com.jing.sakura.compose.common.cacheArtworkAccent(context, url, bitmap)
}

@Composable
internal fun rememberCoverFrame(
    url: String, nearby: List<String>, viewport: IntSize, active: Boolean, posterAlternates: List<String>? = null
): State<CoverFrame?> {
    val context = LocalContext.current.applicationContext
    val density = LocalDensity.current
    val constrained = TvOptions.constrained
    val selection by rememberUpdatedState(Triple(url, nearby, posterAlternates))
    val displayed = remember(viewport, density) { mutableStateOf<CoverFrame?>(null) }
    LaunchedEffect(active, viewport, density, context, constrained) {
        if (!active || viewport.width <= 0 || viewport.height <= 0) return@LaunchedEffect
        val jobs = mutableMapOf<String, Deferred<CoverFrame?>>()
        suspend fun decode(image: String, sources: List<String>? = null) = withContext(Dispatchers.Default) {
            try {
                val bitmap = coverBitmap(context, sources?.firstOrNull() ?: image, constrained, sources?.drop(1))
                    ?: return@withContext null
                ensureActive()
                val width = coverDisplayWidth(bitmap.width, bitmap.height)
                val blend = coverBlend(bitmap, viewport, with(density) { width.roundToPx() })
                bitmap.prepareToDraw()
                blend.prepareToDraw()
                CoverFrame(image, bitmap.asImageBitmap(), blend, width)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
        fun prepare(image: String) = async { decode(image) }
        snapshotFlow { selection }.collectLatest { (current, candidates, backups) ->
            val keep = (listOf(current) + candidates).filter(String::isNotBlank).distinct().take(if (constrained) 2 else 3)
            for (old in jobs.keys - keep.toSet()) jobs.remove(old)?.cancel()
            if (current.isBlank()) {
                displayed.value = null
                return@collectLatest
            }
            val next = jobs.getOrPut(current) { prepare(current) }
            // Start the actual focus immediately, even while the home title settles.
            val focus = candidates.firstOrNull()
            if (focus != null && focus in keep) jobs.getOrPut(focus) { prepare(focus) }
            // Share in-flight primary decodes with neighbours, but never reuse a different
            // edition's fallback. Moving away cancels this selection's retry.
            val frame = next.await() ?: posterBackups(current, backups.orEmpty())?.let { decode(current, it) }
            ensureActive()
            if (selection.first == current && selection.third == backups) displayed.value = frame
            if (frame == null) jobs.remove(current)
            delay(80)
            for (image in keep) if (image != current) jobs.getOrPut(image) { prepare(image) }
        }
    }
    return displayed
}

/** Size at the 1920 × 1080 reference viewport. Preserve the crop needed to fill
 * the height, but avoid an extra horizontal zoom on small portrait artwork. */
internal fun coverDisplayWidth(width: Int, height: Int): Dp {
    val heightScale = 1080f / height.coerceAtLeast(1)
    return (width * maxOf(1f, heightScale) / 2f).dp.coerceIn(320.dp, 532.dp)
}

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
            // Both texels straddling the raw poster edge must be opaque when scaled.
            val mask = ((x-edge-viewport.width.toFloat()/cols)/(width*.29f)).coerceIn(0f,1f)
            val opacity = (1f-mask)*(1f-mask)*(1f+1.15f*mask)
            val mix = .37f * u * u * u
            fun channel(sum: Int, base: Int) = (base + (sum/64f - base)*mix).roundToInt()
            pixels[band*cols+col] = Color.argb((255*opacity).roundToInt(), channel(red,9), channel(green,9), channel(blue,13))
        }
    }
    return Bitmap.createBitmap(pixels, cols, bands, Bitmap.Config.ARGB_8888).asImageBitmap()
}
