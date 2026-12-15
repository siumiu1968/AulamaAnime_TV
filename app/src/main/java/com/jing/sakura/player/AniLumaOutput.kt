package com.jing.sakura.player

import android.os.Build
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/** Leave Leanback's decoder surface intact so HDR and OFF can switch back immediately. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class AniLumaOutput(
    private val player: ExoPlayer,
    private val direct: SurfaceView,
    private val failure: (Tv4kEffectPlan) -> Unit,
    private val overload: (Tv4kEffectPlan) -> Unit
) {
    private var output: SurfaceView? = null
    private var renderer: AniLumaRenderer? = null
    private val realtek = Build.HARDWARE == "rtd2885p"
    private var attached = false
    private var active = Tv4kMode.OFF.effectPlan
    private val followSize = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        output?.let { view ->
            val params = view.layoutParams
            if (params.width != direct.width || params.height != direct.height) {
                params.width = direct.width
                params.height = direct.height
                view.layoutParams = params
            }
        }
    }

    fun updateRate() {
        renderer?.frameRate = if (player.isPlaying) {
            (player.videoFormat?.frameRate ?: 0f) * player.playbackParameters.speed
        } else 0f
    }

    fun show(plan: Tv4kEffectPlan) {
        // Only replace the inference shader. Recreating the decoder here interrupts audio sync.
        if (renderer != null && active.canSwapKernel(plan)) {
            active = plan
            renderer?.setModel(plan.units)
            return
        }
        if (attached) bind(direct.holder.surface.takeIf { it.isValid })
        release()
        active = plan
        if (plan.bypass) return
        val parent = direct.parent as ViewGroup
        val view = SurfaceView(direct.context)
        output = view
        view.setZOrderMediaOverlay(true)
        view.holder.setFixedSize(plan.targetWidth, plan.targetHeight)
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                if (output === view) failure(active)
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                if (output !== view || renderer != null) return
                if (width != plan.targetWidth || height != plan.targetHeight) {
                    failure(active)
                    return
                }
                val pipeline = AniLumaRenderer(
                    plan, realtek,
                    onReady = { sink ->
                        if (output === view) {
                            try {
                                bind(sink)
                                attached = true
                                updateRate()
                            } catch (error: IllegalStateException) {
                                failure(active)
                            }
                        }
                    },
                    onFailure = { if (output === view) failure(active) },
                    onOverload = { if (output === view) overload(active) }
                )
                renderer = pipeline
                pipeline.start(holder.surface)
            }
        })
        val params = FrameLayout.LayoutParams(
            direct.width.takeIf { it > 0 } ?: direct.layoutParams.width,
            direct.height.takeIf { it > 0 } ?: direct.layoutParams.height,
            android.view.Gravity.CENTER
        )
        direct.addOnLayoutChangeListener(followSize)
        parent.addView(view, parent.indexOfChild(direct) + 1, params)
    }

    private fun bind(target: Surface?) {
        if (!realtek) {
            player.setVideoSurface(target)
            return
        }
        // The rtd2885p decoder stalls for ~600 ms per frame after an in-place
        // surface change. Restart only its video track, leaving media and audio intact.
        val previous = player.trackSelectionParameters
        player.trackSelectionParameters = previous.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        try {
            player.setVideoSurface(target)
        } finally {
            player.trackSelectionParameters = previous
        }
    }

    fun release() {
        direct.removeOnLayoutChangeListener(followSize)
        val old = output
        output = null
        active = Tv4kMode.OFF.effectPlan
        attached = false
        renderer?.close()
        renderer = null
        if (old != null) (old.parent as? ViewGroup)?.removeView(old)
    }
}
