package com.jing.sakura.compose.screen

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

private const val CLIMB_START = 4950
private const val CLIMB_MS = 2800
private const val EXIT_MS = 11700
internal val WALK_MS = EXIT_MS + SetupFilm.Peek.durationMs

@Composable
internal fun HomeTraveller(playing: Boolean, expansion: () -> Float) {
    val moving = motion() > 0
    val time = sceneClock(playing && moving, SetupFilm.Peek.durationMs)
    // The 896 px film has a transparent margin above the ears and below the shoes.
    // At rest, the visible figure runs from just under the wordmark to the screen edge.
    val filmHeight = .974f
    Box(Modifier.fillMaxHeight().aspectRatio(.5f, matchHeightConstraintsFirst = true)
        .graphicsLayer {
            scaleX = -1f
            translationX = size.width * (expansion() - 1f)
            alpha = expansion()
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }.drawWithCache {
            // Shade the light coat only where the synopsis crosses it.
            val shade = Brush.radialGradient(
                0f to Ink.copy(.63f), .52f to Ink.copy(.42f), 1f to Color.Transparent,
                center = Offset(size.width * .72f, size.height * .47f), radius = size.height * .23f
            )
            onDrawWithContent {
                drawContent()
                drawRect(shade)
            }
        }) {
        SceneFilm(SetupFilm.Peek, R.raw.tv_peek_rest, time, height = filmHeight, top = .047f,
            moving = moving, idle = SetupFilm.PeekIdle, playing = playing,
            // Anchor the source to the right edge before reflecting it.
            centre = { 960f - 480f * filmHeight })
    }
}

