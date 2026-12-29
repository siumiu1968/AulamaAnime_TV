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

    @Test fun heldDirectionsRequestThrottledPicturesUntilTheExactTargetIsSelected() {
        for (direction in listOf(-1, 1)) {
            val scrub = PlaybackSmoothScrubber()
            scrub.onKeyDown(direction, 0, 0, 0, 180_000, duration, 0)
            val pictures = mutableListOf<Pair<Long, Long>>()
            for (now in 16L..1_600L step 16L) {
                val frame = requireNotNull(scrub.onFrame(now))
                frame.previewMs?.let {
                    assertEquals(frame.visualPositionMs, it)
                    pictures += now to it
                }
            }
            assertTrue(pictures.size in 6..9)
            for ((a, b) in pictures.zipWithNext()) {
                assertTrue(b.first - a.first >= PlaybackSmoothScrubber.PREVIEW_INTERVAL_MS)
                assertTrue((b.second - a.second) * direction > 0)
            }
            val position = scrub.currentVisualPositionMs
            assertEquals(position, scrub.onKeyUp(direction, 0, 1601, 1601)?.commitSeekMs)
            scrub.freezeSelection()
            assertNull(scrub.onFrame(1_900))
            assertEquals(position, scrub.finishAndConsumeFinalSeek(false, deferred = true))
        }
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

    @Test fun fastCecRemoteDoesNotCoastThroughTheWholeReleaseGraceOnAMovie() {
        val scrubber = PlaybackSmoothScrubber()
        for (t in 0L..4_000L step 16L) {
            if (t % 80L == 0L) {
                scrubber.onKeyDown(1, t, t, 0, 0L, 120 * 60_000L, t)
                scrubber.onKeyUp(1, 0, t + 5L, t + 5L)
            }
            scrubber.onFrame(t)
        }
        val end = scrubber.currentVisualPositionMs
        for (t in 4_016L..4_240L step 16L) scrubber.onFrame(t)
        val target = scrubber.onFrame(4_272L)!!.commitSeekMs!!
        assertEquals(57_600L, target - end) // 80 ms at the 2-hour movie cap
        assertNull(scrubber.onFrame(4_288L))
    }

    @Test fun repeatedDownWithFreshDownTimesCannotResurrectATapAfterLongHold() {
        // A CEC bridge changes downTime with every repeat, without sending intervening UPs.
        val times = listOf(0L, 443L, 755L, 1041L, 1383L, 1673L, 2017L, 2321L, 2645L, 2937L, 3274L, 3564L)
        for (freshDownTime in listOf(true, false)) for (direction in listOf(-1, 1)) {
            val scrub = PlaybackSmoothScrubber()
            val start = 4_373_050L
            var nextFrame = 16L
            fun frameUntil(end: Long) {
                while (nextFrame <= end) {
                    scrub.onFrame(nextFrame)
                    nextFrame += 16L
                }
            }
            times.forEachIndexed { index, time ->
                frameUntil(time)
                scrub.onKeyDown(direction, if (freshDownTime) time else 0L, time, index,
                    start, 6_733_000L, nowMs = time)
            }
            frameUntil(3707L)
            val visible = scrub.currentVisualPositionMs
            assertTrue((visible - start) * direction > 600_000L)
            assertEquals(visible, scrub.onKeyUp(direction, 0, 3707L, 3707L)?.commitSeekMs)
            frameUntil(3878L)
            scrub.freezeSelection()
            frameUntil(4051L)
            assertEquals(visible, scrub.finishAndConsumeFinalSeek(false, deferred = true))
        }
    }

    @Test fun cecConfirmUsesTheDisplayedMoviePositionEvenWithLatePulsesOrRelease() {
        val movie = 6_733_000L
        for (direction in listOf(-1, 1)) for (wait in listOf(0L, 480L)) {
            val scrub = PlaybackSmoothScrubber()
            val start = 3_300_000L
            for (t in 0L..3_840L step 16L) {
                if (t % 192L == 0L) {
                    scrub.onKeyDown(direction, t, t, 0, start, movie, t)
                    scrub.onKeyUp(direction, 0, t + 6, t + 6)
                }
                scrub.onFrame(t)
            }
            for (t in 3_856L..3_840L + wait step 16L) scrub.onFrame(t)
            val selected = scrub.currentVisualPositionMs
            assertTrue((selected - start) * direction > 600_000L)
            scrub.freezeSelection()
            scrub.onKeyDown(direction, 4_330L, 4_330L, 0, start, movie, 4_330L)
            scrub.onKeyUp(direction, 0, 4_360L, 4_360L)
            assertNull(scrub.onFrame(4_380L))
            assertEquals(selected, scrub.finishAndConsumeFinalSeek(cancelled = false, deferred = true))
            assertNull(scrub.finishAndConsumeFinalSeek(cancelled = false, deferred = true))
        }
    }

    @Test fun deferredTapConfirmsTheFullStepAndBackDiscardsIt() {
        val scrub = PlaybackSmoothScrubber()
        for (cancel in listOf(true, false)) {
            scrub.onKeyDown(-1, 100L, 100L, 0, 180_000L, 7_200_000L, 100L)
            scrub.freezeSelection()
            assertEquals(if (cancel) null else 170_000L,
                scrub.finishAndConsumeFinalSeek(cancelled = cancel, deferred = true))
        }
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

    @Test fun episodeAndMovieHoldsReachEitherEdgeBeforeWatchdogAndCommitItOnlyOnce() {
        for (minutes in listOf(24, 120, 180)) for (direction in listOf(-1, 1)) {
            val duration = minutes * 60_000L
            val edge = if (direction == 1) duration else 0L
            val scrubber = PlaybackSmoothScrubber()
            val tap = scrubber.onKeyDown(direction, 0, 0, 0, duration - edge, duration, 0, simpleMotion = true)
            assertTrue(tap.keepAnimating)
            val commits = mutableListOf<Long>()
            for (t in 16L..11_920L step 16L) {
                scrubber.onFrame(t)?.commitSeekMs?.let { commits.add(it) }
            }
            assertEquals(listOf(edge), commits)
            assertNull(scrubber.onKeyUp(direction, 0, 11_930, 11_930)?.commitSeekMs)
            assertNull(scrubber.finishAndConsumeFinalSeek(cancelled = false))
        }
    }

    @Test fun reversingAfterFastMovieScrubRestartsWithOneSmallStep() {
        val scrubber = PlaybackSmoothScrubber()
        val movie = 120 * 60_000L
        scrubber.onKeyDown(1, 0, 0, 0, 0L, movie, 0)
        for (t in 16L..3_200L step 16L) scrubber.onFrame(t)
        val position = scrubber.onKeyUp(1, 0, 3_201, 3_201)!!.visualPositionMs
        val back = scrubber.onKeyDown(-1, 3_202, 3_202, 0, position, movie, 3_202)
        assertEquals(position - 10_000L, back.commitSeekMs)
        assertFalse(scrubber.isHolding)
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
