package com.jing.sakura.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.SurfaceHolder
import android.view.Window
import androidx.core.view.DisplayCompat
import kotlin.math.abs

internal data class TvDisplayMode(val id: Int, val width: Int, val height: Int, val hz: Float) {
    val uhd get() = isUhd(width, height)
}

private fun isUhd(width: Int, height: Int) = maxOf(width, height) >= 3840 && minOf(width, height) >= 2160

internal data class TvOutputPlan(val supported: Boolean, val requestModeId: Int = 0, val videoPlane: Boolean = false)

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
internal class TvVideoOutput {
    private var previousMode: Int? = null
    private var requested = 0
    private var fixed: SurfaceHolder? = null

    fun apply(window: Window, holder: SurfaceHolder?, plan: TvOutputPlan, uhd: Boolean) {
        if (Build.VERSION.SDK_INT < 23) return
        if (uhd && plan.requestModeId != 0 && previousMode == null) {
            val attrs = window.attributes
            previousMode = attrs.preferredDisplayModeId
            requested = plan.requestModeId
            attrs.preferredDisplayModeId = requested
            window.attributes = attrs
            Log.i("TvVideo", "Requested UHD display mode for playback")
        }
        val next = holder?.takeIf { uhd && plan.videoPlane }
        if (fixed !== next) {
            fixed?.setSizeFromLayout()
            fixed = next
            next?.setFixedSize(3840, 2160)
        }
    }

    fun release(window: Window) {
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
    }
}
