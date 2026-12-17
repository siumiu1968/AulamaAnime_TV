package com.jing.sakura.player.sr

import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import androidx.annotation.RequiresApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.jing.sakura.player.Tv4kMode

internal class StreamerRequest(
    val surface: Surface,
    val mode: Tv4kMode,
    private val result: (Tv4kMode) -> Unit
) {
    @Volatile var cancelled = false
    fun report(actual: Tv4kMode) {
        if (!cancelled) result(actual)
    }
}

/** The holder and UI callbacks stay on the main thread. Renderer messages are ordered
 * with Media3's own seek, format, surface and playback commands. */
@RequiresApi(34)
@UnstableApi
internal class StreamerPlayback(
    private val player: ExoPlayer,
    private val holder: SurfaceHolder,
    val requestedMode: Tv4kMode,
    private val onMode: (Tv4kMode) -> Unit
) : SurfaceHolder.Callback {
    private val main = Handler(Looper.getMainLooper())
    private val renderer = (0 until player.rendererCount).map { player.getRenderer(it) }
        .filterIsInstance<StreamerRenderer>().firstOrNull()
    private var request: StreamerRequest? = null
    private var closed = false
    private var attached = false
    private var started = false
    private val timeout = object : Runnable {
        override fun run() {
            if (closed || started) return
            // A paused or buffering player may not have submitted a picture yet.
            if (request != null && !player.isPlaying) main.postDelayed(this, 10_000)
            else onMode(Tv4kMode.OFF)
        }
    }

    fun start() {
        if (closed || attached) return
        if (renderer == null || holder.surface?.isValid != true) {
            main.post { if (!closed) onMode(Tv4kMode.OFF) }
            return
        }
        attached = true
        holder.addCallback(this)
        holder.setFixedSize(3840, 2160)
        main.postDelayed(timeout, 10_000)
        val size = holder.surfaceFrame ?: return
        if (size.width() == 3840 && size.height() == 2160) attach()
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (closed) return
        if (width == 3840 && height == 2160) attach()
        else if (request != null) onMode(Tv4kMode.OFF)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!closed) onMode(Tv4kMode.OFF)
    }

    private fun attach() {
        if (closed || request != null) return
        val surface = holder.surface?.takeIf { it.isValid } ?: return
        val next = StreamerRequest(surface, requestedMode) { actual ->
            main.post {
                if (!closed) {
                    started = true
                    main.removeCallbacks(timeout)
                    onMode(actual)
                }
            }
        }
        request = next
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, 10_000)
        player.createMessage(checkNotNull(renderer)).setType(StreamerRenderer.SET_FILTER).setPayload(next).send()
    }

    fun close() {
        if (closed) return
        closed = true
        main.removeCallbacks(timeout)
        if (!attached) return
        holder.removeCallback(this)
        request?.let {
            it.cancelled = true
            player.createMessage(checkNotNull(renderer)).setType(StreamerRenderer.SET_FILTER).send()
        }
        holder.setSizeFromLayout()
    }
}
