package com.jing.sakura.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import kotlin.math.roundToInt

internal object PlayerReturn {
    /** A SurfaceView is a separate layer. Copy just once at exit, never on each video frame. */
    fun capture(video: SurfaceView?, root: View, done: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < 24 || video == null || !video.holder.surface.isValid ||
            video.width <= 0 || video.height <= 0 || root.width <= 0 || root.height <= 0) {
            done(null)
            return
        }
        val handler = Handler(Looper.getMainLooper())
        var complete = false
        val timeout = Runnable { complete = true; done(null) }
        val scale = minOf(1f, 960f / root.width, 540f / root.height)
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
                    done(frame)
                }
            }, handler)
            // Some TV drivers submit the copy synchronously. Start the callback
            // timeout after submission so a queued success cannot lose to it.
            handler.postDelayed(timeout, 110L)
        } catch (_: IllegalArgumentException) {
            handler.removeCallbacks(timeout)
            done(null)
        } catch (_: OutOfMemoryError) {
            handler.removeCallbacks(timeout)
            done(null)
        }
    }
}
