package com.jing.sakura.player.sr

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.NalUnitUtil
import com.jing.sakura.BuildConfig

@UnstableApi
internal object SrSupport {
    fun isTarget(sdk: Int, hardware: String, model: String) =
        sdk == 34 && hardware.equals("rtd2885p", true) &&
            model.replace(" ", "").equals("C3APRO", true)

    val target: Boolean
        get() = BuildConfig.TV_SR_PACKAGED && isTarget(Build.VERSION.SDK_INT, Build.HARDWARE, Build.MODEL)

    fun resourcesAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31 || !target) return false
        val manager = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val runtime = Runtime.getRuntime()
        return !memory.lowMemory && memory.availMem - memory.threshold > 320L * 1024 * 1024 &&
            runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory() > 64L * 1024 * 1024 &&
            context.getSystemService(PowerManager::class.java).currentThermalStatus <
                PowerManager.THERMAL_STATUS_SEVERE
    }

    fun audio(format: Format?): Boolean = format != null && format.drmInitData == null &&
        format.sampleMimeType == MimeTypes.AUDIO_AAC && format.channelCount == 2 &&
        format.sampleRate == 48_000

    fun video(format: Format): Boolean {
        if (format.sampleMimeType != MimeTypes.VIDEO_H264 || format.drmInitData != null ||
            format.width != 1920 || format.height != 1080 || format.rotationDegrees != 0 ||
            format.pixelWidthHeightRatio != 1f || ColorInfo.isTransferHdr(format.colorInfo) ||
            (format.frameRate != Format.NO_VALUE.toFloat() && format.frameRate !in 23.8f..24.1f)
        ) return false
        format.colorInfo?.let {
            if (it.colorRange == C.COLOR_RANGE_FULL ||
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
                    sps.bitDepthLumaMinus8 == 0 && sps.bitDepthChromaMinus8 == 0 &&
                    sps.colorRange != C.COLOR_RANGE_FULL &&
                    (sps.colorSpace == Format.NO_VALUE || sps.colorSpace == C.COLOR_SPACE_BT709) &&
                    (sps.colorTransfer == Format.NO_VALUE || sps.colorTransfer == C.COLOR_TRANSFER_SDR)
            } catch (_: RuntimeException) {
                false
            }
        }
    }
}
