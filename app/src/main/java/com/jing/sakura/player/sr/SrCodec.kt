package com.jing.sakura.player.sr

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities.FEATURE_TunneledPlayback
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.RequiresApi
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.SynchronousMediaCodecAdapter
import java.nio.ByteBuffer

/** The selector requests tunneling only for explicit 4K quality playback, never a preview. */
@UnstableApi
internal class SrRoute(
    private val context: Context,
    private val ordinary: MediaCodecAdapter.Factory
) : MediaCodecAdapter.Factory {
    private val main = Handler(Looper.getMainLooper())
    @Volatile var fallback: Runnable? = null
    val requested get() = fallback != null
    @Volatile var selected = false
    @Volatile var running = false
    @Volatile private var confirmedInput: Format? = null
    var output: Surface? = null
    var startUs = 0L

    private val decoder by lazy {
        if (android.os.Build.VERSION.SDK_INT < 34) null else runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull {
                !it.isEncoder && it.name == CODEC && it.isHardwareAccelerated && MJPEG in it.supportedTypes &&
                    it.getCapabilitiesForType(MJPEG).run {
                        isFeatureSupported(FEATURE_TunneledPlayback) &&
                            !isFeatureRequired(android.media.MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback) &&
                            videoCapabilities?.areSizeAndRateSupported(3840, 2160, 24.0) == true
                    }
            }
        }.getOrNull()
    }

    fun canTunnel(format: Format): Boolean = SrSupport.video(format) && decoder != null

    // Probe the ordinary AVC decoder, never the JPEG decoder's output. The latter
    // describes a different colour conversion. An adaptive switch invalidates this
    // evidence unless the parameter sets still match.
    @RequiresApi(34)
    fun observeAvc(format: Format, decoded: MediaFormat?) {
        confirmedInput = format.takeIf { SrSupport.video(it) && SrSupport.confirmed709(it, decoded) }
    }

    fun canStart(format: Format): Boolean =
        confirmedInput?.initializationDataEquals(format) == true && canTunnel(format)

    // The request identity prevents a queued signal from disabling a later session.
    fun requestFallback(): Boolean {
        val active = fallback ?: return false
        return main.post { if (fallback === active) active.run() }
    }

    override fun createAdapter(configuration: MediaCodecAdapter.Configuration): MediaCodecAdapter {
        val original = configuration.mediaFormat
        if (android.os.Build.VERSION.SDK_INT < 34 || !requested || !original.containsKey(MediaFormat.KEY_AUDIO_SESSION_ID)) {
            return ordinary.createAdapter(configuration)
        }
        val surface = configuration.surface
        check(surface != null && surface === output && surface.isValid) { "No direct video surface" }
        check(configuration.crypto == null && canStart(configuration.format) &&
            SrSupport.resourcesAvailable(context)) { "Unsupported 4K input" }
        val capabilities = checkNotNull(decoder).getCapabilitiesForType(MJPEG)
        val target = MediaFormat.createVideoFormat(MJPEG, 3840, 2160).apply {
            setFeatureEnabled(FEATURE_TunneledPlayback, true)
            setInteger(MediaFormat.KEY_AUDIO_SESSION_ID, original.getInteger(MediaFormat.KEY_AUDIO_SESSION_ID))
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, SrPipeline.MAX_PACKET)
            // hybrid.glsl already maps limited BT.709 into full-range JPEG samples.
            // Let the JPEG decoder perform its normal conversion back to RGB.
            val rate = configuration.format.frameRate
            if (rate > 0) setFloat(MediaFormat.KEY_FRAME_RATE, rate)
        }
        val info = MediaCodecInfo.newInstance(CODEC, MJPEG, MJPEG, capabilities, true, false, true, true, false)
        val format = Format.Builder().setSampleMimeType(MJPEG).setWidth(3840).setHeight(2160).build()
        val config = MediaCodecAdapter.Configuration.createForVideoDecoding(info, target, format, surface, null)
        val hardware = SynchronousMediaCodecAdapter.Factory().createAdapter(config)
        return try {
            val csd = configuration.format.initializationData.fold(ByteArray(0)) { a, b -> a + b }
            SrCodec(hardware, SrPipeline(context.assets, csd), this,
                context.getSystemService(PowerManager::class.java))
        } catch (failure: Throwable) {
            hardware.release()
            throw failure
        }
    }

    companion object {
        const val CODEC = "c2.realtek.video.mjpeg.decoder"
        private const val MJPEG = "video/x-motion-jpeg"
    }
}

