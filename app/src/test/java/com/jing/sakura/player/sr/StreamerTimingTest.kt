package com.jing.sakura.player.sr

import androidx.media3.common.C
import androidx.media3.common.Format
import com.jing.sakura.player.Tv4kMode
import org.junit.Assert.*
import org.junit.Test

class StreamerTimingTest {
    private val period = 41_708_333L

    private class Playback(initial: Tv4kMode = Tv4kMode.QUALITY, val periodNs: Long = 41_708_333L) {
        val budget = StreamerBudget(initial)
        private var nowNs = 0L

        fun tick(lead: Long = 2 * periodNs, dropped: Boolean = false, thermal: Int = 0,
                 elapsedNs: Long = periodNs): Tv4kMode {
            nowNs += elapsedNs
            return budget.sample(lead, periodNs, dropped, thermal, nowNs / 1_000_000)
        }

        fun expectRecoveryAfter(seconds: Int) {
            val start = (nowNs + periodNs) / 1_000_000
            while ((nowNs + periodNs) / 1_000_000 - start < seconds * 1000L) {
                assertEquals(Tv4kMode.BALANCED, tick())
            }
            assertEquals(Tv4kMode.QUALITY, tick())
        }
    }

    @Test fun targetAndRateAreRestrictedToTheMeasuredInputs() {
        assertTrue(SrSupport.isStreamer(34, "Google", "Google TV Streamer"))
        assertFalse(SrSupport.isStreamer(33, "Google", "Google TV Streamer"))
        assertFalse(SrSupport.isStreamer(34, "Google", "Chromecast"))
        assertFalse(SrSupport.isStreamer(34, "Other", "Google TV Streamer"))
        assertFalse(SrSupport.isStreamer(34, "Realtek", "Android TV"))
        for (fps in listOf(24f, 23.976f, 24000f / 1001, Format.NO_VALUE.toFloat()))
            assertTrue(SrSupport.supportedRate(fps))
        for (fps in listOf(0f, 23.98f, 25f, 29.97f, 30f, 60f, Float.NaN))
            assertFalse(SrSupport.supportedRate(fps))
    }

    @Test fun colourNeedsPositiveEvidenceAndNoConflicts() {
        val missing = Format.NO_VALUE
        for (required in listOf(C.COLOR_SPACE_BT709, C.COLOR_TRANSFER_SDR, C.COLOR_RANGE_LIMITED)) {
            assertTrue(SrSupport.compatible(required, missing, required))
            assertTrue(SrSupport.compatible(missing, required, required))
            assertTrue(SrSupport.compatible(required, required, required))
            assertFalse(SrSupport.compatible(missing, missing, required))
            assertFalse(SrSupport.compatible(0, 0, required))
        }
        for (hdr in listOf(C.COLOR_TRANSFER_ST2084, C.COLOR_TRANSFER_HLG)) {
            assertFalse(SrSupport.compatible(hdr, C.COLOR_TRANSFER_SDR, C.COLOR_TRANSFER_SDR))
            assertFalse(SrSupport.compatible(C.COLOR_TRANSFER_SDR, hdr, C.COLOR_TRANSFER_SDR))
        }
        assertFalse(SrSupport.compatible(C.COLOR_SPACE_BT709, C.COLOR_SPACE_BT2020, C.COLOR_SPACE_BT709))
        assertFalse(SrSupport.compatible(C.COLOR_RANGE_FULL, C.COLOR_RANGE_LIMITED, C.COLOR_RANGE_LIMITED))
    }

    @Test fun anHourOfBothCadencesPreservesEachDeadlineWithoutDrift() {
        for (denominator in listOf(1000, 1001)) {
            val cadence = SrCadence()
            val queue = StreamerFrames()
            val budget = StreamerBudget(Tv4kMode.QUALITY)
            val total = 61 * 60 * 24_000 / denominator
            repeat(total) { index ->
                val ptsUs = index * 1_000_000L * denominator / 24_000
                assertTrue(cadence.accept(ptsUs))
                assertEquals(index >= 7, cadence.verified)
                val due = 100_000_000L + ptsUs * 1000
                val stamp = queue.submit(due - 78_000_000, due)
                val frame = checkNotNull(queue.take(stamp))
                assertEquals(due, frame.dueNs)
                assertEquals(Tv4kMode.QUALITY, budget.sample(frame.dueNs - stamp, period,
                    queue.consumeDrop(), 0, stamp / 1_000_000))
            }
        }
    }

    @Test fun staleFramesAfterSeekCannotConsumeNewDeadlines() {
        val queue = StreamerFrames()
        val old = queue.submit(1, 80)
        val stale = checkNotNull(queue.take(old))
        val delayed = queue.submit(2, 120)
        queue.reset()
        assertNotEquals(stale.generation, queue.generation)
        val current = queue.submit(2, 160)
        assertTrue(current > delayed)
        assertNull(queue.take(delayed))
        assertEquals(160L, queue.take(current)?.dueNs)
        assertFalse(queue.consumeDrop())
        assertNull(queue.take(current))
    }

