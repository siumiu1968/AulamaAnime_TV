package com.jing.sakura.player.mac

import android.content.Context
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaFormat
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import java.io.IOException

// Only the negotiated HDR-only transport is 1080p. Old Macs always return UHD.
internal enum class MacVideoStream(val width: Int, val height: Int) {
    UPSCALED(3840, 2160), HDR_HD(1920, 1080), LEGACY_HDR(3840, 2160)
}

@RequiresApi(34)
@UnstableApi
internal class MacVideoRenderers(context: Context) : DefaultRenderersFactory(context) {
    override fun getCodecAdapterFactory(): MediaCodecAdapter.Factory {
        val normal = super.getCodecAdapterFactory()
        return MediaCodecAdapter.Factory { config ->
            val codec = config.codecInfo
            if (config.format.customData !== MacVideoStream.UPSCALED || config.crypto != null ||
                !codec.hardwareAccelerated ||
                codec.capabilities?.isFeatureSupported(CodecCapabilities.FEATURE_LowLatency) != true) {
                return@Factory normal.createAdapter(config)
            }
            // Keep Media3 in charge of the playback clock. Audio-tunneled playback
            // can reject speed changes even when video is decoded successfully.
            config.mediaFormat.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            try {
                normal.createAdapter(config).also { Log.i("TvVideo", "Mac UHD low-latency decoder configured") }
            } catch (e: Exception) {
                if (e !is IllegalArgumentException && e !is IllegalStateException && e !is IOException) throw e
                // Some codecs advertise the feature but reject it for a specific profile.
                config.mediaFormat.removeKey(MediaFormat.KEY_LOW_LATENCY)
                Log.w("TvVideo", "Retrying Mac UHD with default decoder latency")
                normal.createAdapter(config)
            }
        }
    }
}
