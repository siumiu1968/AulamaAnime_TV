package com.jing.sakura.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSkipUiStateMachineTest {
    private val intro = ActivePlaybackSkip(
        type = ActivePlaybackSkip.Type.INTRO,
        targetMs = 90_000L,
        advancesEpisode = false
    )
    private val outro = ActivePlaybackSkip(
        type = ActivePlaybackSkip.Type.OUTRO,
        targetMs = 90_000L,
        advancesEpisode = true
    )
    private val skipOutro = ActivePlaybackSkip(
        type = ActivePlaybackSkip.Type.OUTRO,
        targetMs = 90_000L,
        advancesEpisode = false
    )

    @Test
    fun naturalIntroEntryFocusesSkipActionForFiveSeconds() {
        val decision = PlaybackSkipUiStateMachine().update(intro)

        assertTrue(decision.isVisible)
        assertTrue(decision.shouldRequestInitialFocus)
        assertFalse(decision.shouldStartCountdown)
        assertTrue(decision.shouldScheduleAutoHide)
        assertEquals(5_000L, PlaybackSkipUiStateMachine.TRANSIENT_SKIP_VISIBLE_MS)
    }

    @Test
    fun naturalNonAdvancingOutroEntryFocusesSkipActionWithoutCountdown() {
        val decision = PlaybackSkipUiStateMachine().update(skipOutro)

        assertTrue(decision.isVisible)
        assertTrue(decision.shouldRequestInitialFocus)
        assertFalse(decision.shouldStartCountdown)
        assertTrue(decision.shouldScheduleAutoHide)
    }

    @Test
    fun naturalOutroEntryFocusesNextAndStartsEightSecondCountdown() {
        val decision = PlaybackSkipUiStateMachine().update(outro)

        assertTrue(decision.isVisible)
        assertTrue(decision.shouldRequestInitialFocus)
        assertTrue(decision.shouldStartCountdown)
        assertFalse(decision.shouldScheduleAutoHide)
        assertEquals(8_000L, PlaybackSkipUiStateMachine.AUTO_NEXT_COUNTDOWN_MS)
    }

    @Test
    fun seekIntoOutroShowsActionsWithoutFocusOrCountdown() {
        val state = PlaybackSkipUiStateMachine()
        state.onSeek()

        val decision = state.update(outro)

        assertTrue(decision.isVisible)
        assertFalse(decision.shouldRequestInitialFocus)
        assertFalse(decision.shouldStartCountdown)
        assertTrue(decision.shouldScheduleAutoHide)
        assertFalse(state.update(outro).shouldStartCountdown)
        assertTrue(state.onTransientActionTimeout())
        assertTrue(state.update(outro, wake = true).shouldRequestInitialFocus)
        assertFalse(state.update(outro).shouldStartCountdown)
    }

    @Test
    fun firstVisibleIntroAndSkipOutroTakeFocusOnceAfterSeekOrDeferredRendering() {
        for (action in listOf(intro, skipOutro)) {
            val state = PlaybackSkipUiStateMachine()
            state.onSeek()
            val arrival = state.update(action)
            assertTrue(arrival.shouldRequestInitialFocus)
            assertFalse(arrival.shouldStartCountdown)
            val shown = state.update(action, appearing = true)
            assertTrue(shown.shouldRequestInitialFocus)
            assertTrue(shown.shouldScheduleAutoHide)
            assertFalse(state.update(action).shouldRequestInitialFocus)
            assertFalse(state.update(action).shouldScheduleAutoHide)
            assertTrue(state.onTransientActionTimeout())
            assertFalse(state.update(action, appearing = true).shouldRequestInitialFocus)
            assertTrue(state.update(action, wake = true, appearing = true).shouldRequestInitialFocus)
        }
    }

    @Test
    fun leavingSeekedOutroAllowsNaturalReentryToFocusAndCountdown() {
        val state = PlaybackSkipUiStateMachine()
        state.onSeek()
        state.update(outro)
        state.update(null)

        val decision = state.update(outro)

        assertTrue(decision.shouldRequestInitialFocus)
        assertTrue(decision.shouldStartCountdown)
    }

    @Test
    fun remoteInteractionCancelsOnlyCurrentCountdown() {
        val state = PlaybackSkipUiStateMachine()
        state.update(outro)

        assertTrue(state.onRemoteInteraction())
        assertFalse(state.update(outro).shouldStartCountdown)
    }

    @Test
    fun continuingDismissesBothActionsImmediatelyAndOnlyRearmsBeforeTheCredits() {
        val state = PlaybackSkipUiStateMachine()
        state.update(outro)
        state.onContinuePlayback(80_000L)
        assertEquals(PlaybackSkipPromptState.INACTIVE, state.promptState())
        assertFalse(state.update(outro, wake = true).isVisible)
        for (position in listOf(87_000L, 82_000L, 80_000L, 90_001L, 86_500L)) {
            state.onSeek(position)
            state.update(null)
            assertFalse(state.update(outro, wake = true).isVisible)
            assertFalse(state.update(skipOutro).isVisible)
        }

        state.onSeek(79_999L)
        state.update(null)
        val reentry = state.update(outro)
        assertTrue(reentry.isVisible)
        assertTrue(reentry.shouldRequestInitialFocus)
        assertTrue(reentry.shouldStartCountdown)
        assertFalse(state.update(outro).shouldStartCountdown)
    }

    @Test
    fun confirmedSkipCannotReappearOnLateProgressOrItsOwnSeek() {
        for (action in listOf(intro, skipOutro)) {
            val state = PlaybackSkipUiStateMachine()
            state.update(action)
            state.onActionTaken()
            assertEquals(PlaybackSkipPromptState.INACTIVE, state.promptState())
            assertFalse(state.update(action).isVisible)
            state.onSeek(action.targetMs)
            state.update(null)
            val repeated = state.update(action.copy(targetMs = action.targetMs + 200))
            assertEquals(null, repeated.active)
            assertFalse(repeated.isVisible)
            assertFalse(repeated.shouldRequestInitialFocus)
            assertFalse(repeated.shouldScheduleAutoHide)
            assertFalse(state.update(action, wake = true).isVisible)

            state.onSeek(action.targetMs - 1_000)
            val replay = state.update(action)
            assertTrue(replay.isVisible)
            assertTrue(replay.shouldRequestInitialFocus)
        }
    }

    @Test
    fun skippingIntroDoesNotSilenceTheFollowingCredits() {
        val state = PlaybackSkipUiStateMachine()
        state.update(intro)
        state.onActionTaken()
        state.onSeek(intro.targetMs)
        state.update(null)
        val credits = state.update(outro)
        assertTrue(credits.shouldStartCountdown)
        assertTrue(credits.shouldRequestInitialFocus)
    }

    @Test
    fun bothCreditsChoicesStayClosedAcrossLateMetadataUntilAnotherEpisode() {
        for (continuePlaying in listOf(true, false)) {
            val state = PlaybackSkipUiStateMachine()
            state.update(outro)
            if (continuePlaying) state.onContinuePlayback(80_000L) else state.onActionTaken()
            state.update(null)
            for (action in listOf(outro, skipOutro, outro)) {
                val late = state.update(action)
                assertFalse(late.isVisible)
                assertFalse(late.shouldStartCountdown)
                assertFalse(late.shouldRequestInitialFocus)
            }
            state.reset()
            assertTrue(state.update(outro).shouldStartCountdown)
        }
    }

    @Test
    fun timedOutPromptsStayHiddenUntilWakeEvenAfterMissingTicksAndTimingCorrections() {
        for (action in listOf(intro, skipOutro)) {
            val state = PlaybackSkipUiStateMachine()
            state.update(action)
            assertTrue(state.onTransientActionTimeout())
            state.update(null)
            val revised = action.copy(targetMs = action.targetMs + 500L)
            assertFalse(state.update(revised).isVisible)
            assertEquals(PlaybackSkipPromptState.HIDDEN, state.promptState())
            val awake = state.update(revised, wake = true)
            assertTrue(awake.isVisible)
            assertTrue(awake.shouldRequestInitialFocus)
            assertTrue(awake.shouldScheduleAutoHide)
            assertFalse(state.update(action).shouldScheduleAutoHide)
            assertTrue(state.onTransientActionTimeout())
            assertFalse(state.update(action).isVisible)
            state.reset()
            assertTrue(state.update(action).isVisible)
        }
    }

    @Test
    fun revisedEndTimesDoNotRestartOrRearmCancelledNextEpisodeCountdown() {
        val state = PlaybackSkipUiStateMachine()
        assertTrue(state.update(outro).shouldStartCountdown)
        for (i in 1L..10L) {
            val revised = outro.copy(targetMs = outro.targetMs + i * 100)
            assertTrue(state.sameAction(revised))
            val decision = state.update(revised)
            assertEquals(revised, decision.active)
            assertFalse(decision.shouldStartCountdown)
            assertFalse(decision.shouldRequestInitialFocus)
            if (i == 5L) assertTrue(state.onRemoteInteraction())
        }
        assertFalse(state.onRemoteInteraction())
    }

    @Test
    fun activeNextEpisodeCountdownIsNotHiddenByTheFiveSecondTimer() {
        val state = PlaybackSkipUiStateMachine()
        state.update(outro)

        assertEquals(PlaybackSkipPromptState.INACTIVE, state.promptState())
        assertFalse(state.onTransientActionTimeout())
        assertFalse(state.update(outro, wake = true).shouldRequestInitialFocus)
        assertTrue(state.update(outro).isVisible)
    }

    @Test
    fun cancelledNextEpisodeTimesOutAndWakesOnNextWithoutRestarting() {
        val state = PlaybackSkipUiStateMachine()
        assertTrue(state.update(outro).shouldStartCountdown)
        assertTrue(state.onRemoteInteraction())
        assertEquals(PlaybackSkipPromptState.VISIBLE, state.promptState())
        // OK belongs to the selected action, which can be Continue, not a single skip.
        assertEquals(PlaybackSkipPromptState.INACTIVE, state.promptState(PlaybackSkipPromptKeyKind.CONFIRM))
        assertFalse(state.update(outro).shouldRequestInitialFocus)
        assertFalse(state.update(outro).shouldScheduleAutoHide)
        repeat(2) {
            assertTrue(state.onTransientActionTimeout())
            assertFalse(state.update(outro, appearing = true).isVisible)
            assertEquals(PlaybackSkipPromptState.HIDDEN, state.promptState())
            state.update(null)
            val late = state.update(outro.copy(targetMs = 92_000L), appearing = true)
            assertFalse(late.isVisible)
            assertFalse(late.shouldStartCountdown)
            val awake = state.update(outro, wake = true)
            assertTrue(awake.isVisible)
            assertTrue(awake.shouldRequestInitialFocus)
            assertTrue(awake.shouldScheduleAutoHide)
            assertFalse(awake.shouldStartCountdown)
            assertFalse(state.update(outro).shouldRequestInitialFocus)
        }
        state.onContinuePlayback(80_000)
        assertFalse(state.update(outro, wake = true).isVisible)
        state.reset()
        assertTrue(state.update(outro).shouldStartCountdown)
    }

    @Test
    fun metadataGapDuringCancelledCountdownCannotRearmAutoNext() {
        val state = PlaybackSkipUiStateMachine()
        state.update(outro)
        state.onRemoteInteraction()
        state.update(null)
        val shown = state.update(outro, appearing = true)
        assertFalse(shown.shouldStartCountdown)
        assertFalse(shown.shouldRequestInitialFocus)
        assertTrue(shown.shouldScheduleAutoHide)
        state.update(skipOutro)
        assertFalse(state.update(outro).shouldStartCountdown)
        state.onSeek(0L)
        state.update(null)
        assertTrue(state.update(outro).shouldStartCountdown)
    }

    @Test
    fun hiddenPromptWakesWithFirstDirectionAndLetsTheNextOneNavigate() {
        val controller = PlaybackSkipPromptKeyController()

        assertEquals(
            PlaybackSkipPromptKeyAction.REVEAL_PROMPT,
            controller.onKeyDown(
                keyId = DIRECTION_KEY,
                keyKind = PlaybackSkipPromptKeyKind.DIRECTION,
                promptState = PlaybackSkipPromptState.HIDDEN,
                playerControlsVisible = false,
                repeatCount = 0
            )
        )
        assertEquals(
            PlaybackSkipPromptKeyAction.CONSUME,
            controller.onKeyUp(DIRECTION_KEY)
        )
        assertEquals(
            PlaybackSkipPromptKeyAction.PASS_THROUGH,
            controller.onKeyDown(DIRECTION_KEY, PlaybackSkipPromptKeyKind.DIRECTION,
                PlaybackSkipPromptState.VISIBLE, playerControlsVisible = true, repeatCount = 0)
        )
    }

    @Test
    fun visibleControlsKeepArrowsAndConfirmEvenAfterTheSkipPromptTimesOut() {
        val controller = PlaybackSkipPromptKeyController()
        for (prompt in PlaybackSkipPromptState.entries) {
            for (key in PlaybackSkipPromptKeyKind.entries) {
                assertEquals(PlaybackSkipPromptKeyAction.PASS_THROUGH,
                    controller.onKeyDown(CONFIRM_KEY, key, prompt, playerControlsVisible = true, repeatCount = 0))
                assertEquals(PlaybackSkipPromptKeyAction.PASS_THROUGH, controller.onKeyUp(CONFIRM_KEY))
            }
        }
    }

    @Test
    fun hiddenPromptLeavesOkForShortWakeOrLongBoostWithoutSkippingOnRelease() {
        val controller = PlaybackSkipPromptKeyController()
        assertEquals(PlaybackSkipPromptKeyAction.PASS_THROUGH,
            controller.onKeyDown(CONFIRM_KEY, PlaybackSkipPromptKeyKind.CONFIRM,
                PlaybackSkipPromptState.HIDDEN, playerControlsVisible = false, repeatCount = 0))
        assertEquals(PlaybackSkipPromptKeyAction.PASS_THROUGH, controller.onKeyUp(CONFIRM_KEY))
    }

    @Test
    fun lockedBoostWakesTimedOutActionsWithoutClickingOrRestarting() {
        for (action in listOf(intro, skipOutro, outro)) {
            val state = PlaybackSkipUiStateMachine()
            val keys = PlaybackSkipPromptKeyController()
            state.update(action)
            state.onRemoteInteraction()
            assertTrue(state.onTransientActionTimeout())
            val confirm = PlaybackSkipPromptKeyKind.CONFIRM
            assertEquals(PlaybackSkipPromptKeyAction.REVEAL_PROMPT,
                keys.onKeyDown(CONFIRM_KEY, confirm, state.promptState(confirm), false, 0, speedLocked = true))
            val visible = state.update(action, wake = true)
            assertTrue(visible.shouldRequestInitialFocus)
            assertFalse(visible.shouldStartCountdown)
            assertEquals(PlaybackSkipPromptKeyAction.CONSUME, keys.onKeyUp(CONFIRM_KEY))
        }
    }

    @Test
    fun visibleTransientPromptConfirmSkipsWithoutOpeningPlayerControls() {
        val controller = PlaybackSkipPromptKeyController()

        assertEquals(
            PlaybackSkipPromptKeyAction.CONSUME,
            controller.onKeyDown(
                keyId = CONFIRM_KEY,
                keyKind = PlaybackSkipPromptKeyKind.CONFIRM,
                promptState = PlaybackSkipPromptState.VISIBLE,
                playerControlsVisible = false,
                repeatCount = 0
            )
        )
        assertEquals(
            PlaybackSkipPromptKeyAction.ACTIVATE_SKIP,
            controller.onKeyUp(CONFIRM_KEY)
        )
    }

    @Test
    fun nextEpisodeChoiceKeepsExistingFocusAndKeyRouting() {
        val controller = PlaybackSkipPromptKeyController()

        assertEquals(
            PlaybackSkipPromptKeyAction.PASS_THROUGH,
            controller.onKeyDown(
                keyId = CONFIRM_KEY,
                keyKind = PlaybackSkipPromptKeyKind.CONFIRM,
                promptState = PlaybackSkipPromptState.INACTIVE,
                playerControlsVisible = false,
                repeatCount = 0
            )
        )
        assertEquals(
            PlaybackSkipPromptKeyAction.PASS_THROUGH,
            controller.onKeyUp(CONFIRM_KEY)
        )
    }

    companion object {
        private const val DIRECTION_KEY = 1
        private const val CONFIRM_KEY = 2
    }
}
