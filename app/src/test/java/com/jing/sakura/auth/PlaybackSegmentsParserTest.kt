package com.jing.sakura.auth

import com.jing.sakura.player.ActivePlaybackSkip
import com.jing.sakura.player.PlaybackSkipPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSegmentsParserTest {
    @Test
    fun usesTheAdjustedBoundariesExactlyOnceAcrossAllLines() {
        val segments = PlaybackSegmentsParser.parse(
            """{"item":{
                "introStart":112.1,"introEnd":202.1,"outroStart":1345,"outroEnd":1435,
                "baseSegments":{"introStart":107.125,"introEnd":197.083,"outroStart":1340,"outroEnd":1430.042},
                "segmentOffsetSeconds":5,"segmentOffsetScope":{"lineKey":"*","episodeIndex":null}
            }}"""
        )
        fun prompt(at: Long) = PlaybackSkipPolicy.activeSkip(segments, at, true, 1_445_035L)
        assertNull(prompt(110_000L))
        assertEquals(202_100L, prompt(198_114L)?.targetMs)
        assertNull(prompt(202_100L))
        assertEquals(1_435_000L, prompt(1_430_042L)?.targetMs)
        assertNull(prompt(1_435_000L))
        assertEquals(5_000L, segments?.offsetMs)
    }

    @Test
    fun parsesSignedLineOffsetsFromEditorAndItemMetadata() {
        val fromEditor = PlaybackSegmentsParser.parse(
            """{"ok":true,"item":{"introStart":null,"outroStart":null},"editor":{"resolvedOffsetSeconds":5.2}}"""
        )
        assertEquals(5_200L, fromEditor?.offsetMs)

        val negativeFromItem = PlaybackSegmentsParser.parse(
            """{"ok":true,"item":{"resolvedSegmentOffsetSeconds":-10}}"""
        )
        assertEquals(-10_000L, negativeFromItem?.offsetMs)

        val defaultZero = PlaybackSegmentsParser.parse(
            """{"ok":true,"item":{"introStart":10,"introEnd":90}}"""
        )
        assertEquals(0L, defaultZero?.offsetMs)
    }

    @Test
    fun parsesBackendSecondsAndSafeNextAction() {
        val segments = PlaybackSegmentsParser.parse(
            """{"ok":true,"item":{"introStart":8.5,"introEnd":96,"outroStart":1320,"outroEnd":1430,"outroAction":"next"}}"""
        )

        assertEquals(8_500L, segments?.introStartMs)
        assertEquals(96_000L, segments?.introEndMs)
        val intro = PlaybackSkipPolicy.activeSkip(segments, 20_000L, hasNextEpisode = true)
        assertEquals(ActivePlaybackSkip.Type.INTRO, intro?.type)
        assertFalse(intro?.advancesEpisode ?: true)
        val outro = PlaybackSkipPolicy.activeSkip(segments, 1_350_000L, hasNextEpisode = true)
        assertTrue(outro?.advancesEpisode == true)
    }

    @Test
    fun rejectsInvalidRangesAndNeverAdvancesWithoutNextEpisode() {
        val invalid = PlaybackSegments(introStartMs = 90_000L, introEndMs = 10_000L)
        assertNull(PlaybackSkipPolicy.activeSkip(invalid, 30_000L, hasNextEpisode = true))

        val outro = PlaybackSegments(
            outroStartMs = 1_000L,
            outroEndMs = 2_000L,
            outroAction = "next"
        )
        assertFalse(
            PlaybackSkipPolicy.activeSkip(outro, 1_500L, hasNextEpisode = false)
                ?.advancesEpisode
                ?: true
        )
    }

    @Test
    fun rejectsMalformedBackendPayloadWithoutCrashingPlayer() {
        assertNull(
            PlaybackSegmentsParser.parse(
                """{"ok":true,"item":{"introStart":"not-a-number"}}"""
            )
        )
        assertNull(PlaybackSegmentsParser.parse("not-json"))
    }
}
