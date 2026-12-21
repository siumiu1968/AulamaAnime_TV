package com.jing.sakura.player

import android.content.Context
import android.os.Build
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.CryptoConfig
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DecoderAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.jing.sakura.player.mac.MacVideoRenderers
import com.jing.sakura.player.sr.SrSupport
import net.sourceforge.jaad.aac.Decoder
import net.sourceforge.jaad.aac.SampleBuffer

// The Android 5.0 software AAC decoder can spin forever at the first frame,
// even after release. Keep the platform path on newer systems and vendor codecs.
@UnstableApi
internal fun tvPlayerBuilder(context: Context): ExoPlayer.Builder =
    when {
        Build.VERSION.SDK_INT == 21 -> ExoPlayer.Builder(context, LegacyRenderers(context))
        Build.HARDWARE.equals("rtd2885p", ignoreCase = true) || SrSupport.streamer ->
            ExoPlayer.Builder(context, TvRenderers(context).setEnableDecoderFallback(true))
        Build.VERSION.SDK_INT >= 34 && tvVideoOutput(context).videoPlane ->
            ExoPlayer.Builder(context, MacVideoRenderers(context))
        else -> ExoPlayer.Builder(context)
    }

@UnstableApi
private class LegacyRenderers(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: Handler,
        eventListener: AudioRendererEventListener, out: ArrayList<Renderer>
    ) {
        out.add(LegacyAacRenderer(eventHandler, eventListener, audioSink, mediaCodecSelector))
        super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector,
            enableDecoderFallback, audioSink, eventHandler, eventListener, out)
    }
}

@UnstableApi
private class LegacyAacRenderer(
    handler: Handler, listener: AudioRendererEventListener, sink: AudioSink, selector: MediaCodecSelector
) : DecoderAudioRenderer<LegacyAacDecoder>(handler, listener, sink) {
    private val needsFallback by lazy {
        runCatching {
            selector.getDecoderInfos(MimeTypes.AUDIO_AAC, false, false)
                .singleOrNull()?.name == "OMX.google.aac.decoder"
        }.getOrDefault(false)
    }

    override fun getName() = "LegacyAacRenderer"

    override fun supportsFormatInternal(format: Format): Int {
        if (format.sampleMimeType != MimeTypes.AUDIO_AAC || format.cryptoType != C.CRYPTO_TYPE_NONE ||
            format.channelCount !in 1..2 || format.sampleRate <= 0) return C.FORMAT_UNSUPPORTED_TYPE
        val config = format.initializationData.firstOrNull()
        // Only AAC-LC. Other profiles, raw ADTS and encrypted streams stay with MediaCodec.
        return if (config != null && config.size >= 2 && config[0].toInt() ushr 3 == 2 && needsFallback)
            C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE
    }

    override fun createDecoder(format: Format, cryptoConfig: CryptoConfig?) =
        LegacyAacDecoder(format.initializationData.first())

    override fun getOutputFormat(decoder: LegacyAacDecoder): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_RAW)
        .setPcmEncoding(C.ENCODING_PCM_16BIT)
        .setChannelCount(decoder.pcm.channels)
        .setSampleRate(decoder.pcm.sampleRate)
        .build()
}

// SimpleDecoder fills both arrays with its own buffers in the constructor.
@Suppress("UNCHECKED_CAST")
private inline fun <reified T> decoderPool() = arrayOfNulls<T>(8) as Array<T>

@UnstableApi
private class LegacyAacDecoder(private val config: ByteArray) :
    SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, DecoderException>(
        decoderPool(), decoderPool()
    ) {
    val pcm = SampleBuffer().apply { isBigEndian = false }
    private var decoder: Decoder? = null

    override fun getName() = "JAAD"
    override fun createInputBuffer() = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
    override fun createOutputBuffer() = SimpleDecoderOutputBuffer(::releaseOutputBuffer)
    override fun createUnexpectedDecodeException(error: Throwable) = DecoderException(error)

    override fun decode(
        input: DecoderInputBuffer, output: SimpleDecoderOutputBuffer, reset: Boolean
    ): DecoderException? = try {
        val codec = if (reset) null else decoder
        val data = checkNotNull(input.data)
        val bytes = ByteArray(data.remaining())
        data.get(bytes)
        (codec ?: Decoder(config).also { decoder = it }).decodeFrame(bytes, pcm)
        if (pcm.data.isEmpty()) output.shouldBeSkipped = true
        else output.init(input.timeUs, pcm.data.size).put(pcm.data).flip()
        null
    } catch (error: Exception) {
        DecoderException("AAC frame could not be decoded", error)
    }
}