    @Test fun coalescedAndExpiredFramesAreCountedOnce() {
        val queue = StreamerFrames()
        val first = queue.submit(1, 100)
        val second = queue.submit(2, 140)
        assertEquals(140L, queue.take(second)?.dueNs)
        assertTrue(queue.consumeDrop())
        assertFalse(queue.consumeDrop())
        assertNull(queue.take(first))
        repeat(9) { queue.submit(10L + it, 200L + it) }
        assertNull(queue.take(10))
        assertTrue(queue.consumeDrop())
        assertEquals(201L, queue.take(11)?.dueNs)
        queue.markDrop()
        assertTrue(queue.consumeDrop())
        queue.reset()
        assertFalse(queue.consumeDrop())
    }

    @Test fun smallTimingDipsAreToleratedAtBothFrameRates() {
        for (ns in listOf(period, 41_666_667L)) with(Playback(periodNs = ns)) {
            repeat(30) { tick() }
            repeat(100) {
                assertEquals(Tv4kMode.QUALITY, tick(40_859_000))
                assertEquals(Tv4kMode.QUALITY, tick(ns))
            }
            repeat(7) { assertEquals(Tv4kMode.QUALITY, tick(40_859_000)) }
            assertEquals(Tv4kMode.BALANCED, tick(40_859_000))
        }
    }

    @Test fun sparseFramesDoNotDemandMoreLeadThanTheRendererCanProvide() {
        for (periodNs in listOf(83_333_333L, 66_666_667L, 50_000_000L)) with(Playback(periodNs = periodNs)) {
            repeat(120) { assertEquals(Tv4kMode.QUALITY, tick(48_000_000L)) }
            repeat(2) { tick(dropped = true) }
            assertEquals(Tv4kMode.BALANCED, budget.mode)
            repeat(450) { tick(58_000_000L) }
            assertEquals(Tv4kMode.QUALITY, budget.mode)
        }
    }

    @Test fun healthyBalancedPlaybackCanRetryDespiteIsolatedSchedulingJitter() = with(Playback()) {
        repeat(30) { tick() }
        repeat(2) { tick(dropped = true) }
        repeat(470) { i ->
            assertEquals(Tv4kMode.BALANCED, tick(if (i % 90 == 0) 40_500_000L else 68_000_000L))
        }
        repeat(60) { tick(68_000_000L) }
        assertEquals(Tv4kMode.QUALITY, budget.mode)
    }

    @Test fun variableCadenceAndBriefJitterCannotDisableOverloadProtection() = with(Playback()) {
        repeat(30) { tick() }
        repeat(2) { tick(dropped = true) }
        repeat(1200) { i ->
            val lead = if (i % 2 == 0) 39_000_000L else 68_000_000L
            assertEquals(Tv4kMode.BALANCED, tick(lead))
        }
        repeat(30) { tick(12_000_000L) }
        assertEquals(Tv4kMode.FAST, budget.mode)
    }

    @Test fun onlyAutomaticBalancedRetriesWithCappedBackoff() {
        for (ns in listOf(period, 41_666_667L)) with(Playback(periodNs = ns)) {
            repeat(30) { tick() }
            for (seconds in listOf(20, 40, 80, 160, 300, 300)) {
                // Even the first frames after a retry retain the dropped-frame guard.
                assertEquals(Tv4kMode.QUALITY, tick(dropped = true))
                assertEquals(Tv4kMode.BALANCED, tick(dropped = true))
                expectRecoveryAfter(seconds)
            }
        }
        for (manual in listOf(Tv4kMode.BALANCED, Tv4kMode.FAST)) with(Playback(manual)) {
            repeat(8_000) { assertEquals(manual, tick()) }
        }
    }

    @Test fun recoveryNeedsContinuousCoolPlaybackAndSeeksDoNotResetBackoff() = with(Playback()) {
        repeat(30) { tick() }
        assertEquals(Tv4kMode.BALANCED, tick(-3 * period))
        fun shortRun() = repeat(360) { assertEquals(Tv4kMode.BALANCED, tick()) }
        shortRun()
        assertEquals(Tv4kMode.BALANCED, tick(elapsedNs = 60_000_000_000L))
        shortRun()
        tick(thermal = 1)
        shortRun()
        tick(dropped = true)
        shortRun()
        repeat(2) { tick(lead = period) } // Repeated dips must restart the recovery window.
        shortRun()
        budget.resume()
        expectRecoveryAfter(20)
        repeat(3) { assertEquals(Tv4kMode.QUALITY, tick(period / 2)) }
        assertEquals(Tv4kMode.BALANCED, tick(period / 2))
        shortRun()
        budget.resume()
        expectRecoveryAfter(40)
    }