@RequiresApi(34)
@UnstableApi
internal class SrCodec(
    private val hardware: MediaCodecAdapter,
    private val stream: SrPipeline,
    private val route: SrRoute,
    private val power: PowerManager
) : MediaCodecAdapter by hardware {
    private var input: SrPipeline.AccessUnit? = null
    private var clock = SrTiming()
    private var eos = false
    private var eosSent = false
    private var released = false
    private var checkThermalAt = 0L
    private var lastPts = Long.MIN_VALUE
    private var frameCount = 0
    private var callback: MediaCodecAdapter.OnFrameRenderedListener? = null
    private var playbackHandler: Handler? = null

    init {
        stream.start()
        route.selected = true
        clock.onInput(SystemClock.elapsedRealtime())
    }

    private var switchingBack = false
    val ready: Boolean get() = !switchingBack && (clock.ready || eosSent)

    override fun dequeueInputBufferIndex(): Int {
        if (eos) return MediaCodec.INFO_TRY_AGAIN_LATER
        if (input == null) input = stream.input()
        return if (input == null) MediaCodec.INFO_TRY_AGAIN_LATER else 0
    }

    override fun getInputBuffer(index: Int): ByteBuffer = checkNotNull(input).bytes

    override fun queueInputBuffer(index: Int, offset: Int, size: Int, presentationTimeUs: Long, flags: Int) {
        check(index == 0 && offset == 0)
        eos = flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
        check(eos == (size == 0))
        clock.onInput(SystemClock.elapsedRealtime())
        stream.submit(checkNotNull(input), size, presentationTimeUs, route.startUs)
        input = null
    }

    /** Called on the playback thread even after the last AVC input, to drain re-ordered frames. */
    fun pump(positionUs: Long, playing: Boolean): Boolean {
        if (switchingBack) return false
        try {
            drain(positionUs, playing)
        } catch (failure: IllegalStateException) {
            // Reselect the ordinary decoder in place while the stream is still
            // buffered. A fatal Media3 error would discard the loaded media.
            if (!route.requestFallback()) throw failure
            switchingBack = true
            Log.w(TAG, "Switching to original video: ${failure.message}")
        }
        return !switchingBack
    }

    private fun drain(positionUs: Long, playing: Boolean) {
        stream.failure?.let { throw IllegalStateException("4K conversion failed", it) }
        val now = SystemClock.elapsedRealtime()
        if (now >= checkThermalAt) {
            checkThermalAt = now + 1_000
            check(power.currentThermalStatus < PowerManager.THERMAL_STATUS_SEVERE) { "TV overheating" }
        }
        // Media3 holds a dequeued input slot across RESULT_NOTHING_READ.
        // Don't count that wait against the decoder's preroll budget.
        if (!clock.prime(stream.buffered, stream.complete, now, waitingForSource = input != null)) return
        if (!eosSent) clock.checkProgress(positionUs, now, playing)
        // Bound work per iteration so the audio renderer and remote-control messages get serviced.
        repeat(3) {
            val complete = stream.complete
            val packet = stream.peek()
            if (packet == null && (!complete || eosSent)) return
            if (packet != null && !clock.canSend(packet.pts, positionUs)) return
            val index = hardware.dequeueInputBufferIndex()
            if (index < 0) return
            if (packet == null) {
                hardware.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                eosSent = true
                return
            }
            val buffer = checkNotNull(hardware.getInputBuffer(index))
            buffer.clear()
            check(packet.size <= buffer.remaining()) { "4K decoder input too small" }
            buffer.put(packet.bytes, 0, packet.size)
            hardware.queueInputBuffer(index, 0, packet.size, packet.pts, MediaCodec.BUFFER_FLAG_KEY_FRAME)
            clock.onQueued(packet.pts, now)
            stream.consume()
        }
    }

    override fun setOnFrameRenderedListener(listener: MediaCodecAdapter.OnFrameRenderedListener, handler: Handler) {
        callback = listener
        playbackHandler = handler
        val generation = clock
        hardware.setOnFrameRenderedListener(frame@{ _, pts, ns ->
            if (generation !== clock || released) return@frame
            if (pts != Long.MAX_VALUE) {
                clock.onDisplayed(SystemClock.elapsedRealtime())
                if (frameCount++ == 0) {
                    route.running = true
                    Log.i(TAG, "4K frame rendered via ${SrRoute.CODEC}, queued=${stream.buffered}")
                } else if (pts - lastPts !in 40_000L..44_000L || frameCount % 240 == 0) {
                    Log.d(TAG, "rendered=$frameCount deltaUs=${pts - lastPts} queued=${stream.buffered}")
                }
                lastPts = pts
            }
            listener.onFrameRendered(this, pts, ns)
        }, handler)
    }

    override fun flush() {
        stream.flush(input)
        input = null
        clock = SrTiming()
        clock.onInput(SystemClock.elapsedRealtime())
        route.running = false
        frameCount = 0
        eos = false
        eosSent = false
        hardware.flush()
        callback?.let { setOnFrameRenderedListener(it, checkNotNull(playbackHandler)) }
    }

    override fun release() {
        if (released) return
        released = true
        route.selected = false
        route.running = false
        stream.close()
        hardware.release()
    }

    private companion object { const val TAG = "AulamaSr" }
}
