package com.jing.sakura.compose.screen

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.imageLoader
import coil.size.Precision
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.localizedText
import com.jing.sakura.compose.common.posterImageRequest
import com.jing.sakura.data.AnimeData
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.sin

private const val POSTER_INTERVAL = 4500L
internal data class WelcomeSlide(val item: AnimeData, val image: ImageBitmap, val blend: ImageBitmap, val width: Int)

private suspend fun loadSlide(context: Context, anime: AnimeData): WelcomeSlide? {
    val request = posterImageRequest(context, anime.imageUrl, if (TvOptions.constrained) 720 else 1100, 1580,
        posterAlternates = anime.posterAlternates)
        .newBuilder().allowHardware(false)
        .apply { if (anime.sourceId == EnglishSource.ID) precision(Precision.INEXACT) }
        .build()
    val bitmap = (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap ?: return null
    // Only the English carousel used thumbnails as full-screen art. Skip them before scaling.
    if (anime.sourceId == EnglishSource.ID && (bitmap.width < 500 || bitmap.height < 700)) return null
    return withContext(Dispatchers.Default) {
        val width = (bitmap.width * .725f).toInt().coerceIn(320, 515)
        WelcomeSlide(anime, bitmap.asImageBitmap(), coverBlend(bitmap, IntSize(960, 540), width), width)
    }
}

// Prepare the actual slide, including its colour blend, while setup is still visible.
// Turning the page must not restart a download or spend the first slide's time offscreen.
@Composable
internal fun rememberWelcomeSlide(
    items: List<AnimeData>, active: Boolean, visible: Boolean
): State<WelcomeSlide?> = key(LocalTvLanguage.current == TvLanguage.English) {
    // produceState keeps its previous slide when only the list changes. A language
    // switch must drop the previous catalogue even while new posters are loading.
    val context = LocalContext.current.applicationContext
    val showing by rememberUpdatedState(visible)
    val duration = motion(840)
    produceState<WelcomeSlide?>(null, items, active, duration) {
        if (!active || items.isEmpty()) return@produceState
        suspend fun prepare(item: AnimeData) = try {
            withTimeoutOrNull(8_000) { loadSlide(context, item) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        var misses = 0
        if (value == null) {
            // Let a usable cover appear even if the first request is slow.
            val first = items.take(if (TvOptions.constrained) 1 else 2)
            coroutineScope {
                first.forEach { item ->
                    launch {
                        val slide = prepare(item)
                        if (value == null && slide != null) value = slide
                    }
                }
            }
            if (value == null) misses = first.size
        }
        var next = if (value == null) misses % items.size
            else (items.indexOfFirst { it.imageUrl == value?.item?.imageUrl } + 1) % items.size
        while (isActive) {
            if (misses >= items.size) {
                delay(30_000)
                misses = 0
            }
            val current = value?.item?.imageUrl
            if (current != null) {
                if ((duration == 0 || items.size == 1) && items.any { it.imageUrl == current }) break
                snapshotFlow { showing }.first { it }
            }
            val deadline = if (current == null) 0L else SystemClock.uptimeMillis() + POSTER_INTERVAL
            var available: WelcomeSlide? = null
            while (available == null && misses < items.size) {
                val item = items[next]
                next = (next + 1) % items.size
                if (item.imageUrl != current) available = prepare(item)
                if (available == null) misses++
            }
            if (available == null) continue
            misses = 0
            delay((deadline - SystemClock.uptimeMillis()).coerceAtLeast(0L))
            if (current != null) snapshotFlow { showing }.first { it }
            value = available
        }
    }
}

@Composable
internal fun WelcomeShowcase(current: WelcomeSlide?) {
    val duration = motion(840)
    AnimatedContent(current, modifier = Modifier.fillMaxSize(), transitionSpec = {
        fadeIn(tween(duration)) togetherWith ExitTransition.KeepUntilTransitionsFinished
    }, label = "seasonal art") { slide ->
        if (slide == null) {
            WelcomeAurora(showStars = false)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                LoadingLight(Modifier.padding(end = 188.dp).width(108.dp).height(40.dp))
            }
        } else PosterSlide(slide, duration)
    }
}

@Composable
private fun PosterSlide(slide: WelcomeSlide, duration: Int) {
    val reveal = remember { Animatable(if (duration > 0) 0f else 1f) }
    LaunchedEffect(slide) { reveal.animateTo(1f, tween(duration, easing = LinearEasing)) }
    Box(Modifier.fillMaxSize().background(Ink)) {
        Image(slide.image, null, Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(slide.width.dp),
            alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
        Image(slide.blend, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Canvas(Modifier.fillMaxSize()) {
            val p = reveal.value
            if (p > 0f && p < 1f) {
                val strength = sin(PI.toFloat() * p)
                val radius = size.width * .31f
                val centre = Offset(size.width * (.46f + .64f * p), size.height * (.78f - .54f * p))
                drawCircle(Brush.radialGradient(listOf(Color(0xa384f6ff), Color(0x669577ff),
                    Color(0x47fe9bde), Color.Transparent), centre, radius), radius, centre, strength)
            }
            drawRect(Brush.verticalGradient(.58f to Color.Transparent, .85f to Ink.copy(.62f), 1f to Ink))
        }
        val title = slide.item.englishEntry()?.title ?: slide.item.title
        val layout = welcomeTitleLayout(title)
        FitWelcomeType(1.1f) {
            Text(localizedText(title),
                Modifier.align(Alignment.BottomEnd).padding(end = 50.dp, bottom = 39.dp).widthIn(max = 398.dp)
                    .graphicsLayer {
                        val p = FastOutSlowInEasing.transform(((reveal.value - .22f) / .78f).coerceIn(0f, 1f))
                        translationY = (1f - p) * 16.dp.toPx()
                        alpha = p
                    },
                style = androidx.compose.material3.LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
                color = Color.White, textAlign = TextAlign.End, fontWeight = FontWeight.Black,
                fontSize = layout.fontSizeSp.sp, maxLines = layout.maxLines, lineHeight = layout.lineHeightSp.sp)
        }
    }
}

@Composable
internal fun LoadingLight(modifier: Modifier) {
    val moving = interactive() && motion() > 0
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(moving) {
        if (moving) pulse.animateTo(1f, infiniteRepeatable(tween(1540, easing = LinearEasing)))
    }
    Canvas(modifier) {
        val step = size.width * .18f
        repeat(3) { i ->
            val wave = if (moving) .5f + .5f * sin((pulse.value * 2f - .37f * i) * PI.toFloat()) else .5f
            val at = Offset(center.x + (i - 1) * step, center.y + (1f - wave) * 6.dp.toPx())
            val tint = when (i) { 0 -> Color(0xff83ecff); 1 -> Color(0xffc2b0ff); else -> Color(0xffffa7d1) }
            val r = 15.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(tint.copy(.32f), Color.Transparent), at, r), r, at, wave)
            drawCircle(tint, (2.4f + 1.75f * wave).dp.toPx(), at, .45f + .55f * wave)
        }
    }
}
