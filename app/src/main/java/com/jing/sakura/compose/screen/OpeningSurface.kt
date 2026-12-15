package com.jing.sakura.compose.screen

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.os.HandlerThread
import android.os.Process
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import com.jing.sakura.R

@RequiresApi(26)
@Composable
internal fun SurfaceOpening(
    active: Boolean, ready: Boolean, onPrepare: (Boolean) -> Unit, done: () -> Unit, onFailure: () -> Unit
) {
    val density = LocalDensity.current.density
    val prepare by rememberUpdatedState(onPrepare)
    val finish by rememberUpdatedState(done)
    val fallback by rememberUpdatedState(onFailure)
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { OpeningSurface(it, density, { paint -> prepare(paint) }, { finish() }, { fallback() }) },
        update = {
            it.ready = ready
            it.visibility = if (active) View.VISIBLE else View.INVISIBLE
        }
    )
}

/**
 * The first catalogue layout can occupy the UI thread for much of a second on TV boxes.
 * A separate surface keeps the original vector trace, light and docking on display vsync
 * while Compose builds the destination. It exists only during a returning launch.
 */
@RequiresApi(26)
private class OpeningSurface(
    context: Context,
    private val density: Float,
    private val prepare: (draw: Boolean) -> Unit,
    private val finish: () -> Unit,
    private val fallback: () -> Unit
) : SurfaceView(context), SurfaceHolder.Callback {
    @Volatile var ready = false
    private val drawing = Any()
    private var renderer: Renderer? = null
    private val light by lazy { AuroraLight() }
    private val trace by lazy {
        WordmarkTrace(BitmapFactory.decodeResource(resources, R.drawable.aulama_anime_wordmark))
    }
    private var lightTime = 0f
    private var time = 0f

    init {
        setZOrderOnTop(true)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val worker = Renderer(holder.surface)
        renderer = worker
        worker.start()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // Finish the outstanding canvas before Android takes the surface away.
        synchronized(drawing) {
            renderer?.quitSafely()
            renderer = null
        }
    }

    private inner class Renderer(private val output: Surface) :
        HandlerThread("TV opening", Process.THREAD_PRIORITY_DISPLAY), Choreographer.FrameCallback {
        private var last = 0L
        private var target = time

        private var revealed = false

        override fun onLooperPrepared() {
            try {
                // Decode and upload before measuring the first stroke interval.
                trace.prepare()
                light.prepare()
                Choreographer.getInstance().postFrameCallback(this)
            } catch (_: RuntimeException) {
                notifyUi(fallback)
            }
        }

        private fun notifyUi(action: () -> Unit) {
            post { if (renderer === this) action() }
        }

        override fun doFrame(frameTimeNanos: Long) {
            try {
                val first = last == 0L
                val delta = if (first) 0f else (frameTimeNanos - last) / 1_000_000f
                last = frameTimeNanos
                synchronized(drawing) {
                    if (renderer !== this) return
                    val canDock = ready || target > DOCK_START
                    val end = if (canDock) OPENING_END else DOCK_START
                    target = (target + delta).coerceAtMost(end.toFloat())
                    time = openingFrameTime(time, target, delta)
                    lightTime = (lightTime + delta) % AURORA_PERIOD_MS
                    val canvas = output.lockHardwareCanvas()
                    try {
                        paintFrame(canvas)
                    } finally {
                        output.unlockCanvasAndPost(canvas)
                    }
                }
                if (first) notifyUi { prepare(false) }
                if (!revealed && time >= WordmarkTrace.DURATION) {
                    revealed = true
                    notifyUi { prepare(true) }
                }
                if (time >= OPENING_END) notifyUi(finish)
                else Choreographer.getInstance().postFrameCallback(this)
            } catch (_: RuntimeException) {
                // Some older vendor drivers reject translucent hardware canvases.
                notifyUi(fallback)
            }
        }
    }

    private fun paintFrame(canvas: Canvas) {
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        val alpha = (openingLightAlpha(time) * 255).toInt()
        if (alpha < 255) canvas.drawColor(0, PorterDuff.Mode.CLEAR)
        if (alpha > 0) {
            if (alpha < 255) canvas.saveLayerAlpha(0f, 0f, width, height, alpha)
            canvas.drawColor(Ink.toArgb())
            light.draw(canvas, width, height, lightTime / AURORA_PERIOD_MS)
            if (alpha < 255) canvas.restore()
        }
        trace.drawOpening(canvas, time, density, width, height, home = true)
    }
}
