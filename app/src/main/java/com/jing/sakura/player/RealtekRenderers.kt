package com.jing.sakura.player

import android.content.Context
import android.os.Handler
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.NalUnitUtil
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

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
internal class RealtekRenderers(context: Context) : DefaultRenderersFactory(context) {
    override fun buildVideoRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, eventHandler: Handler, eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>
    ) {
        out.add(object : MediaCodecVideoRenderer(
            context, codecAdapterFactory, mediaCodecSelector, allowedVideoJoiningTimeMs,
            enableDecoderFallback, eventHandler, eventListener, 50
        ) {
            override fun getDecoderInfos(
                selector: MediaCodecSelector, format: Format, requiresSecureDecoder: Boolean
            ): List<MediaCodecInfo> {
                val decoders = super.getDecoderInfos(selector, format, requiresSecureDecoder)
                if (requiresSecureDecoder || decoders.firstOrNull()?.name != "c2.realtek.video.avc.decoder" ||
                    !format.needsAvcWorkaround()) return decoders
                val android = decoders.firstOrNull { it.name == "c2.android.avc.decoder" } ?: return decoders
                return listOf(android) + decoders.filterNot { it === android }
            }

            override fun canReuseCodec(
                info: MediaCodecInfo, oldFormat: Format, newFormat: Format
            ): DecoderReuseEvaluation {
                if (oldFormat.needsAvcWorkaround() != newFormat.needsAvcWorkaround()) {
                    return DecoderReuseEvaluation(info.name, oldFormat, newFormat,
                        DecoderReuseEvaluation.REUSE_RESULT_NO, DecoderReuseEvaluation.DISCARD_REASON_WORKAROUND)
                }
                return super.canReuseCodec(info, oldFormat, newFormat)
            }
        })
    }
}
