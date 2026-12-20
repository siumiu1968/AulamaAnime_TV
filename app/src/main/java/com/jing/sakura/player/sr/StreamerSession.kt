package com.jing.sakura.player.sr

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.RequiresApi
import com.jing.sakura.player.Tv4kMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One decoder-to-window bridge. Media3 remains the only owner of the stream and audio clock. */
@RequiresApi(34)
internal class StreamerSession(
    private val context: Context,
    val request: StreamerRequest,
    private val initialPeriodNs: Long,
    val sourceWidth: Int = 1920,
    val sourceHeight: Int = 1080,
    private val pixelAspect: Float = 1f
) {
    private val texture = SurfaceTexture(false).apply { setDefaultBufferSize(sourceWidth, sourceHeight) }
    val input = Surface(texture)
    private val frames = StreamerFrames()
    private val worker = HandlerThread("Anime-4K")
    private val window = StreamerWindow()
    private val budget = StreamerBudget(request.mode)
    private val power = context.getSystemService(PowerManager::class.java)
    private val failed = AtomicBoolean(false)
    private val detached = CountDownLatch(1)
    private var handler: Handler? = null
    @Volatile private var closing = false
    val progress = StreamerProgress()
    @Volatile private var cadenceReady = false
    private var generation = 0L
    private var announced = Tv4kMode.OFF
    private var thermal = 0
    private var nextCheck = 0L
    private var unmatched = 0
    private var cadence = StreamerCadence(initialPeriodNs)

    fun start() {
        worker.start()
        val gl = Handler(worker.looper)
        handler = gl
        gl.post {
            guarded {
                window.open(context.assets, request.surface, texture, request.mode, sourceWidth, sourceHeight, pixelAspect)
            }
        }
        texture.setOnFrameAvailableListener({ guarded { draw() } }, gl)
    }

    private inline fun guarded(action: () -> Unit) {
        if (closing || failed.get()) return
        try {
            action()
        } catch (error: Exception) {
            if (!closing) Log.w(TAG, "Cannot present the UHD video surface", error)
            fail()
        }
    }

    private fun fail() {
        if (!closing && failed.compareAndSet(false, true)) request.report(Tv4kMode.OFF)
    }

    // Playback thread. Observe decoded presentation order, including frames Media3 discarded.
    fun processed(timeUs: Long) {
        cadence.accept(timeUs)
        cadenceReady = cadence.verified
    }

    fun dropped() = frames.markDrop()

    fun reset() {
        frames.reset()
        cadence = StreamerCadence(initialPeriodNs)
        cadenceReady = false
        progress.reset()
    }

    fun submit(dueNs: Long): Long = frames.submit(System.nanoTime(), dueNs).also(progress::submit)

    // GL thread.
    private fun draw() {
        texture.updateTexImage()
        val frame = frames.take(texture.timestamp)
        if (frame == null) {
            if (++unmatched >= 8) fail()
            return
        }
        unmatched = 0
        if (generation != frame.generation) {
            generation = frame.generation
            budget.resume()
        }
        val now = SystemClock.elapsedRealtime()
        if (now >= nextCheck) {
            thermal = power.currentThermalStatus
            nextCheck = now + 1_000
        }
        val leadNs = frame.dueNs - System.nanoTime()
        val disrupted = frames.consumeDrop()
        val mode = budget.sample(leadNs, cadence.periodNs, disrupted, thermal, now)
        if (mode == Tv4kMode.OFF || !request.surface.isValid) return fail()
        window.draw(texture, mode)
        if (closing || failed.get() || frames.generation != frame.generation) return
        window.present(frame.dueNs)
        progress.present(frame.stampNs)
        if (mode != announced && cadenceReady && frames.generation == frame.generation) {
            Log.i(TAG, "Local 4K: requested=${request.mode.name} active=${mode.name} " +
                "filter=${mode.streamerFilter} periodUs=${cadence.periodNs / 1000} " +
                "leadUs=${leadNs / 1000} disrupted=$disrupted thermal=$thermal")
            announced = mode
            request.report(mode)
        }
    }

    /** Disconnect EGL before the codec reconnects to the same SurfaceView. */
    fun detach() {
        closing = true
        texture.setOnFrameAvailableListener(null)
        val gl = handler ?: return
        gl.postAtFrontOfQueue {
            try {
                window.close()
            } finally {
                detached.countDown()
                worker.quit()
            }
        }
        if (!detached.await(900, TimeUnit.MILLISECONDS)) Log.w(TAG, "Timed out detaching EGL")
    }

    fun releaseInput() {
        input.release()
        texture.release()
    }

    private companion object { const val TAG = "AniLuma4K" }
}
