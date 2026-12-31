package com.jing.sakura.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class EnglishPlaybackQualityTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun video(height: Int, bitrate: Int) = Format.Builder()
        .setSampleMimeType(MimeTypes.VIDEO_H264).setWidth(height * 16 / 9).setHeight(height)
        .setAverageBitrate(bitrate).setFrameRate(24f).build()

    private fun select(vararg videos: Format, english: Boolean = true, decoderLimit: Int = 2160): List<Int> {
        val renderer = object : RendererCapabilities {
            override fun getName() = "Test video decoder"
            override fun getTrackType() = C.TRACK_TYPE_VIDEO
            override fun supportsMixedMimeTypeAdaptation() = RendererCapabilities.ADAPTIVE_SEAMLESS
            override fun supportsFormat(format: Format) = RendererCapabilities.create(
                if (format.height <= decoderLimit) C.FORMAT_HANDLED else C.FORMAT_EXCEEDS_CAPABILITIES,
                RendererCapabilities.ADAPTIVE_SEAMLESS, RendererCapabilities.TUNNELING_NOT_SUPPORTED)
        }
        val selector = episodeSelector(context, allowUhd = true)
        selector.init({}, DefaultBandwidthMeter.Builder(context).setInitialBitrateEstimate(120_000L).build())
        try {
            val params = selector.buildUponParameters().setViewportSize(1280, 720, false)
                .setMaxVideoSize(1280, 720).setMaxVideoBitrate(2_500_000)
            if (english) params.englishPlayback()
            selector.setParameters(params)
            if (english) assertEquals(listOf("en"), selector.parameters.preferredTextLanguages)
            val tracks = selector.selectTracks(arrayOf(renderer), TrackGroupArray(TrackGroup(*videos)),
                MediaSource.MediaPeriodId("episode"), Timeline.EMPTY).selections.single()!!
            return (0 until tracks.length()).map { tracks.getFormat(it).height }
        } finally {
            selector.release()
        }
    }

    @Test fun lowBandwidthAndSmallPreviewStillSelectOnlyFullHd() {
        assertEquals(listOf(1080), select(video(360, 300_000), video(720, 1_800_000),
            video(1080, 10_000_000), video(2160, 20_000_000)))
    }

    @Test fun resolutionTakesPriorityOverBitrate() {
        assertEquals(listOf(1080), select(video(720, 5_000_000), video(1080, 3_000_000)))
    }

    @Test fun missingOrUnsupportedFullHdUsesBestPlayableTrack() {
        val low = video(360, 300_000)
        val hd = video(720, 1_800_000)
        assertEquals(listOf(720), select(low, hd))
        assertEquals(listOf(720), select(low, hd, video(1080, 4_000_000), decoderLimit = 720))
        assertEquals(listOf(360), select(low))
    }

    @Test fun otherPreviewsRemainAdaptive() {
        val tracks = select(video(360, 300_000), video(720, 1_800_000), video(1080, 4_000_000), english = false)
        assertTrue(tracks.size == 2 && tracks.toSet() == setOf(360, 720))
    }
}
