package com.jing.sakura.player.sr

import android.app.ActivityManager
import android.content.Context
import android.media.MediaFormat
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.NalUnitUtil
import com.jing.sakura.BuildConfig
import kotlin.math.abs

@UnstableApi
internal object SrSupport {
    fun isTarget(sdk: Int, hardware: String, model: String) =
        sdk == 34 && hardware.equals("rtd2885p", true) &&
            model.replace(" ", "").equals("C3APRO", true)

    val target: Boolean
        get() = BuildConfig.TV_SR_PACKAGED && isTarget(Build.VERSION.SDK_INT, Build.HARDWARE, Build.MODEL)

    fun isStreamer(sdk: Int, manufacturer: String, model: String) =
        sdk >= 34 && manufacturer.equals("Google", true) && model.equals("Google TV Streamer", true)

    val streamer: Boolean
        get() = isStreamer(Build.VERSION.SDK_INT, Build.MANUFACTURER, Build.MODEL)

    fun resourcesAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31 || !(target || streamer)) return false
        val manager = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val runtime = Runtime.getRuntime()
        val reserve = if (streamer) 160L else 320L
        return !memory.lowMemory && memory.availMem - memory.threshold > reserve * 1024 * 1024 &&
            (streamer || runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory() > 64L * 1024 * 1024) &&
            context.getSystemService(PowerManager::class.java).currentThermalStatus <
                PowerManager.THERMAL_STATUS_SEVERE
    }

    fun clear(format: Format) = format.drmInitData == null && format.cryptoType == C.CRYPTO_TYPE_NONE

    // Even incomplete or contradictory HDR signalling should bypass SDR processing.
    // A zero-filled hdrStaticInfo block on its own is not an HDR signal.
    fun passthroughOnly(format: Format): Boolean {
        val color = format.colorInfo
        return !clear(format) || format.width >= 3840 || format.height >= 2160 ||
            ColorInfo.isTransferHdr(color) || color?.colorSpace == C.COLOR_SPACE_BT2020 ||
            (color?.lumaBitdepth ?: 0) > 8 || (color?.chromaBitdepth ?: 0) > 8
    }

    fun audio(format: Format?): Boolean = format != null && clear(format) &&
        format.sampleMimeType == MimeTypes.AUDIO_AAC && format.channelCount == 2 &&
        format.sampleRate == 48_000

    fun supportedRate(rate: Float): Boolean = rate == Format.NO_VALUE.toFloat() ||
        abs(rate - 24f) < .002f || abs(rate - 24000f / 1001) < .002f

    fun video(format: Format): Boolean {
        if (format.sampleMimeType != MimeTypes.VIDEO_H264 || !clear(format) ||
            format.width != 1920 || format.height != 1080 || format.rotationDegrees != 0 ||
            format.pixelWidthHeightRatio != 1f || ColorInfo.isTransferHdr(format.colorInfo) ||
            !supportedRate(format.frameRate)
        ) return false
        format.colorInfo?.let {
            if ((it.lumaBitdepth != Format.NO_VALUE && it.lumaBitdepth != 8) ||
                (it.chromaBitdepth != Format.NO_VALUE && it.chromaBitdepth != 8) ||
                (it.colorRange != Format.NO_VALUE && it.colorRange != C.COLOR_RANGE_LIMITED) ||
                (it.colorSpace != Format.NO_VALUE && it.colorSpace != C.COLOR_SPACE_BT709) ||
                (it.colorTransfer != Format.NO_VALUE && it.colorTransfer != C.COLOR_TRANSFER_SDR)) return false
        }
        return format.initializationData.any { bytes ->
            val start = bytes.indexOfFirst { it.toInt() != 0 }
            if (start !in 2..3 || bytes.size <= start + 5 || bytes[start].toInt() != 1 ||
                bytes[start + 1].toInt() and 31 != 7) return@any false
            try {
                val sps = NalUnitUtil.parseSpsNalUnit(bytes, start + 1, bytes.size)
                sps.width == 1920 && sps.height == 1080 && sps.frameMbsOnlyFlag &&
                    !sps.separateColorPlaneFlag && (sps.profileIdc == 66 || sps.profileIdc == 77 || sps.profileIdc == 100) &&
                    sps.bitDepthLumaMinus8 == 0 && sps.bitDepthChromaMinus8 == 0 &&
                    sps.colorRange != C.COLOR_RANGE_FULL &&
                    (sps.colorSpace == Format.NO_VALUE || sps.colorSpace == C.COLOR_SPACE_BT709) &&
                    (sps.colorTransfer == Format.NO_VALUE || sps.colorTransfer == C.COLOR_TRANSFER_SDR)
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    // Some decoders attach an all-zero HDR metadata block even to SDR. Require a
    // positive colour description and reject conflicting format/decoder signals.
    @RequiresApi(24)
    fun confirmed709(format: Format, decoded: MediaFormat?): Boolean {
        val color = format.colorInfo
        fun confirmed(key: String, input: Int?, expected: Int): Boolean {
            val output = try {
                if (decoded?.containsKey(key) == true) decoded.getInteger(key) else Format.NO_VALUE
            } catch (_: RuntimeException) {
                return false
            }
            return compatible(input ?: Format.NO_VALUE, output, expected)
        }
        return confirmed(MediaFormat.KEY_COLOR_STANDARD, color?.colorSpace, C.COLOR_SPACE_BT709) &&
            confirmed(MediaFormat.KEY_COLOR_TRANSFER, color?.colorTransfer, C.COLOR_TRANSFER_SDR) &&
            confirmed(MediaFormat.KEY_COLOR_RANGE, color?.colorRange, C.COLOR_RANGE_LIMITED)
    }

    internal fun compatible(input: Int, output: Int, expected: Int): Boolean =
        (input == expected || output == expected) &&
            (input == Format.NO_VALUE || input == expected) &&
            (output == Format.NO_VALUE || output == expected)
}
