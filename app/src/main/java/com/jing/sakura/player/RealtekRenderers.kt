package com.jing.sakura.player

import android.content.Context
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.view.Surface
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.NalUnitUtil
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.jing.sakura.player.sr.SrCodec
import com.jing.sakura.player.sr.SrRoute
import com.jing.sakura.player.sr.SrSupport
import com.jing.sakura.player.sr.StreamerRenderer

@UnstableApi
private interface SrHost { val sr: SrRoute? }

@UnstableApi
internal fun ExoPlayer.srRoute(): SrRoute? {
    if (!SrSupport.target) return null
    for (i in 0 until rendererCount) (getRenderer(i) as? SrHost)?.let { return it.sr }
    return null
}

// RTD2885P silently corrupts 1080p AVC with a full 16-reference picture buffer.
// 4- and 10-reference clips decode correctly. Keep the original stream and use
// Android AVC only for this case, including in previews handed off to the player.
@UnstableApi
internal fun Format.needsAvcWorkaround(): Boolean {
    if (sampleMimeType != MimeTypes.VIDEO_H264 || drmInitData != null ||
        width != 1920 || height != 1080 || frameRate > 30f) return false
    return initializationData.any { data ->
        // Media3 supplies the SPS as a NAL unit with a three- or four-byte start code.
        val start = data.indexOfFirst { it.toInt() != 0 }
        if (start !in 2..3 || data[start].toInt() != 1 || data.size <= start + 4 ||
            (data[start + 1].toInt() and 31) != 7) return@any false
        try {
            val sps = NalUnitUtil.parseSpsNalUnit(data, start + 1, data.size)
            sps.maxNumRefFrames == 16 && sps.bitDepthLumaMinus8 == 0 && sps.bitDepthChromaMinus8 == 0
        } catch (_: RuntimeException) {
            false
        }
    }
}

@UnstableApi
internal class TvRenderers(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean
    ): AudioSink? {
        if (!SrSupport.target && !SrSupport.streamer)
            return super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
        // Leave the clock, passthrough and audio thread with Media3. The original 250 ms
        // PCM minimum was too small for sustained UHD playback on the two TV boxes.
        // Limit queued 1x audio without cutting the UHD floor. Keep speed changes
        // in Media3 so PCM can be joined at the actual rate boundary.
        val buffers = DefaultAudioTrackBufferSizeProvider.Builder().setMinPcmBufferDurationUs(500_000)
        if (SrSupport.streamer) buffers.setMaxPcmBufferDurationUs(500_000)
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams && !SrSupport.streamer)
            .apply { if (SrSupport.streamer) setAudioProcessorChain(SpeedTransitionChain()) }
            .setAudioTrackBufferSizeProvider(buffers.build())
            .build()
    }

    override fun buildVideoRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, eventHandler: Handler, eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>
    ) {
        if (Build.VERSION.SDK_INT >= 34 && SrSupport.streamer) {
            out.add(StreamerRenderer(context.applicationContext, codecAdapterFactory, mediaCodecSelector,
                allowedVideoJoiningTimeMs, enableDecoderFallback, eventHandler, eventListener))
            return
        }
        val route = if (SrSupport.target) SrRoute(context.applicationContext, codecAdapterFactory) else null
        out.add(object : MediaCodecVideoRenderer(
            context, route ?: codecAdapterFactory, mediaCodecSelector, allowedVideoJoiningTimeMs,
            enableDecoderFallback, eventHandler, eventListener, 50
        ), SrHost {
            override val sr = route

            override fun handleMessage(messageType: Int, message: Any?) {
                if (messageType == Renderer.MSG_SET_VIDEO_OUTPUT) route?.output = message as? Surface
                super.handleMessage(messageType, message)
            }

            override fun onOutputFormatChanged(format: Format, mediaFormat: MediaFormat?) {
                if (Build.VERSION.SDK_INT >= 34 && route != null && codec !is SrCodec)
                    route.observeAvc(format, mediaFormat)
                super.onOutputFormatChanged(format, mediaFormat)
            }

            override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
                if (Build.VERSION.SDK_INT >= 34 && route != null) {
                    route.startUs = lastResetPositionUs
                    if ((codec as? SrCodec)?.pump(positionUs, state == Renderer.STATE_STARTED) == false) return
                }
                super.render(positionUs, elapsedRealtimeUs)
            }

            override fun isReady(): Boolean {
                if (Build.VERSION.SDK_INT >= 34 && route != null && (codec as? SrCodec)?.ready == false)
                    return false
                return super.isReady()
            }

            override fun supportsFormat(selector: MediaCodecSelector, format: Format): Int {
                val support = super.supportsFormat(selector, format)
                // Media3 checks the AVC hardware tunnel. The opt-in path decodes
                // AVC itself and only tunnels the resulting MJPEG stream.
                return if (route?.canTunnel(format) == true)
                    support or RendererCapabilities.TUNNELING_SUPPORTED else support
            }

            override fun getDecoderInfos(
                selector: MediaCodecSelector, format: Format, requiresSecureDecoder: Boolean
            ): List<MediaCodecInfo> {
                if (!requiresSecureDecoder && route?.requested == true && route.canTunnel(format)) {
                    return selector.getDecoderInfos(MimeTypes.VIDEO_H264, false, false)
                }
                val decoders = super.getDecoderInfos(selector, format, requiresSecureDecoder)
                if (requiresSecureDecoder || decoders.firstOrNull()?.name != "c2.realtek.video.avc.decoder" ||
                    !format.needsAvcWorkaround()) return decoders
                val android = decoders.firstOrNull { it.name == "c2.android.avc.decoder" } ?: return decoders
                return listOf(android) + decoders.filterNot { it === android }
            }

            override fun canReuseCodec(
                info: MediaCodecInfo, oldFormat: Format, newFormat: Format
            ): DecoderReuseEvaluation {
                val replaceInput = route?.requested == true &&
                    (!SrSupport.video(newFormat) || !oldFormat.initializationDataEquals(newFormat))
                if (replaceInput || oldFormat.needsAvcWorkaround() != newFormat.needsAvcWorkaround()) {
                    return DecoderReuseEvaluation(info.name, oldFormat, newFormat,
                        DecoderReuseEvaluation.REUSE_RESULT_NO, DecoderReuseEvaluation.DISCARD_REASON_WORKAROUND)
                }
                return super.canReuseCodec(info, oldFormat, newFormat)
            }
        })
    }
}