@Composable
internal fun WelcomeTraveller(greeting: Rect, title: Rect, moving: Boolean, time: () -> Float,
                              onReady: () -> Unit, reveal: () -> Float) {
    val exited by remember(time) { derivedStateOf { time() >= EXIT_MS } }
    if (!moving || exited) {
        if (moving) SetupVoice("wave", EXIT_MS + 550, time)
        SceneFilm(SetupFilm.Peek, R.raw.tv_peek_rest, { time() - EXIT_MS },
            moving = moving, idle = SetupFilm.PeekIdle, onReady = onReady, centre = { 825f })
    } else if (!title.isEmpty && !greeting.isEmpty) {
        // The small frames are released after the jump. The film only runs once.
        val resources = LocalContext.current.resources
        val frames by produceState<ImageBitmap?>(null, resources) {
            value = withContext(Dispatchers.IO) {
                val options = BitmapFactory.Options().apply {
                    inScaled = false
                    inSampleSize = if (TvOptions.constrained) 2 else 1
                }
                BitmapFactory.decodeResource(resources, R.raw.tv_traveller, options)?.asImageBitmap()
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val film = frames ?: return@Canvas
            if (reveal() > 0f) walkToGreeting(film, greeting, title, reveal(), time())
        }
    }
}

// Film strip in reading order: walk, climb, wave, jump, two turns and a knee bend.
private fun DrawScope.walkToGreeting(film: ImageBitmap, greeting: Rect, title: Rect, opacity: Float, t: Float) {
    val cell = IntSize(film.width / 12, film.height / 9)
    val floor = size.height - 55.dp.toPx()
    val base = title.left + 38.dp.toPx()
    val ledge = title.top + 11.dp.toPx()
    val edge = (title.right + 35.dp.toPx()).coerceAtMost(size.width - 460.dp.toPx())
    val summit = greeting.top + 8.dp.toPx()
    val perch = greeting.right - 13.dp.toPx()
    val step = greeting.right + 56.dp.toPx()
    val landing = title.right - 29.dp.toPx()
    val pitch = (floor - ledge) / 10
    val rail = edge - 13.dp.toPx()
    val ladder = smooth(t, 2950, 850) * (1 - smooth(t, 8390, 520))
    if (ladder > 0f) {
        val half = 16.dp.toPx()
        val top = floor - (floor - ledge + 13.dp.toPx()) * ladder
        for (sign in -1..1 step 2) {
            val side = half * sign
            drawLine(Color(0xff9fd9f8).copy(alpha = .76f * ladder),
                Offset(rail + side, floor), Offset(rail + side, top), 3.dp.toPx(), StrokeCap.Round)
        }
        for (i in 1..10) {
            val y = floor - pitch * i
            if (y > top) drawLine(Color(0xffffdc95).copy(alpha = ladder),
                Offset(rail - half, y), Offset(rail + half, y), 2.6.dp.toPx(), StrokeCap.Round)
        }
    }

    var x = base
    var y = floor
    val frame: Int
    var left = false
    fun walk(start: Int, length: Int, cycles: Int, from: Float, to: Float): Int {
        val f = progress(t, start, length)
        x = from + (to - from) * f
        left = from > to
        return (f * cycles * 24).toInt() % 24
    }
    fun jump(start: Int, length: Int, from: Float, to: Float, bottom: Float, top: Float, lift: Float): Int {
        val f = progress(t, start, length)
        left = from > to
        x = from + (to - from) * f
        y = bottom + (top - bottom) * f - 4 * lift * f * (1f - f)
        return 72 + (f * 7).roundToInt()
    }
    fun bend(at: Float, bottom: Float, start: Int, length: Int, reverse: Boolean = false): Int {
        x = at
        y = bottom
        left = bottom == ledge
        val f = smooth(t, start, length)
        return 96 + ((if (reverse) 1f - f else f) * 11f).roundToInt()
    }
    frame = when {
        t < 930 -> 48 + (progress(t, 0, 930) * 24).toInt()
        t < 1170 -> 80 + ((t - 930) / 30).toInt()
        t < 4230 -> walk(1170, 3060, 4, base, edge)
        t < 4710 -> {
            x = edge
            left = t >= 4470
            if (left) 80 + ((t - 4470) / 30).toInt() else 87 - ((t - 4230) / 30).toInt()
        }
        t < CLIMB_START -> { x = edge; left = true; 88 + ((t - 4710) / 30).toInt() }
        t < CLIMB_START + CLIMB_MS -> {
            left = true
            x = edge
            val rungs = progress(t, CLIMB_START, CLIMB_MS) * 8
            // Ease the centre of mass at each footfall, keeping a half stride per rung.
            y = floor - pitch * (rungs - .11f * sin(2f * PI.toFloat() * rungs))
            24 + (rungs * 12).toInt() % 24
        }
        t < 8250 -> jump(7750, 500, edge, landing, ledge + 2 * pitch, ledge, 26.dp.toPx())
        t < 8350 -> bend(landing, ledge, 8250, 100)
        t < 8480 -> bend(landing, ledge, 8350, 130, true)
        t < 9870 -> { y = ledge; walk(8480, 1390, 2, landing, step) }
        t < 10030 -> bend(step, ledge, 9870, 160)
        t < 10560 -> jump(10030, 530, step, perch, ledge, summit, 27.dp.toPx())
        t < 10800 -> {
            x = perch; y = summit; left = true
            87 - ((t - 10560) / 30).toInt()
        }
        t < 11040 -> { x = perch; y = summit; 80 + ((t - 10800) / 30).toInt() }
        t < 11250 -> bend(perch, summit, 11040, 210)
        else -> jump(11250, 450, perch, perch + 103.dp.toPx(), summit, -10.dp.toPx(), 38.dp.toPx())
    }
    val height = 144.dp.toPx()
    val width = height * cell.width / cell.height
    if (t < CLIMB_START || t in 8250f..10030f || t in 10560f..11250f) {
        val shade = Offset(x + 5.dp.toPx(), y - 1.dp.toPx())
        val r = width * .43f
        scale(1f, .117f, shade) {
            drawCircle(Brush.radialGradient(listOf(Color(0xd8000006), Color(0x67050510), Color.Transparent),
                center = shade, radius = r), r, shade, alpha = opacity)
        }
    }
    scale(if (left) -1f else 1f, 1f, Offset(x, y)) {
        drawImage(film, IntOffset(frame % 12 * cell.width, frame / 12 * cell.height), cell,
            IntOffset((x - width / 2).roundToInt(), (y - height * .956f).roundToInt()),
            IntSize(width.roundToInt(), height.roundToInt()), alpha = opacity, filterQuality = FilterQuality.Medium)
    }
}
