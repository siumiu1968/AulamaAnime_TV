package com.jing.sakura.compose.screen

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.os.Build
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.annotation.RawRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.jing.sakura.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal const val OPENING_HOME_MOVIE_MS = 5_500
private const val OPENING_PREPARE_DRAW_DELAY_MS = 2_500L

@Composable
internal fun SurfaceOpening(
    active: Boolean, ready: Boolean, onPrepare: (Boolean) -> Unit, done: () -> Unit, onFailure: () -> Unit
) {
    var started by remember { mutableStateOf(false) }
    var drawPrepared by remember { mutableStateOf(false) }
    val prepare by rememberUpdatedState(onPrepare)
    val resources = LocalContext.current.resources
    var still by remember { mutableStateOf<WordmarkTrace?>(null) }
    LaunchedEffect(started) {
        if (started) still = withContext(Dispatchers.Default) {
            AuroraLight.warmUp()
            val bitmap = BitmapFactory.decodeResource(resources, R.drawable.aulama_anime_wordmark)
            bitmap.prepareToDraw()
            WordmarkTrace(bitmap)
        }
    }
    LaunchedEffect(active, started, drawPrepared) {
        if (!active || !started || drawPrepared) return@LaunchedEffect
        delay(OPENING_PREPARE_DRAW_DELAY_MS)
        drawPrepared = true
        prepare(true)
    }
    // The aurora and glide stay on the same video clock until the logo is docked.
    OpeningMovie(active, R.raw.tv_opening_home, onStarted = {
        started = true
        prepare(false)
    }, onFailure = onFailure) { uncovered ->
        var readyLatched by remember { mutableStateOf(false) }
        if (ready) readyLatched = true
        ComposedOpening(active, readyLatched && uncovered, {
            if (!drawPrepared) {
                drawPrepared = true
                prepare(true)
            }
        }, animate = true, initialMillis = DOCK_END, auroraMillis = OPENING_HOME_MOVIE_MS,
            still = still, done = done)
    }
}

/** Keep the last video buffer visible until the matching still has reached the window. */
@Composable
internal fun OpeningMovie(
    active: Boolean, @RawRes movie: Int = R.raw.tv_opening,
    onStarted: () -> Unit = {}, onFailure: () -> Unit, content: @Composable (uncovered: Boolean) -> Unit
) {
    var finished by remember { mutableStateOf(false) }
    var handedOff by remember { mutableStateOf(false) }
    val started by rememberUpdatedState(onStarted)
    val failed by rememberUpdatedState(onFailure)
    if (finished) {
        content(handedOff)
        LaunchedEffect(active) {
            if (!active) return@LaunchedEffect
            withFrameNanos { }
            withFrameNanos { }
            handedOff = true
        }
    } else Box(Modifier.fillMaxSize().background(Ink))
    if (!handedOff) AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            OpeningSurface(context, movie, { started() }, { finished = true }, { failed() })
        },
        update = { it.setActive(active) },
        onReset = null,
        onRelease = { it.close() }
    )
}

/** Silent local H.264. The existing arrival sound is managed by TvAudio. */
private class OpeningSurface(
    context: Context,
    @RawRes private val resource: Int,
    private val onStarted: () -> Unit,
    private val onFinished: () -> Unit,
    private val onFailure: () -> Unit
) : SurfaceView(context), SurfaceHolder.Callback {
    private var player: MediaPlayer? = null
    private var active = false
    private var prepared = false
    private var started = false
    private var finished = false
    private var position = 0
    private val timeout = Runnable { if (active && !finished) fail() }

    init {
        setZOrderOnTop(true)
        isFocusable = false
        holder.addCallback(this)
    }

    fun setActive(value: Boolean) {
        if (active == value || finished) return
        active = value
        removeCallbacks(timeout)
        if (active) {
            // Also bound the wait for a surface on older vendor implementations.
            postDelayed(timeout, 2_000L)
            if (holder.surface.isValid) play()
        } else if (prepared) {
            runCatching { player?.pause() }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (active && !finished) play()
    }

    private fun play() {
        try {
            val existing = player
            if (existing != null) {
                if (prepared) start(existing)
                return
            }
            val movie = MediaPlayer()
            player = movie
            movie.setDisplay(holder)
            checkNotNull(resources.openRawResourceFd(resource)).use { fd ->
                movie.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            movie.setOnPreparedListener {
                if (player !== it || finished) return@setOnPreparedListener
                prepared = true
                if (active) start(it)
            }
            movie.setOnInfoListener { current, what, _ ->
                if (player === current && !finished && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    firstFrame()
                }
                false
            }
            movie.setOnCompletionListener {
                if (player === it && !finished) {
                    firstFrame()
                    finish()
                }
            }
            movie.setOnErrorListener { current, _, _ ->
                if (player === current && !finished) fail()
                true
            }
            movie.prepareAsync()
        } catch (_: Exception) {
            fail()
        }
    }

    private fun start(movie: MediaPlayer) {
        try {
            if (position > 0) {
                if (Build.VERSION.SDK_INT >= 26) movie.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST)
                else movie.seekTo(position)
                position = 0
            }
            movie.start()
            removeCallbacks(timeout)
            postDelayed(timeout, movie.duration.coerceAtLeast(WordmarkTrace.DURATION) + 1_000L)
        } catch (_: IllegalStateException) {
            fail()
        }
    }

    private fun firstFrame() {
        if (started) return
        started = true
        onStarted()
    }

    private fun fail() {
        // A late decoder failure should never send the viewer back to the first stroke.
        if (started) finish() else {
            close()
            onFailure()
        }
    }

    private fun finish() {
        removeCallbacks(timeout)
        finished = true
        onFinished()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (prepared && !finished) position = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)
        releasePlayer()
    }

    private fun releasePlayer() {
        val previous = player
        player = null
        prepared = false
        previous?.release()
    }

    fun close() {
        finished = true
        removeCallbacks(timeout)
        holder.removeCallback(this)
        releasePlayer()
    }
}
