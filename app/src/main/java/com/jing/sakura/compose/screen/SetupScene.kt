package com.jing.sakura.compose.screen

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.annotation.RawRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.home.SupportAudience
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal fun smooth(time: Float, start: Int, duration: Int): Float {
    val p = progress(time, start, duration)
    return p * p * (3f - 2f * p)
}

internal const val PAGE_STOP = 2967
private const val REENTER = PAGE_STOP + 350
private const val END = REENTER + 6000

// Use one clock for both the transparent frames and the UI. Skip missed frames without
// accumulating delay, and suspend the clock when the TV loses foreground or sleeps.
@Composable
internal fun sceneClock(running: Boolean, end: Int): () -> Float {
    val elapsed = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running, end) {
        if (running && elapsed.floatValue < end) {
            val offset = elapsed.floatValue
            val start = withFrameNanos { it }
            while (elapsed.floatValue < end) {
                elapsed.floatValue = withFrameNanos {
                    (offset + (it - start) / 1_000_000f).coerceAtMost(end.toFloat())
                }
            }
        }
    }
    return remember { { elapsed.floatValue } }
}

@Composable
internal fun SetupScene(
    choosing: Boolean,
    time: () -> Float,
    audience: SupportAudience,
    onDismiss: () -> Unit,
    animatePull: Boolean,
    language: @Composable () -> Unit
) {
    // Remove this clock on Back. A new confirmation starts its own pull from frame zero.
    val animate = animatePull && !choosing
    val clock = if (animate) sceneClock(interactive(), END) else { { END.toFloat() } }
    val movingPage by remember(clock) { derivedStateOf { clock() < PAGE_STOP } }
    val reenter by remember(clock) { derivedStateOf { clock() >= REENTER } }
    val page = { if (movingPage) smooth(clock(), 567, 2400) else 1f }
    if (choosing || movingPage) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (choosing) 1f else 1f - page() * .76f }) {
            WelcomeAurora(time, showStars = false)
            language()
        }
    }
    if (!choosing) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = size.width * (1f - page()) }.background(Ink)) {
            WelcomeAurora(showStars = true)
            if (movingPage) {
                Box(Modifier.width(2.dp).fillMaxHeight().background(
                    Brush.verticalGradient(listOf(Color.Transparent, Gold, Color.Transparent))))
            }
            if (reenter) {
                val guideTime = { if (animate) clock() - REENTER else 6000f }
                SceneFilm(SetupFilm.Guide, R.raw.tv_guide_rest, guideTime,
                    height = .72f, top = .15f, moving = animate, idle = SetupFilm.GuideIdle,
                    // Keep the light coat behind the copy until she clears the left column.
                    opacity = { .35f + .65f * smooth(guideTime(), 1480, 710) }, centre = {
                        val p = (guideTime() * 24f / 58000f).coerceIn(0f, 1f)
                        457f - 625f * (1f - p).pow(1.38f)
                    })
            }
            FitWelcomeType(1f) {
                StarSupportScreen(audience, onDismiss = { if (!movingPage) onDismiss() })
            }
        }
        if (animate) {
            SetupVoice("pull", 540, clock)
            SetupVoice("point", REENTER + 2650, clock)
        }
        if (movingPage) {
            // Start from exactly the pose and position used for the language selection.
            SceneFilm(SetupFilm.Pull, null, clock, centre = {
                val t = clock()
                val grip = progress(t, 567, 2400)
                val hand = 135f - 11f * smooth(t, 0, 500) - 25f * sin(PI.toFloat() * grip)
                (1f - page()) * 960f - hand - 44f * smooth(t, 2780, 185)
            })
        }
    }
}

internal enum class SetupFilm(val path: String, val count: Int, val fps: Int) {
    Peek("setup/tv_peek_frames.zip", 90, 30),
    Pull("setup/tv_pull_frames.zip", 90, 30),
    Guide("setup/tv_guide_frames.zip", 144, 24),
    PeekIdle("setup/tv_peek_idle_frames.zip", 120, 20),
    GuideIdle("setup/tv_guide_idle_frames.zip", 120, 20)
}

// Compressed, pre-rendered WebP frames in order. Only the current frame and the one
// being decoded are live. Old TVs use the same path, with smaller or static frames.
@Composable
internal fun SceneFilm(
    frames: SetupFilm, @RawRes still: Int?, time: () -> Float,
    height: Float = 1f, top: Float = 0f, moving: Boolean = true,
    idle: SetupFilm? = null, onReady: () -> Unit = {},
    opacity: () -> Float = { 1f }, centre: () -> Float
) {
    val resources = LocalContext.current.resources
    val ready by rememberUpdatedState(onReady)
    val clock by rememberUpdatedState(time)
    val image = remember(frames) { mutableStateOf<ImageBitmap?>(null) }
    val active = interactive()
    LaunchedEffect(frames, idle, moving, active) {
        if (!active && moving) return@LaunchedEffect
        val options = BitmapFactory.Options().apply {
            inScaled = false
            inSampleSize = if (TvOptions.constrained) 2 else 1
        }
        if (moving) {
            try {
                withContext(Dispatchers.IO) {
                    ZipInputStream(resources.assets.open(frames.path).buffered()).use { stream ->
                        var frame = -1
                        val last = frames.count - 1
                        snapshotFlow { (clock() * frames.fps / 1000).toInt().coerceIn(0, last) }.first { target ->
                            while (frame < target) {
                                checkNotNull(stream.nextEntry)
                                frame++
                            }
                            image.value = checkNotNull(BitmapFactory.decodeStream(stream, null, options)).asImageBitmap()
                            frame == last
                        }
                    }
                }
                // Unlock the remote as soon as the entrance is over. Only the short
                // resting gesture loops, and only while the setup screen is awake.
                ready()
                if (idle != null) withContext(Dispatchers.IO) {
                    while (isActive) {
                        ZipInputStream(resources.assets.open(idle.path).buffered()).use { film ->
                            val start = SystemClock.uptimeMillis()
                            var frame = 0
                            val interval = 1000L / idle.fps
                            while (film.nextEntry != null) {
                                val target = start + frame * interval
                                val show = options.inSampleSize == 1 || frame % 2 == 0
                                frame++
                                if (!show || SystemClock.uptimeMillis() >= target + interval) continue
                                val next = checkNotNull(BitmapFactory.decodeStream(film, null, options))
                                delay(target - SystemClock.uptimeMillis())
                                image.value = next.asImageBitmap()
                            }
                            check(frame == idle.count)
                            delay(start + frame * interval - SystemClock.uptimeMillis())
                        }
                    }
                }
                return@LaunchedEffect
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A failed decoder must not lock the first-run remote.
            }
        }
        if (still != null) image.value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeResource(resources, still, options)?.asImageBitmap()
        }
        ready()
    }
    Canvas(Modifier.fillMaxSize()) {
        val current = image.value ?: return@Canvas
        val h = size.height * height
        val w = h * current.width / current.height
        drawImage(current, dstOffset = IntOffset((size.width * centre() / 960f - w / 2).roundToInt(),
            (size.height * top).roundToInt()), dstSize = IntSize(w.roundToInt(), h.roundToInt()),
            alpha = opacity(), filterQuality = FilterQuality.Low)
    }
}
