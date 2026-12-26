package com.jing.sakura.player

import com.jing.sakura.auth.PlaybackSegments
import com.jing.sakura.data.AnimePlayListEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class EnglishPlaybackTimingTest {
    private val primary = "en1:182205:59970:1"
    private val backup = "en2:182205:59970:1"
    private val first = PlaybackSegments(111_000, 199_000, 1_344_000, 1_440_000, episodeLengthMs = 1_450_960)
    private val second = PlaybackSegments(123_040, 213_000, 1_356_040, 1_450_460, episodeLengthMs = 1_450_960)
    private val from = first.copy(offsetMs = -2_000, hasVerifiedOffset = true)
    private val to = second.copy(offsetMs = 10_040, hasVerifiedOffset = true)

    private fun shift(source: PlaybackSegments?, target: PlaybackSegments?, id: String = backup) =
        EnglishPlaybackTiming.adjustedPosition(100_000L, primary, id, target, source)

    @Test fun verifiedOffsetsAreAppliedOnlyOnceAndKeepTheTargetMetadataAndPlayState() {
        val episode = EpisodeUrlAndHistory("media", 0L, 9_000L,
            episode = AnimePlayListEpisode("Ep 1", backup), englishCaptions = "captions", englishSegments = to)
        for (playing in listOf(false, true, null)) {
            val result = EnglishPlaybackTiming.resume(episode, 100_000L, playing, primary, from)
            assertEquals(112_040L, result.lastPlayPosition)
            assertEquals(1_450_960L, result.videoDuration)
            assertEquals(playing, result.sourceSwitchPlaying)
            assertSame(to, result.englishSegments)
            assertEquals("captions", result.englishCaptions)
            val handoff = EnglishPlaybackTiming.resume(result, result.lastPlayPosition, playing, backup, to)
            assertEquals(result, handoff)
            assertEquals(100_000L, EnglishPlaybackTiming.adjustedPosition(result.lastPlayPosition, backup, primary, from, to))
        }
    }

    @Test fun offsetsFollowTheSameStoryAcrossDifferentPrologueNumbering() {
        val premiere = "en1:97767:34281:1"
        val other = "en2:97767:34281:2"
        val pilot = "en2:97767:34281:1"
        assertEquals(112_040L, EnglishPlaybackTiming.adjustedPosition(100_000L, premiere, other, to, from))
        assertEquals(100_000L, EnglishPlaybackTiming.adjustedPosition(112_040L, other, premiere, from, to))
        assertEquals(100_000L, EnglishPlaybackTiming.adjustedPosition(100_000L, premiere, pilot, to, from))
    }

    @Test fun nativeAnnotationsAloneCannotOverrideEqualOrMissingMeasuredMediaLengths() {
        // Two independent provider marks drifted by 12.04 seconds on the very same runtime.
        assertEquals(100_000L, shift(first, second))
        val longer = second.copy(episodeLengthMs = 1_463_000)
        assertEquals(112_040L, shift(first, longer))
        assertEquals(100_000L, shift(first.copy(episodeLengthMs = null), longer))
        assertEquals(100_000L, EnglishPlaybackTiming.adjustedPosition(100_000L, primary, backup,
            longer.copy(episodeLengthMs = null), first, targetDurationMs = 1_463_000L))
        assertEquals(100_000L, shift(first, longer.copy(outroStartMs = 1_344_000)))
        assertEquals(100_000L, shift(first, longer.copy(introEndMs = 225_000)))
        assertEquals(100_000L, shift(first, longer.copy(episodeLengthMs = 1_480_000)))
        assertEquals(100_000L, shift(first, longer.copy(outroStartMs = null)))
    }

    @Test fun mismatchedOpeningLengthsAndSubsecondNoiseDoNotMovePlayback() {
        val a = PlaybackSegments(15_000, 95_000, 1_362_000, 1_451_000, episodeLengthMs = 1_466_510)
        val b = PlaybackSegments(16_520, 113_480, 1_361_000, 1_452_870, episodeLengthMs = 1_466_510)
        assertEquals(100_000L, shift(a, b))
        assertEquals(100_000L, shift(a, a.copy(introStartMs = 16_500, introEndMs = 96_500,
            outroStartMs = 1_363_500, episodeLengthMs = 1_468_010)))
    }

    @Test fun identityMissingDataAndStartOverAreStrictlyGuarded() {
        for (id in listOf(primary, "en2:182205:59970:2", "en2:182206:59970:1",
            "en2:182205:59969:1", "en2d:182205:59970:1", "13")) {
            assertEquals(100_000L, shift(from, to, id))
        }
        assertEquals(100_000L, shift(null, to))
        assertEquals(100_000L, shift(from, null))
        assertEquals(100_000L, shift(from, second))
        assertEquals(100_000L, shift(first, to))
        assertEquals(0L, EnglishPlaybackTiming.adjustedPosition(0L, primary, backup, to, from))
        assertEquals(0L, EnglishPlaybackTiming.adjustedPosition(1_000L, backup, primary, from, to))
        assertEquals(1_449_460L, EnglishPlaybackTiming.adjustedPosition(1_449_000L, primary, backup, to, from))
    }

    @Test fun savedPositionUsesOnlyTimingForTheExactSourceAndForgetsSupersededMetadata() {
        EnglishPlaybackTiming.remember(primary, from)
        try {
            assertEquals(112_040L, EnglishPlaybackTiming.adjustedPosition(100_000L, primary, backup, to))
            assertNull(EnglishPlaybackTiming.cached(backup))
            EnglishPlaybackTiming.remember(primary, null)
            assertEquals(100_000L, EnglishPlaybackTiming.adjustedPosition(100_000L, primary, backup, to))
        } finally {
            EnglishPlaybackTiming.remember(primary, null)
        }
    }
}
