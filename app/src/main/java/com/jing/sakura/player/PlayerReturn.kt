package com.jing.sakura.player

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import kotlin.math.roundToInt

/** Only the numeric ticket crosses Binder. Frames never enter a Bundle or disk cache. */
internal object PlayerReturn {
    private const val FRAME = "player_return_frame"
    private var sequence = 0L
    private var pending: Bitmap? = null

    fun take(data: Intent?): Bitmap? {
        if (data?.getLongExtra(FRAME, -1L) != sequence) return null
        return pending.also { pending = null }
    }

    private fun offer(frame: Bitmap, handler: Handler): Intent {
        val ticket = ++sequence
        pending = frame
        handler.postDelayed({ if (sequence == ticket) pending = null }, 2000L)
        return Intent().putExtra(FRAME, ticket)
    }

    /** A SurfaceView is a separate layer. Copy just once at exit, never on each video frame. */
    fun capture(video: SurfaceView?, root: View, done: (Intent?) -> Unit) {
        if (Build.VERSION.SDK_INT < 24 || video == null || !video.holder.surface.isValid ||
            video.width <= 0 || video.height <= 0 || root.width <= 0 || root.height <= 0) {
            done(null)
            return
        }
        val handler = Handler(Looper.getMainLooper())
        var complete = false
        val timeout = Runnable { complete = true; done(null) }
        handler.postDelayed(timeout, 110L)
        val scale = minOf(1f, 1280f / root.width, 720f / root.height)
        try {
            val frame = Bitmap.createBitmap((root.width * scale).roundToInt(),
                (root.height * scale).roundToInt(), Bitmap.Config.ARGB_8888)
            val full = root.width == video.width && root.height == video.height
            val copy = if (full) frame else Bitmap.createBitmap((video.width * scale).roundToInt(),
                (video.height * scale).roundToInt(), Bitmap.Config.ARGB_8888)
            PixelCopy.request(video, copy, { result ->
                if (complete) return@request
                handler.removeCallbacks(timeout)
                complete = true
                if (result != PixelCopy.SUCCESS) {
                    done(null)
                } else {
                    if (!full) {
                        frame.eraseColor(Color.BLACK)
                        Canvas(frame).drawBitmap(copy, (frame.width - copy.width) / 2f,
                            (frame.height - copy.height) / 2f, null)
                    }
                    frame.prepareToDraw()
                    done(offer(frame, handler))
                }
            }, handler)
        } catch (_: IllegalArgumentException) {
            handler.removeCallbacks(timeout)
            done(null)
        } catch (_: OutOfMemoryError) {
            handler.removeCallbacks(timeout)
            done(null)
        }
    }
}
