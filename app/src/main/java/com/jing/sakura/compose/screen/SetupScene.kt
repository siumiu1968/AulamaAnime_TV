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
import kotlinx.coroutines.ensureActive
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

// A late frame should not jump over an entire pen stroke. Recover gradually
// on subsequent frames, keeping the visual lag behind the cue below 100 ms.
internal fun openingFrameTime(previous: Float, target: Float, interval: Float): Float {
    val step = minOf(interval * 1.15f, 1000f / 24f)
    return (previous + step).coerceIn(target - 96f, target)
}

// The mascot film and its UI use unadjusted timestamps. Pause both on sleep.
@Composable
internal fun sceneClock(running: Boolean, end: Int, smoothUntilMs: Int = 0): () -> Float {
    val elapsed = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running, end, smoothUntilMs) {
        if (running && elapsed.floatValue < end) {
            val offset = elapsed.floatValue
            val start = withFrameNanos { it }
            var lastFrame = start
            while (elapsed.floatValue < end) {
                withFrameNanos { now ->
                    val target = offset + (now - start) / 1_000_000f
                    val previous = elapsed.floatValue
                    val visible = if (previous < smoothUntilMs) {
                        openingFrameTime(previous, target, (now - lastFrame) / 1_000_000f)
                    } else target
                    elapsed.floatValue = visible.coerceAtMost(end.toFloat())
                    lastFrame = now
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
        val entrance = if (animate) Modifier.graphicsLayer { translationX = size.width * (1f - page()) }
            else Modifier.cardOpening()
        Box(Modifier.fillMaxSize().then(entrance).background(Ink)) {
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

// Compressed, pre-rendered WebP frames in order. Only the current frame and the one
// being decoded are live. Old TVs use the same path, with smaller or static frames.
@Composable
internal fun SceneFilm(
    frames: SetupFilm, @RawRes still: Int?, time: () -> Float,
    height: Float = 1f, top: Float = 0f, moving: Boolean = true,
    idle: SetupFilm? = null, onReady: () -> Unit = {},
    take: Int = 0, onFrame: ((SetupFilm, Int) -> Unit)? = null,
    opacity: () -> Float = { 1f }, centre: () -> Float
) {
    val resources = LocalContext.current.resources
    val ready by rememberUpdatedState(onReady)
    val clock by rememberUpdatedState(time)
    // Keep the displayed pose until the first frame of the next take is decoded.
    val image = remember { mutableStateOf<ImageBitmap?>(null) }
    val active = !moving || interactive()
    LaunchedEffect(frames, take, idle, moving, active) {
        if (!active) return@LaunchedEffect
        val options = BitmapFactory.Options().apply {
            inScaled = false
            inSampleSize = if (TvOptions.constrained) 2 else 1
        }
        if (moving) {
            try {
                // Returning to an idle character need not scan the entire entrance again.
                if (idle == null || clock() < frames.durationMs) withContext(Dispatchers.IO) {
                    ZipInputStream(frames.open(resources.assets).buffered()).use { stream ->
                        var frame = -1
                        snapshotFlow {
                            val index = (clock() * frames.fps / 1000).toInt().coerceIn(0, frames.count - 1)
                            frames.fileIndex(index, take)
                        }.first { target ->
                            while (frame < target) {
                                checkNotNull(stream.nextEntry)
                                frame++
                            }
                            val next = checkNotNull(BitmapFactory.decodeStream(stream, null, options))
                            // A cancelled decode must not paint over the first exit step.
                            ensureActive()
                            image.value = next.asImageBitmap()
                            onFrame?.invoke(frames, frame)
                            frame == frames.fileCount - 1
                        }
                    }
                }
                // Unlock the remote as soon as the entrance is over. Only the short
                // resting gesture loops, and only while the setup screen is awake.
                ready()
                if (idle != null) withContext(Dispatchers.IO) {
                    while (isActive) {
                        ZipInputStream(idle.open(resources.assets).buffered()).use { film ->
                            val start = SystemClock.uptimeMillis()
                            var frame = 0
                            val interval = 1000L / idle.fps
                            while (film.nextEntry != null) {
                                val target = start + frame * 1000L / idle.fps
                                val show = !TvOptions.constrained || frame % 2 == 0
                                frame++
                                if (!show || SystemClock.uptimeMillis() >= target + interval) continue
                                val next = checkNotNull(BitmapFactory.decodeStream(film, null, options))
                                delay(target - SystemClock.uptimeMillis())
                                ensureActive()
                                image.value = next.asImageBitmap()
                                onFrame?.invoke(idle, frame - 1)
                            }
                            check(frame == idle.count)
                            delay(start + idle.durationMs - SystemClock.uptimeMillis())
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