    @Test fun briefLoadIsAbsorbedAndPersistentLoadRevertsToSource() = with(Playback()) {
        assertEquals(29, budget.mode.streamerFilter)
        repeat(30) { tick() }
        tick(0, true)
        repeat(30) { assertEquals(Tv4kMode.QUALITY, tick()) }
        for (expected in listOf(12, 11, 0)) {
            val before = budget.mode
            repeat(80) { if (budget.mode == before) tick(0) }
            assertEquals(expected, budget.mode.streamerFilter)
            repeat(100) { assertEquals(expected, tick().streamerFilter) }
        }
        assertEquals(Tv4kMode.OFF, budget.mode)
        assertEquals(0, Tv4kMode.RESOURCE_SAVER.streamerFilter)
    }

    @Test fun hotBoxBacksOffAndSeekingDoesNotRestoreAHeavierFilter() = with(Playback()) {
        assertEquals(Tv4kMode.FAST, tick(thermal = 2))
        budget.resume()
        repeat(12) { assertEquals(Tv4kMode.FAST, tick(0)) }
        repeat(8_000) { assertEquals(Tv4kMode.FAST, tick()) }
        assertEquals(Tv4kMode.OFF, tick(thermal = 3))
        assertEquals(Tv4kMode.OFF, tick())
    }

    @Test fun stalledOutputRecoversEvenWhenTheDecoderStopsSubmitting() {
        val progress = StreamerProgress()
        assertFalse(progress.stalled(10_000, true))
        progress.submit(1)
        assertFalse(progress.stalled(11_000, true))
        assertFalse(progress.stalled(13_499, true))
        assertTrue(progress.stalled(13_500, true))
        progress.present(1)
        assertFalse(progress.stalled(100_000, true))
        progress.submit(2)
        assertFalse(progress.stalled(100_100, true))
        assertFalse(progress.stalled(110_100, false))
        assertFalse(progress.stalled(500_100, true))
        progress.reset()
        progress.present(2)
        assertFalse(progress.stalled(800_000, true))
        progress.submit(3)
        assertFalse(progress.stalled(800_001, true))
        assertTrue(progress.stalled(802_501, true))
    }

    @Test fun streamerVideoAcceptsHevcAvcVp9Av1SdrAndRejectsHdrOrNative4k() {
        val hevc1080 = Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.VIDEO_H265)
            .setWidth(1920).setHeight(1080).setFrameRate(23.976f).build()
        val avc720 = Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.VIDEO_H264)
            .setWidth(1280).setHeight(720).setFrameRate(29.97f).build()
        val av1Movie = Format.Builder()
            .setSampleMimeType(androidx.media3.common.MimeTypes.VIDEO_AV1)
            .setWidth(1920).setHeight(800).setFrameRate(24f).build()
        val hdr10 = hevc1080.buildUpon()
            .setColorInfo(androidx.media3.common.ColorInfo.Builder()
                .setColorSpace(C.COLOR_SPACE_BT2020)
                .setColorTransfer(C.COLOR_TRANSFER_ST2084).build())
            .build()
        val native4k = hevc1080.buildUpon().setWidth(3840).setHeight(2160).build()

        assertTrue(SrSupport.streamerVideo(hevc1080))
        assertTrue(SrSupport.streamerVideo(avc720))
        assertTrue(SrSupport.streamerVideo(av1Movie))
        assertFalse(SrSupport.streamerVideo(hdr10))
        assertFalse(SrSupport.streamerVideo(native4k))

        assertArrayEquals(intArrayOf(0, 0, 3840, 2160), SrSupport.streamerOutputViewport(1920, 1080))
        assertArrayEquals(intArrayOf(0, 0, 3840, 2160), SrSupport.streamerOutputViewport(1280, 720))
        assertArrayEquals(intArrayOf(0, 280, 3840, 1600), SrSupport.streamerOutputViewport(1920, 800))
        assertArrayEquals(intArrayOf(480, 0, 2880, 2160), SrSupport.streamerOutputViewport(1440, 1080))

        assertEquals(41_666_667L, SrSupport.streamerPeriodNs(24f))
        assertEquals(41_708_333L, SrSupport.streamerPeriodNs(23.976f))
        assertEquals(33_333_333L, SrSupport.streamerPeriodNs(30f))
    }

    @Test fun streamerCadenceAcceptsStandardAndVfrFrameRates() {
        for (stepUs in listOf(41_708L, 40_000L, 33_333L, 16_667L)) {
            val cadence = StreamerCadence()
            repeat(8) { i -> cadence.accept(i * stepUs) }
            assertTrue("expected verified for step=$stepUs", cadence.verified)
        }
        // VFR transition (24fps -> 30fps OP/ED) stays verified without failing
        val vfr = StreamerCadence()
        var pts = 0L
        repeat(8) { pts += 41_708L; vfr.accept(pts) }
        assertTrue(vfr.verified)
        repeat(8) { pts += 33_333L; vfr.accept(pts) }
        assertTrue(vfr.verified)
        assertTrue(vfr.periodNs in 33_000_000L..34_000_000L)
    }
}
