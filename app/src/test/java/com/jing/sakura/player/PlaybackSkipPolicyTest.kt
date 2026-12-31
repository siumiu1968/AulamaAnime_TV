package com.jing.sakura.player

import com.jing.sakura.auth.PlaybackSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSkipPolicyTest {
    @Test
    fun disabledSegmentsDoNotShowOrStartCountdownEvenOnSeek() {
        val segments = PlaybackSegments(introStartMs = 0, introEndMs = 80_000,
            outroStartMs = 1_200_000, outroEndMs = 1_440_000, outroAction = "next")
        for (intro in listOf(true, false)) for (outro in listOf(true, false)) {
            fun at(ms: Long) = PlaybackSkipPolicy.activeSkip(segments, ms, true, 1_440_000, intro, outro)
            assertEquals(intro, at(0)?.type == ActivePlaybackSkip.Type.INTRO)
            assertEquals(outro, at(1_201_000)?.advancesEpisode == true)
            assertEquals(intro, at(30_000) != null)
            assertEquals(null, at(90_000))
        }
        val credits = segments.copy(outroEndMs = 1_300_000, outroAction = "skip")
        assertEquals(null, PlaybackSkipPolicy.activeSkip(credits, 1_230_000, true, outroEnabled = false))
    }

    @Test
    fun noCreditOutroAdvancesToNextEpisode() {
        val active = PlaybackSkipPolicy.activeSkip(
            segments = PlaybackSegments(
                outroStartMs = 1_200_000L,
                outroEndMs = 1_440_000L,
                outroAction = "next"
            ),
            positionMs = 1_250_000L,
            hasNextEpisode = true
        )
        assertEquals(ActivePlaybackSkip.Type.OUTRO, active?.type)
        assertTrue(active?.advancesEpisode == true)
    }

    @Test
    fun postCreditOutroOnlySeeksPastTheEnding() {
        val active = PlaybackSkipPolicy.activeSkip(
            segments = PlaybackSegments(
                outroStartMs = 1_200_000L,
                outroEndMs = 1_350_000L,
                outroAction = "skip"
            ),
            positionMs = 1_250_000L,
            hasNextEpisode = true
        )
        assertFalse(active?.advancesEpisode == true)
        assertEquals(1_350_000L, active?.targetMs)
    }

    @Test
    fun manualOutroAtActualFileEndAdvancesEvenWhenBackendActionIsMissing() {
        val segments = PlaybackSegments(
            outroStartMs = 1_320_000L,
            outroEndMs = 1_439_000L,
            outroAction = "skip"
        )

        assertTrue(
            PlaybackSkipPolicy.activeSkip(
                segments = segments,
                positionMs = 1_350_000L,
                hasNextEpisode = true,
                durationMs = 1_440_000L
            )?.advancesEpisode == true
        )
        assertFalse(
            PlaybackSkipPolicy.activeSkip(
                segments = segments,
                positionMs = 1_350_000L,
                hasNextEpisode = false,
                durationMs = 1_440_000L
            )?.advancesEpisode == true
        )
    }

    @Test
    fun postCreditOutroOutsideTerminalToleranceStillUsesSkipAction() {
        val active = PlaybackSkipPolicy.activeSkip(
            segments = PlaybackSegments(
                outroStartMs = 1_320_000L,
                outroEndMs = 1_438_499L,
                outroAction = "skip"
            ),
            positionMs = 1_350_000L,
            hasNextEpisode = true,
            durationMs = 1_440_000L
        )

        assertFalse(active?.advancesEpisode == true)
        assertEquals(1_438_499L, active?.targetMs)
    }

    @Test
    fun defersInitialZeroSecondIntroUntilFirstFrameOrPlaybackUnlessWoken() {
        assertTrue(PlaybackSkipPolicy.shouldDeferInitialPrompt(hasRenderedFirstFrame = false, isPlaying = false, wake = false))
        assertFalse(PlaybackSkipPolicy.shouldDeferInitialPrompt(hasRenderedFirstFrame = true, isPlaying = false, wake = false))
        assertFalse(PlaybackSkipPolicy.shouldDeferInitialPrompt(hasRenderedFirstFrame = false, isPlaying = true, wake = false))
        assertFalse(PlaybackSkipPolicy.shouldDeferInitialPrompt(hasRenderedFirstFrame = false, isPlaying = false, wake = true))
    }

    @Test
    fun finalSecondAdvancesOnlyWhenNextEpisodeExists() {
        assertTrue(PlaybackSkipPolicy.shouldAutoAdvanceAtEnd(99_000L, 100_000L, true))
        assertFalse(PlaybackSkipPolicy.shouldAutoAdvanceAtEnd(98_999L, 100_000L, true))
        assertFalse(PlaybackSkipPolicy.shouldAutoAdvanceAtEnd(100_000L, 100_000L, false))
    }
}
