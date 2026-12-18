package com.jing.sakura.compose.screen

import android.content.Context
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
import androidx.compose.ui.viewinterop.AndroidView
import com.jing.sakura.R

// 1 ms past the 2.683 s keyframe in tv_opening_home.mp4: logo is fully drawn in the
// centre and stationary for ~116 ms before DOCK_START (2.800 s) begins the move.
internal const val OPENING_CENTER_HOLD_MS = WordmarkTrace.DURATION + 4

@Composable
internal fun SurfaceOpening(
    active: Boolean, ready: Boolean, onPrepare: (Boolean) -> Unit, done: () -> Unit, onFailure: () -> Unit
) {
    var held by remember { mutableStateOf(false) }
    var holdReleased by remember { mutableStateOf(false) }
    if (held && ready) holdReleased = true
    val canProceed = ready || holdReleased
    // Pause the home cut on the centred logo while Home draws underneath, then resume
    // the hardware-decoded glide to the top-left so it reveals without stalling there.
    OpeningMovie(
        active = active,
        movie = R.raw.tv_opening_home,
        holdAtMs = OPENING_CENTER_HOLD_MS,
        releaseHold = canProceed,
        onStarted = { onPrepare(false) },
        onHold = {
            held = true
            onPrepare(true)
        },
        onFailure = onFailure
    ) {
        ComposedOpening(active, canProceed, { onPrepare(true) }, animate = true,
            initialMillis = DOCK_END, done = done)
    }
}

/** Keep the last video buffer visible until the matching still has reached the window. */
@Composable
internal fun OpeningMovie(
    active: Boolean, @RawRes movie: Int = R.raw.tv_opening,
    holdAtMs: Int? = null, releaseHold: Boolean = true,
    onStarted: () -> Unit = {}, onHold: () -> Unit = {},
    onFailure: () -> Unit, content: @Composable () -> Unit
) {
    var finished by remember { mutableStateOf(false) }
    var handedOff by remember { mutableStateOf(false) }
    val started by rememberUpdatedState(onStarted)
    val held by rememberUpdatedState(onHold)
    val failed by rememberUpdatedState(onFailure)
    if (finished) {
        content()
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
            OpeningSurface(context, movie, holdAtMs, { started() }, { held() }, { finished = true }, { failed() })
        },
        update = {
            it.setReleaseHold(releaseHold)
            it.setActive(active)
        },
        onReset = null,
        onRelease = { it.close() }
    )
}

/** Silent local H.264. The existing arrival sound is managed by TvAudio. */
private class OpeningSurface(
    context: Context,
    @RawRes private val resource: Int,
    private val holdAtMs: Int?,
    private val onStarted: () -> Unit,
    private val onHold: () -> Unit,
    private val onFinished: () -> Unit,
    private val onFailure: () -> Unit
) : SurfaceView(context), SurfaceHolder.Callback {
    private var player: MediaPlayer? = null
    private var active = false
    private var prepared = false
    private var started = false
    private var finished = false
    private var position = 0
    private var releaseHold = holdAtMs == null
    private var holdReached = false
    private var holding = false
    private val timeout = Runnable { if (active && !finished && !holding) fail() }
    private val holdCheck = Runnable { checkHold() }

    init {
        setZOrderOnTop(true)
        isFocusable = false
        holder.addCallback(this)
    }

    fun setReleaseHold(value: Boolean) {
        if (releaseHold == value) return
        releaseHold = value
        if (value && holding && active && prepared && !finished) {
            val movie = player ?: return
            holding = false
            try {
                movie.start()
                armTimeout(movie)
            } catch (_: IllegalStateException) {
                fail()
            }
        }
    }

    fun setActive(value: Boolean) {
        if (active == value || finished) return
        active = value
        removeCallbacks(timeout)
        removeCallbacks(holdCheck)
        if (active) {
            if (holding && !releaseHold) {
                if (holder.surface.isValid && player == null) play()
                return
            }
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
            val target = holdAtMs
            if (target != null && !releaseHold && (holding || (!holdReached && position >= target))) {
                if (Build.VERSION.SDK_INT >= 26) movie.seekTo(target.toLong(), MediaPlayer.SEEK_PREVIOUS_SYNC)
                else movie.seekTo(target)
                position = 0
                holding = true
                removeCallbacks(timeout)
                removeCallbacks(holdCheck)
                if (!holdReached) {
                    holdReached = true
                    onHold()
                }
                return
            }
            if (position > 0) {
                if (Build.VERSION.SDK_INT >= 26) movie.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST)
                else movie.seekTo(position)
                position = 0
            }
            holding = false
            movie.start()
            armTimeout(movie)
            scheduleHoldCheck(movie)
        } catch (_: IllegalStateException) {
            fail()
        }
    }

    private fun armTimeout(movie: MediaPlayer) {
        removeCallbacks(timeout)
        val remaining = (movie.duration.coerceAtLeast(WordmarkTrace.DURATION) -
            runCatching { movie.currentPosition }.getOrDefault(0)).coerceAtLeast(500)
        postDelayed(timeout, remaining + 1_500L)
    }

    private fun checkHold() {
        val movie = player ?: return
        scheduleHoldCheck(movie)
    }

    private fun scheduleHoldCheck(movie: MediaPlayer) {
        removeCallbacks(holdCheck)
        val target = holdAtMs ?: return
        if (holdReached || releaseHold || finished || !active || !prepared || holding) return
        val current = runCatching { movie.currentPosition }.getOrDefault(0)
        if (current >= target) {
            firstFrame()
            if (current > target + 40 && Build.VERSION.SDK_INT >= 26) {
                // Snap back to the centred 2.683 s keyframe if a slow frame overshot toward DOCK_START.
                runCatching { movie.seekTo(target.toLong(), MediaPlayer.SEEK_PREVIOUS_SYNC) }
            }
            holdReached = true
            holding = true
            removeCallbacks(timeout)
            runCatching { movie.pause() }
            onHold()
            return
        }
        val gap = target - current
        postDelayed(holdCheck, if (gap > 80) (gap - 60).toLong() else 16L)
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
        removeCallbacks(holdCheck)
        finished = true
        holding = false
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
        holding = false
        removeCallbacks(timeout)
        removeCallbacks(holdCheck)
        holder.removeCallback(this)
        releasePlayer()
    }
}
