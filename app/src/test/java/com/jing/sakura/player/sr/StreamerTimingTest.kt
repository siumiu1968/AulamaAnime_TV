package com.jing.sakura.player.sr

import androidx.media3.common.C
import androidx.media3.common.Format
import com.jing.sakura.player.Tv4kMode
import org.junit.Assert.*
import org.junit.Test

class StreamerTimingTest {
    private val period = 41_708_333L

    @Test fun targetAndRateAreRestrictedToTheMeasuredInputs() {
        assertTrue(SrSupport.isStreamer(34, "Google", "Google TV Streamer"))
        assertFalse(SrSupport.isStreamer(33, "Google", "Google TV Streamer"))
        assertFalse(SrSupport.isStreamer(34, "Google", "Chromecast"))
        assertFalse(SrSupport.isStreamer(34, "Other", "Google TV Streamer"))
        assertFalse(SrSupport.isStreamer(34, "Realtek", "C3APRO"))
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
                assertEquals(Tv4kMode.QUALITY, budget.sample(frame.dueNs - stamp, period, queue.consumeDrop(), 0))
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

    @Test fun briefLoadIsAbsorbedAndPersistentLoadRevertsToSource() {
        val budget = StreamerBudget(Tv4kMode.QUALITY)
        fun tick(lead: Long = 2 * period, dropped: Boolean = false) =
            budget.sample(lead, period, dropped, 0)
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

    @Test fun hotBoxBacksOffAndSeekingDoesNotRestoreAHeavierFilter() {
        val budget = StreamerBudget(Tv4kMode.QUALITY)
        assertEquals(Tv4kMode.FAST, budget.sample(period * 2, period, false, 2))
        budget.resume()
        repeat(12) { assertEquals(Tv4kMode.FAST, budget.sample(0, period, false, 0)) }
        assertEquals(Tv4kMode.OFF, budget.sample(period * 2, period, false, 3))
        assertEquals(Tv4kMode.OFF, budget.sample(period * 2, period, false, 0))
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
}
