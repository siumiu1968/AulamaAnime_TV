package com.jing.sakura.player.sr

import org.junit.Assert.*
import org.junit.Test

class SrTimingTest {
    @Test fun prerollDoesNotStartAudioBeforeTwoSubmissions() {
        val clock = SrTiming()
        clock.onInput(100)
        assertFalse(clock.prime(27, false, 1080))
        assertTrue(clock.prime(28, false, 1180))
        assertFalse(clock.ready)
        clock.onQueued(0, 1180)
        assertFalse(clock.ready)
        clock.onQueued(41708, 1181)
        assertTrue(clock.ready)
        assertTrue(clock.canSend(400_000, 0))
        assertFalse(clock.canSend(400_001, 0))
        assertTrue(clock.canSend(400_001, 41_708))
        assertTrue(clock.prime(0, false, 8181))
        assertTrue(SrTiming().prime(1, true, 0))
    }

    @Test fun stalledHardwareInputTimesOutEvenIfAudioIsWaiting() {
        val clock = SrTiming()
        assertTrue(clock.prime(28, false, 500))
        clock.onQueued(0, 525)
        clock.checkProgress(0, 3999, false)
        assertTrue(runCatching { clock.checkProgress(0, 4000, false) }.isFailure)
    }

    @Test fun onlyAllowTestedRealtekModel() {
        assertTrue(SrSupport.isTarget(34, "rtd2885p", "C3APRO"))
        assertTrue(SrSupport.isTarget(34, "RTD2885P", "C3A Pro"))
        assertFalse(SrSupport.isTarget(34, "rtd2885p", "C3A"))
        assertFalse(SrSupport.isTarget(34, "generic", "C3APRO"))
        assertFalse(SrSupport.isTarget(33, "rtd2885p", "C3APRO"))
    }

    @Test fun onlySustainedLagTriggersFallback() {
        val clock = running()
        clock.checkProgress(380_000, 2000, true)
        clock.checkProgress(430_000, 2249, true)
        clock.onQueued(452_000, 2250)
        clock.checkProgress(500_000, 2400, true)
        clock.checkProgress(900_000, 2500, true)
        assertTrue(runCatching { clock.checkProgress(960_000, 2750, true) }.isFailure)
    }

    @Test fun pausedTimeDoesNotCountTowardsStalls() {
        val clock = running()
        clock.checkProgress(48_000, 10_000, false)
        clock.checkProgress(48_000, 220_000, false)
        clock.checkProgress(48_000, 220_005, true)
        assertTrue(runCatching { clock.checkProgress(48_050, 223_501, true) }.isFailure)
    }

    @Test fun stalledPrerollTimesOutButAnEmptyNetworkQueueDoesNotStartItsTimer() {
        val clock = SrTiming()
        assertFalse(clock.prime(0, false, 12_000))
        clock.onInput(12_001)
        assertFalse(clock.prime(10, false, 20_000))
        assertTrue(runCatching { clock.prime(10, false, 20_001) }.isFailure)
    }

    @Test fun networkWaitDoesNotConsumeThePrerollBudget() {
        val clock = SrTiming()
        clock.onInput(0)
        assertFalse(clock.prime(9, false, 3_000, waitingForSource = true))
        assertFalse(clock.prime(9, false, 27_000, waitingForSource = true))
        clock.onInput(28_000)
        assertFalse(clock.prime(25, false, 31_000))
        assertTrue(clock.prime(28, false, 35_000))
    }

    @Test fun cadenceUsesInputTimestampsEvenWhenTheManifestOmitsFrameRate() {
        for (duration in listOf(1_000_000L, 1_001_000L)) {
            val timing = SrCadence()
            assertTrue((0L until 1000).all { timing.accept(it * duration / 24 - 41708L) })
        }
        val source25 = SrCadence()
        assertFalse((0L until 12).all { source25.accept(it * 40000) })
        val source30 = SrCadence()
        assertFalse((0L until 12).all { source30.accept(it * 1_000_000 / 30) })
        val bad = SrCadence()
        assertTrue(bad.accept(0L))
        assertFalse(bad.accept(0L))
        assertFalse(bad.accept(-1L))
    }

    @Test fun macVideoAcceptsH264AndH265SdrAndComputesRateTokens() {
        val h264Config = byteArrayOf(0, 0, 0, 1, 0x67, 0x64, 0, 0x28, 0, 0, 0, 1, 0x68, 0x1F)
        val hevcConfig = byteArrayOf(
            0, 0, 0, 1, 0x40, 0x01, 0x0C,
            0, 0, 0, 1, 0x42, 0x01, 0x01,
            0, 0, 0, 1, 0x44, 0x01, 0xC1.toByte()
        )
        val avc1080 = androidx.media3.common.Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.VIDEO_H264)
            .setWidth(1920).setHeight(1080).setFrameRate(23.976f)
            .setInitializationData(listOf(h264Config)).build()
        val hevc1080 = androidx.media3.common.Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.VIDEO_H265)
            .setWidth(1920).setHeight(1080).setFrameRate(24f)
            .setInitializationData(listOf(hevcConfig)).build()
        val hevc720 = androidx.media3.common.Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.VIDEO_H265)
            .setWidth(1280).setHeight(720).setFrameRate(29.97f)
            .setInitializationData(listOf(hevcConfig)).build()
        val alreadyHdr = hevc1080.buildUpon()
            .setColorInfo(androidx.media3.common.ColorInfo.Builder()
                .setColorSpace(androidx.media3.common.C.COLOR_SPACE_BT2020)
                .setColorTransfer(androidx.media3.common.C.COLOR_TRANSFER_ST2084).build())
            .build()
        val native4k = hevc1080.buildUpon().setWidth(3840).setHeight(2160).build()

        assertTrue(SrSupport.macVideo(avc1080))
        assertTrue(SrSupport.macVideo(hevc1080))
        assertTrue(SrSupport.macVideo(hevc720))
        assertFalse(SrSupport.macVideo(alreadyHdr))
        assertFalse(SrSupport.macVideo(native4k))

        assertEquals(1000, SrSupport.macRateToken(24f))
        assertEquals(1001, SrSupport.macRateToken(23.976f))
        assertEquals(1001, SrSupport.macRateToken(androidx.media3.common.Format.NO_VALUE.toFloat()))
        assertEquals(25000, SrSupport.macRateToken(25f))
        assertEquals(29970, SrSupport.macRateToken(29.97f))
        assertEquals(60000, SrSupport.macRateToken(60f))
    }

    private fun running() = SrTiming().apply {
        onInput(0)
        prime(28, false, 1100)
        onQueued(0, 1100)
        onQueued(41_708, 1101)
        onDisplayed(1150)
    }
}
