package com.jing.sakura.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@UnstableApi
class RealtekRenderersTest {
    private fun format(hex: String) = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264)
        .setWidth(1920).setHeight(1080).setFrameRate(23.976f)
        .setInitializationData(listOf(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())).build()

    @Test fun restrictsWorkaroundToFullReferenceBufferAvc() {
        val high = "67640033ac720440780227e5c04400000fa40002ee023c60c61180"
        val sample = format("00000001$high")
        assertTrue(sample.needsAvcWorkaround())
        assertTrue(format("000001$high").needsAvcWorkaround())
        assertFalse(format("0000000167640032ac562c0780227e5c04400000fa40002ee003c60c62e0").needsAvcWorkaround())
        assertFalse(format("0000000167640029acd940780227e5c04400000fa40002ee003c60c658").needsAvcWorkaround())
        assertFalse(sample.buildUpon().setFrameRate(60f).build().needsAvcWorkaround())
        assertFalse(sample.buildUpon().setHeight(2160).setWidth(3840).build().needsAvcWorkaround())
        assertFalse(sample.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).build().needsAvcWorkaround())
        assertFalse(format("00000167640033ff").needsAvcWorkaround())
        assertFalse(format("").needsAvcWorkaround())
    }
}
