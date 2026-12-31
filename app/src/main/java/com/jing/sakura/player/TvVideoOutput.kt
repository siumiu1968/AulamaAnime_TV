package com.jing.sakura.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.SurfaceHolder
import android.view.Window
import androidx.core.view.DisplayCompat
import com.jing.sakura.player.mac.MacAssistConfig
import kotlin.math.abs

internal data class TvDisplayMode(val id: Int, val width: Int, val height: Int, val hz: Float) {
    val uhd get() = isUhd(width, height)
}

private fun isUhd(width: Int, height: Int) = maxOf(width, height) >= 3840 && minOf(width, height) >= 2160

internal data class TvOutputPlan(val supported: Boolean, val requestModeId: Int = 0, val videoPlane: Boolean = false)

// The source dimensions, pairing status and HDR switch do not opt the user into upscaling.
internal fun requestsUhdOutput(local: Tv4kMode, activeMac: MacAssistConfig?): Boolean =
    activeMac?.upscale?.isEnabled ?: (local.isEnabled && local.targetWidth >= 3840)

// A mode request is asynchronous and the system is free to ignore it. A 4K mode can
// also coexist with a 1080p UI. Keep an acquired buffer until this UHD session ends.
internal fun TvOutputPlan.needsUhdBuffer(width: Int, height: Int, acquired: Boolean): Boolean =
    // The holder can be empty before the first layout. Size it before the decoder binds.
    supported && (videoPlane || requestModeId != 0 || acquired || !isUhd(width, height))

// Never use the size of the UI, a decoder profile or the TV's model as evidence of a 4K panel.
internal fun tvOutputPlan(current: TvDisplayMode, physicalWidth: Int, physicalHeight: Int,
                          modes: List<TvDisplayMode>): TvOutputPlan {
    if (current.uhd) return TvOutputPlan(true)
    val target = modes.filter { it.uhd && it.id > 0 && it.hz >= 23f }
        .minWithOrNull(compareBy<TvDisplayMode> { abs(it.hz - current.hz) }.thenByDescending { it.hz })
    if (target != null) return TvOutputPlan(true, requestModeId = target.id)
    // Some integrated TVs only advertise one UI mode. AndroidX also checks the manufacturer's
    // physical display size. In that case there is no alternate mode ID to request.
    return if (isUhd(physicalWidth, physicalHeight)) TvOutputPlan(true, videoPlane = true)
        else TvOutputPlan(false)
}

internal fun tvVideoOutput(context: Context, screen: Display? = null): TvOutputPlan {
    if (Build.VERSION.SDK_INT < 23) return TvOutputPlan(false)
    val display = screen ?: (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
        ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return TvOutputPlan(false)
    if (!display.isValid) return TvOutputPlan(false)
    return runCatching {
        fun Display.Mode.info() = TvDisplayMode(modeId, physicalWidth, physicalHeight, refreshRate)
        val current = display.mode.info()
        if (current.uhd) return TvOutputPlan(true)
        val physical = runCatching { DisplayCompat.getMode(context, display) }.getOrNull()
        tvOutputPlan(current, physical?.physicalWidth ?: current.width, physical?.physicalHeight ?: current.height,
            display.supportedModes.map { it.info() })
    }.getOrDefault(TvOutputPlan(false))
}

/** A window preference only applies to this playback. No global resolution or density changes. */
internal class TvVideoOutput : DisplayManager.DisplayListener {
    private var previousMode: Int? = null
    private var requested = 0
    private var fixed: SurfaceHolder? = null
    val fixedUhd get() = fixed != null
    private var owner: Window? = null
    private var surface: SurfaceHolder? = null
    private var manager: DisplayManager? = null

    override fun onDisplayAdded(displayId: Int) = Unit
    override fun onDisplayRemoved(displayId: Int) = Unit

    override fun onDisplayChanged(displayId: Int) {
        val window = owner ?: return
        val screen = window.decorView.display ?: return
        if (screen.displayId != displayId) return
        apply(window, surface, tvVideoOutput(window.context, screen))
    }

    fun apply(window: Window, holder: SurfaceHolder?, plan: TvOutputPlan) {
        if (Build.VERSION.SDK_INT < 23) return
        if (!plan.supported) {
            release()
            return
        }
        if (owner !== window) {
            release()
            owner = window
            manager = window.context.getSystemService(DisplayManager::class.java)
            manager?.registerDisplayListener(this, null)
        }
        surface = holder
        if (plan.requestModeId != 0 && plan.requestModeId != requested) {
            val attrs = window.attributes
            if (previousMode == null || attrs.preferredDisplayModeId == requested) {
                if (previousMode == null) previousMode = attrs.preferredDisplayModeId
                requested = plan.requestModeId
                attrs.preferredDisplayModeId = requested
                window.attributes = attrs
            }
        }
        val next = holder?.takeIf {
            val frame = it.surfaceFrame
            plan.needsUhdBuffer(frame?.width() ?: 0, frame?.height() ?: 0, fixed === it)
        }
        if (fixed !== next) {
            fixed?.setSizeFromLayout()
            fixed = next
            next?.setFixedSize(3840, 2160)
        } else if (next != null) {
            // The view can revert to layout sizing without replacing the holder.
            // SurfaceView ignores repeated requests for the same fixed size.
            val frame = next.surfaceFrame
            if (frame != null && !frame.isEmpty && !isUhd(frame.width(), frame.height())) {
                next.setFixedSize(3840, 2160)
            }
        }
    }

    fun release() {
        val window = owner ?: return
        manager?.unregisterDisplayListener(this)
        manager = null
        owner = null
        surface = null
        fixed?.setSizeFromLayout()
        fixed = null
        if (Build.VERSION.SDK_INT < 23) return
        val old = previousMode ?: return
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId == requested) {
            attrs.preferredDisplayModeId = old
            window.attributes = attrs
        }
        previousMode = null
        requested = 0
    }
}

// Only used while a live preview covers the newly attached full-screen video.
internal class PreviewSurfaceGate(private val fixedUhd: Boolean) {
    private var width = 0
    private var height = 0
    private var initialCount: Int? = null
    private var stable = 0

    fun ready(w: Int, h: Int, rendered: Int?, elapsedMs: Long): Boolean {
        // An absent surface is not a frame. Leave that case to the existing renderer timeout.
        if (w <= 0 || h <= 0) {
            stable = 0
            return false
        }
        // A valid surface may stay paused or the display may ignore the UHD request.
        if (elapsedMs >= 250L) return true
        if (fixedUhd && !isUhd(w, h)) {
            stable = 0
            return false
        }
        if (stable == 0 || w != width || h != height) {
            width = w
            height = h
            initialCount = rendered
            stable = 1
            return false
        }
        stable++
        return stable >= 3 && (rendered == null || (rendered > 0 && rendered != initialCount))
    }
}
