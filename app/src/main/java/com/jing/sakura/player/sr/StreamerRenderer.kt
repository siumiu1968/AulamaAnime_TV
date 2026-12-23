package com.jing.sakura.player.sr

import android.content.Context
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.RequiresApi
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.jing.sakura.player.Tv4kMode
import java.nio.ByteBuffer

/** Only installed on the Streamer. Normal playback, previews and native HDR use the stock renderer. */
@UnstableApi
@RequiresApi(34)
internal class StreamerRenderer(
    private val application: Context, factory: MediaCodecAdapter.Factory, selector: MediaCodecSelector,
    joiningTimeMs: Long, decoderFallback: Boolean, handler: Handler, listener: VideoRendererEventListener
) : MediaCodecVideoRenderer(application, factory, selector, joiningTimeMs, decoderFallback, handler, listener, 50) {
    private var screen: Surface? = null
    private var source: Format? = null
    private var session: StreamerSession? = null
    private var dueNs = 0L

    override fun handleMessage(messageType: Int, message: Any?) {
        when (messageType) {
            SET_FILTER -> {
                val request = message as? StreamerRequest
                if (request != null && request.cancelled) return
                restore()
                if (request != null) activate(request)
                return
            }
            Renderer.MSG_SET_VIDEO_OUTPUT -> {
                if (session != null && screen === message) return
                screen = message as? Surface
                if (session != null) {
                    restore(notify = true)
                    return
                }
            }
        }
        super.handleMessage(messageType, message)
    }

    private fun supported(format: Format?, decoded: MediaFormat?): Boolean =
        format != null && codecInfo?.hardwareAccelerated == true && codecInfo?.secure == false &&
            SrSupport.streamerVideo(format) && SrSupport.streamerColorSafe(format, decoded)

    private fun activate(request: StreamerRequest) {
        val format = source
        if (format == null || screen !== request.surface || !request.surface.isValid ||
            !supported(format, codecOutputMediaFormat) || !SrSupport.resourcesAvailable(application)) {
            Log.i("AniLuma4K", "renderer gate rejected: format=${format != null} " +
                "sameSurface=${screen === request.surface} valid=${request.surface.isValid} " +
                "hw=${codecInfo?.hardwareAccelerated} secure=${codecInfo?.secure} " +
                "videoOk=${format != null && SrSupport.streamerVideo(format)} " +
                "colorSafe=${format != null && SrSupport.streamerColorSafe(format, codecOutputMediaFormat)} " +
                "inColor=${format?.colorInfo} outColor=${codecOutputMediaFormat?.getString("mime")}/" +
                "${runCatching { codecOutputMediaFormat?.getInteger(MediaFormat.KEY_COLOR_STANDARD) }.getOrNull()}/" +
                "${runCatching { codecOutputMediaFormat?.getInteger(MediaFormat.KEY_COLOR_TRANSFER) }.getOrNull()}/" +
                "${runCatching { codecOutputMediaFormat?.getInteger(MediaFormat.KEY_COLOR_RANGE) }.getOrNull()} " +
                "res=${SrSupport.resourcesAvailable(application)}")
            request.report(Tv4kMode.OFF)
            return
        }
        // Changing the decoder output detaches the old producer. EGL can now use the
        // same physical SurfaceView without an extra full-screen layer or a new player.
        try {
            val periodNs = SrSupport.streamerPeriodNs(format.frameRate)
            val active = StreamerSession(
                application,
                request,
                periodNs,
                sourceWidth = format.width,
                sourceHeight = format.height,
                pixelAspect = format.pixelWidthHeightRatio
            )
            session = active
            super.handleMessage(Renderer.MSG_SET_VIDEO_OUTPUT, active.input)
            active.start()
        } catch (error: Exception) {
            Log.w("AniLuma4K", "Cannot attach the video surface", error)
            restore()
            request.report(Tv4kMode.OFF)
        }
    }

    private fun restore(notify: Boolean = false) {
        val active = session ?: return
        session = null
        try {
            active.detach()
            super.handleMessage(Renderer.MSG_SET_VIDEO_OUTPUT, screen?.takeIf { it.isValid })
        } finally {
            active.releaseInput()
            if (notify) active.request.report(Tv4kMode.OFF)
        }
    }

    override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
        source = null
        val next = formatHolder.format
        // Leave the texture path before Media3 negotiates a secure or HDR decoder.
        if (session != null && (next == null || !SrSupport.streamerVideo(next))) restore(notify = true)
        return super.onInputFormatChanged(formatHolder)
    }

    override fun onOutputFormatChanged(format: Format, mediaFormat: MediaFormat?) {
        source = format
        val active = session
        if (active != null) {
            if (!supported(format, mediaFormat)) {
                restore(notify = true)
            } else if (active.sourceWidth != format.width || active.sourceHeight != format.height) {
                // Smoothly rebuild GL intermediate buffers on HLS ABR resolution switch.
                val activeRequest = active.request
                restore(notify = false)
                activate(activeRequest)
            }
        }
        super.onOutputFormatChanged(format, mediaFormat)
    }

    override fun onPositionReset(positionUs: Long, joining: Boolean) {
        session?.reset()
        super.onPositionReset(positionUs, joining)
    }

    override fun onStopped() {
        session?.progress?.pause()
        super.onStopped()
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        if (session?.progress?.stalled(SystemClock.elapsedRealtime(), state == Renderer.STATE_STARTED) == true)
            restore(notify = true)
        super.render(positionUs, elapsedRealtimeUs)
    }

    override fun onDisabled() {
        source = null
        try {
            super.onDisabled()
        } finally {
            val request = session?.request
            if (request != null) {
                try {
                    releaseCodec()
                } finally {
                    restore()
                    // Media3 disables renderers before posting a fatal player error.
                    // Allow the player's recovery listener to preserve position and
                    // pause state before reporting an ordinary track deselection.
                    Handler(checkNotNull(Looper.myLooper())).post { request.report(Tv4kMode.OFF) }
                }
            }
        }
    }

    override fun processOutputBuffer(
        positionUs: Long, elapsedRealtimeUs: Long, codec: MediaCodecAdapter?, buffer: ByteBuffer?,
        bufferIndex: Int, bufferFlags: Int, sampleCount: Int, bufferPresentationTimeUs: Long,
        isDecodeOnlyBuffer: Boolean, isLastBuffer: Boolean, format: Format
    ): Boolean {
        val active = session
        val playing = active != null && state == Renderer.STATE_STARTED
        if (active != null) {
            // Media3 normally holds video until about 50 ms before display. Allow the two
            // GL passes another 33 ms, but present against the unmodified audio clock.
            val lagUs = SystemClock.elapsedRealtime() * 1000 - elapsedRealtimeUs
            val leadUs = if (playing) bufferPresentationTimeUs - positionUs - lagUs else 0L
            dueNs = System.nanoTime() + leadUs.coerceIn(-200_000, 100_000) * 1000
        }
        return super.processOutputBuffer(
            if (playing) positionUs + 33_333 else positionUs, elapsedRealtimeUs, codec, buffer,
            bufferIndex, bufferFlags, sampleCount, bufferPresentationTimeUs,
            isDecodeOnlyBuffer, isLastBuffer, format
        )
    }

    override fun renderOutputBufferV21(
        codec: MediaCodecAdapter, index: Int, presentationTimeUs: Long, releaseTimeNs: Long
    ) {
        val stamp = session?.submit(dueNs) ?: releaseTimeNs
        super.renderOutputBufferV21(codec, index, presentationTimeUs, stamp)
    }

    override fun dropOutputBuffer(codec: MediaCodecAdapter, index: Int, presentationTimeUs: Long) {
        session?.dropped()
        super.dropOutputBuffer(codec, index, presentationTimeUs)
    }

    override fun onProcessedOutputBuffer(presentationTimeUs: Long) {
        super.onProcessedOutputBuffer(presentationTimeUs)
        session?.processed(presentationTimeUs)
    }

    companion object { const val SET_FILTER = Renderer.MSG_CUSTOM_BASE + 1 }
}
