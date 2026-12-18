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
import kotlin.math.roundToInt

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

    /**
     * Eligibility for Google TV Streamer's hardware MediaCodec -> SurfaceTexture -> GLES3 4K SR.
     * Unlike the Realtek FFmpeg H.264 pipeline ([video]), Streamer relies on the system hardware
     * decoder, so H.264, H.265/HEVC, VP9 and AV1 SDR streams up to 1080p at standard frame rates
     * are all supported cleanly while native 4K, DRM and HDR/BT.2020 stay on stock passthrough.
     */
    fun streamerVideo(format: Format): Boolean {
        val mime = format.sampleMimeType
        if ((mime != MimeTypes.VIDEO_H264 && mime != MimeTypes.VIDEO_H265 &&
                mime != MimeTypes.VIDEO_VP9 && mime != MimeTypes.VIDEO_AV1) ||
            !clear(format) || format.width !in 320..1920 || format.height !in 240..1080 ||
            format.rotationDegrees != 0 || ColorInfo.isTransferHdr(format.colorInfo) ||
            format.colorInfo?.colorSpace == C.COLOR_SPACE_BT2020
        ) return false
        val rate = format.frameRate
        if (rate != Format.NO_VALUE.toFloat() && (!rate.isFinite() || rate < 12f || rate > 60.5f)) return false
        val par = format.pixelWidthHeightRatio
        if (!par.isFinite() || par <= 0f) return false
        return true
    }

    /** Ensures neither container nor decoder signals HDR/BT.2020 before entering the 8-bit SDR GL path. */
    @RequiresApi(24)
    fun streamerColorSafe(format: Format, decoded: MediaFormat?): Boolean {
        val color = format.colorInfo
        if (ColorInfo.isTransferHdr(color) || color?.colorSpace == C.COLOR_SPACE_BT2020) return false
        if (decoded != null) {
            val outStandard = runCatching {
                if (decoded.containsKey(MediaFormat.KEY_COLOR_STANDARD)) decoded.getInteger(MediaFormat.KEY_COLOR_STANDARD)
                else Format.NO_VALUE
            }.getOrDefault(Format.NO_VALUE)
            val outTransfer = runCatching {
                if (decoded.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) decoded.getInteger(MediaFormat.KEY_COLOR_TRANSFER)
                else Format.NO_VALUE
            }.getOrDefault(Format.NO_VALUE)
            if (outStandard == C.COLOR_SPACE_BT2020 ||
                outTransfer == C.COLOR_TRANSFER_ST2084 ||
                outTransfer == C.COLOR_TRANSFER_HLG) return false
        }
        return true
    }

    fun streamerPeriodNs(frameRate: Float): Long = when {
        frameRate == Format.NO_VALUE.toFloat() || !frameRate.isFinite() || frameRate <= 0f -> 41_708_333L
        abs(frameRate - 24f) < 0.01f -> 41_666_667L
        abs(frameRate - 24000f / 1001f) < 0.01f -> 41_708_333L
        else -> (1_000_000_000.0 / frameRate.coerceIn(12f, 60f)).toLong()
    }

    /** Aspect-preserving even-sized viewport [x, y, width, height] inside the 3840x2160 output surface. */
    fun streamerOutputViewport(
        srcWidth: Int,
        srcHeight: Int,
        pixelAspect: Float = 1f,
        dstWidth: Int = 3840,
        dstHeight: Int = 2160
    ): IntArray {
        val safePar = if (pixelAspect.isFinite() && pixelAspect > 0f) pixelAspect.toDouble() else 1.0
        val displayW = srcWidth.coerceAtLeast(1).toDouble() * safePar
        val displayH = srcHeight.coerceAtLeast(1).toDouble()
        val srcAspect = displayW / displayH
        val dstAspect = dstWidth.toDouble() / dstHeight.toDouble()
        if (abs(srcAspect - dstAspect) < 0.005) return intArrayOf(0, 0, dstWidth, dstHeight)
        return if (srcAspect > dstAspect) {
            val h = ((dstWidth / srcAspect).roundToInt().coerceIn(2, dstHeight)) and 1.inv()
            val y = ((dstHeight - h) / 2) and 1.inv()
            intArrayOf(0, y, dstWidth, h)
        } else {
            val w = ((dstHeight * srcAspect).roundToInt().coerceIn(2, dstWidth)) and 1.inv()
            val x = ((dstWidth - w) / 2) and 1.inv()
            intArrayOf(x, 0, w, dstHeight)
        }
    }

    /** Eligibility for Mac 4K HDR assist: supports both H.264 and H.265 SDR streams (720p–1080p, 12–120fps). */
    fun macVideo(format: Format): Boolean {
        val mime = format.sampleMimeType
        if ((mime != MimeTypes.VIDEO_H264 && mime != MimeTypes.VIDEO_H265) || !clear(format) ||
            format.width !in 640..1920 || format.height !in 360..1080 || format.rotationDegrees != 0 ||
            format.pixelWidthHeightRatio != 1f || ColorInfo.isTransferHdr(format.colorInfo)
        ) return false
        val rate = format.frameRate
        if (rate != Format.NO_VALUE.toFloat() && (!rate.isFinite() || rate < 12f || rate > 120f)) return false
        format.colorInfo?.let {
            if (it.colorSpace == C.COLOR_SPACE_BT2020 ||
                (it.colorTransfer != Format.NO_VALUE && it.colorTransfer != C.COLOR_TRANSFER_SDR)) return false
            if (mime == MimeTypes.VIDEO_H264 &&
                ((it.lumaBitdepth != Format.NO_VALUE && it.lumaBitdepth != 8) ||
                    (it.chromaBitdepth != Format.NO_VALUE && it.chromaBitdepth != 8))) return false
        }
        return hasAnnexBParameterSets(format.initializationData, mime == MimeTypes.VIDEO_H265)
    }

    fun macRateToken(frameRate: Float): Int {
        if (frameRate == Format.NO_VALUE.toFloat() || !frameRate.isFinite() || frameRate <= 0f) return 1001
        if (abs(frameRate - 24f) < 0.005f) return 1000
        if (abs(frameRate - 24000f / 1001f) < 0.005f) return 1001
        return (frameRate * 1000f).roundToInt().coerceIn(12000, 120000)
    }

    private fun hasAnnexBParameterSets(initData: List<ByteArray>, hevc: Boolean): Boolean {
        if (initData.isEmpty()) return false
        var hasVps = false
        var hasSps = false
        var hasPps = false
        for (buf in initData) {
            var i = 0
            while (i + 3 < buf.size) {
                if (buf[i].toInt() == 0 && buf[i + 1].toInt() == 0) {
                    val sc = when {
                        buf[i + 2].toInt() == 1 -> 3
                        i + 4 < buf.size && buf[i + 2].toInt() == 0 && buf[i + 3].toInt() == 1 -> 4
                        else -> 0
                    }
                    if (sc > 0 && i + sc < buf.size) {
                        val b0 = buf[i + sc].toInt() and 0xFF
                        if (hevc) {
                            when ((b0 shr 1) and 0x3F) {
                                32 -> hasVps = true
                                33 -> hasSps = true
                                34 -> hasPps = true
                            }
                        } else {
                            when (b0 and 0x1F) {
                                7 -> hasSps = true
                                8 -> hasPps = true
                            }
                        }
                        i += sc
                        continue
                    }
                }
                i++
            }
        }
        return if (hevc) hasVps && hasSps && hasPps else hasSps && hasPps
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
