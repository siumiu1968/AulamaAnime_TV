package com.jing.sakura.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSmoothScrubberTest {
    private val duration = 24 * 60_000L

    @Test fun shortTapGlidesSmoothlyOverFramesWhileCommittingImmediately() {
        val scrubber = PlaybackSmoothScrubber()
        val start = scrubber.onKeyDown(1, 100, 100, 0, 60_000L, duration, nowMs = 100L)
        assertEquals(60_000L, start.visualPositionMs)
        assertEquals(65_000L, start.commitSeekMs)
        assertTrue(start.keepAnimating)
        scrubber.onKeyUp(1, 0, 140L, nowMs = 140L)

        val positions = mutableListOf(start.visualPositionMs)
        var t = 100L
        repeat(10) {
            t += 16L
            val f = scrubber.onFrame(t) ?: return@repeat
            assertNull(f.commitSeekMs)
            positions += f.visualPositionMs
        }
        assertTrue(positions.size >= 7)
        assertEquals(65_000L, positions.last())
        for (i in 1 until positions.size) {
            assertTrue("monotonic tap glide", positions[i] >= positions[i - 1])
        }
    }

    @Test fun continuousHoldGlidesAt60FpsAcceleratesSmoothlyAndStopsCrisplyOnRelease() {
        val scrubber = PlaybackSmoothScrubber()
        scrubber.onKeyDown(1, 1_000L, 1_000L, 0, 100_000L, duration, nowMs = 1_000L)
        // Enter native hold
        val holdStart = scrubber.onKeyDown(1, 1_000L, 1_250L, 1, 105_000L, duration, nowMs = 1_250L)
        assertTrue(holdStart.keepAnimating)
        assertTrue(scrubber.isHolding)

        val deltas = mutableListOf<Long>()
        val commits = mutableListOf<Long>()
        var prevPos = scrubber.currentVisualPositionMs
        var t = 1_250L
        var repeat = 1
        repeat(180) { frame -> // 3 seconds at ~60fps
            t += 16L
            if (frame % 3 == 0) {
                repeat++
                scrubber.onKeyDown(1, 1_000L, t, repeat, prevPos, duration, nowMs = t)
            }
            val out = scrubber.onFrame(t)!!
            assertTrue(out.keepAnimating)
            val delta = out.visualPositionMs - prevPos
            assertTrue("each 16ms frame advances smoothly (got $delta)", delta in 100L..3_200L)
            deltas += delta
            out.commitSeekMs?.let { commits += it }
            prevPos = out.visualPositionMs
        }
        // Velocity smoothly accelerates (end frames move faster than initial frames)
        assertTrue(deltas.last() > deltas.first() * 2)
        // Zero mid-hold decoder flushes so the progress bar stays locked at 60fps without BUFFERING stalls
        assertTrue("expected zero mid-hold commits, got ${commits.size}", commits.isEmpty())

        // Release stops immediately with zero overshoot and flushes ONE exact final seek
        val released = scrubber.onKeyUp(1, 0, t + 8L, nowMs = t + 8L)
        assertNotNull(released)
        assertFalse(released!!.keepAnimating)
        assertEquals(prevPos, released.visualPositionMs)
        assertEquals(prevPos, released.commitSeekMs)
    }

    @Test fun cecPulseBurstGlidesContinuouslyBetweenPulsesAndStopsAfterGrace() {
        val scrubber = PlaybackSmoothScrubber()
        var t = 500L
        // 3 CEC pulses (each DOWN+UP) enter continuous glide
        for (i in 0 until 3) {
            scrubber.onKeyDown(-1, t, t, 0, 600_000L, duration, nowMs = t)
            scrubber.onKeyUp(-1, 0, t + 30L, nowMs = t + 30L)
            t += 180L
        }
        assertTrue(scrubber.isHolding)
        val before = scrubber.currentVisualPositionMs
        val mid = scrubber.onFrame(t + 16L)!!
        assertTrue(mid.visualPositionMs < before)
        assertTrue(mid.keepAnimating)

        // After pulses stop beyond grace window, hold stops cleanly
        val stopped = scrubber.onFrame(t + PlaybackSmoothScrubber.CEC_RELEASE_GRACE_MS + 50L)!!
        assertFalse(stopped.keepAnimating)
        assertFalse(scrubber.isHolding)
    }

    @Test fun physicalHoldTransitionsSeamlesslyWithoutWaitingForOsKeyRepeat() {
        val scrubber = PlaybackSmoothScrubber()
        scrubber.onKeyDown(1, 1_000L, 1_000L, 0, 100_000L, duration, nowMs = 1_000L)
        var t = 1_000L
        var prev = 100_000L
        repeat(60) { // ~960ms held down with zero repeatCount events
            t += 16L
            val out = scrubber.onFrame(t)!!
            assertTrue(out.keepAnimating)
            assertTrue(out.visualPositionMs >= prev)
            prev = out.visualPositionMs
        }
        assertTrue("engaged smooth hold", scrubber.isHolding)
        assertTrue("glided well past initial tap step (got $prev)", prev > 115_000L)
        val up = scrubber.onKeyUp(1, 0, t + 10L, nowMs = t + 10L)!!
        assertFalse(up.keepAnimating)
        assertFalse(scrubber.isHolding)
        assertEquals(prev, up.visualPositionMs)
        assertEquals(prev, up.commitSeekMs)
    }

    @Test fun danmakuSmoothClockInterpolatesBetweenCoarsePlayerTicksAndSnapsOnSeek() {
        val clock = DanmakuSmoothClock()
        assertEquals(10_000L, clock.sample(10_000L, 1_000_000_000L, running = true))
        // Player clock hasn't ticked yet after 16ms and 33ms -> smooth monotonic interpolation
        val f1 = clock.sample(10_000L, 1_016_666_667L, running = true)
        val f2 = clock.sample(10_000L, 1_033_333_333L, running = true)
        assertTrue("f1=$f1", f1 in 10_016L..10_018L)
        assertTrue("f2=$f2", f2 in 10_032L..10_035L)
        // Backward seek snaps immediately
        assertEquals(4_000L, clock.sample(4_000L, 1_050_000_000L, running = true))
        // Pause freezes exactly at player position
        assertEquals(4_000L, clock.sample(4_000L, 1_500_000_000L, running = false))
    }
}
