package com.jing.sakura.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackCenterKeyControllerTest {
    @Test
    fun visibleTransportControlsReceiveCenterKeyInsteadOfGlobalPlayback() {
        assertEquals(
            CenterKeyRoute.FOCUSED_CONTROL,
            PlaybackCenterKeyRoutingPolicy.route(
                controlsOverlayVisible = true, actionFocused = true
            )
        )
    }

    @Test
    fun hiddenControlsUseGlobalPlaybackShortcut() {
        assertEquals(
            CenterKeyRoute.GLOBAL_PLAYBACK,
            PlaybackCenterKeyRoutingPolicy.route(
                controlsOverlayVisible = false, actionFocused = true
            )
        )
    }

    @Test
    fun shortPressTogglesPlaybackWithoutStartingBoost() {
        val controller = PlaybackCenterKeyController(longPressThresholdMs = 500L)

        assertEquals(CenterKeyAction.NONE, controller.onKeyDown(1_000L, 0))
        assertEquals(CenterKeyAction.SHORT_PRESS, controller.onKeyUp(1_700L))
    }

    @Test
    fun holdStartsTemporaryBoostAndReleaseStopsIt() {
        val controller = PlaybackCenterKeyController(longPressThresholdMs = 500L)

        controller.onKeyDown(1_000L, 0)
        assertEquals(CenterKeyAction.START_BOOST, controller.onLongPressTimeout(1_500L))
        assertEquals(CenterKeyAction.NONE, controller.onKeyUp(1_700L))
        assertEquals(CenterKeyAction.STOP_BOOST, controller.onReleaseTimeout(1_920L))
    }

    @Test
    fun cancellingAStartedHoldRestoresNormalSpeed() {
        val controller = PlaybackCenterKeyController(longPressThresholdMs = 500L)

        controller.onKeyDown(1_000L, 0)
        controller.onLongPressTimeout(1_500L)

        assertEquals(CenterKeyAction.STOP_BOOST, controller.cancel())
    }

    @Test
    fun repeatedKeyEventsStartBoostOnlyOnceAndReleaseNeverClicks() {
        val controller = PlaybackCenterKeyController(longPressThresholdMs = 500L)

        assertEquals(CenterKeyAction.NONE, controller.onKeyDown(1_000L, 0))
        assertEquals(CenterKeyAction.START_BOOST, controller.onKeyDown(1_500L, 1))
        assertEquals(CenterKeyAction.NONE, controller.onKeyDown(1_620L, 2))
        assertEquals(CenterKeyAction.NONE, controller.onKeyUp(1_700L))
        assertEquals(CenterKeyAction.STOP_BOOST, controller.onReleaseTimeout(1_920L))
        assertEquals(CenterKeyAction.NONE, controller.onKeyUp(1_700L))
    }

    @Test fun threeSecondHoldLocksUntilNextClick() {
        val c = PlaybackCenterKeyController()
        c.onKeyDown(0, 0)
        assertEquals(CenterKeyAction.START_BOOST, c.onLongPressTimeout(500))
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(1000, 1))
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(2000, 2))
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(2600, 3))
        assertEquals(CenterKeyAction.NONE, c.onLongPressTimeout(2999))
        assertEquals(CenterKeyAction.LOCK_BOOST, c.onLongPressTimeout(3000))
        assertEquals(CenterKeyAction.NONE, c.onKeyUp(3100))
        assertEquals(CenterKeyAction.NONE, c.onReleaseTimeout(4000))
        c.onKeyDown(4500, 0)
        assertEquals(CenterKeyAction.STOP_BOOST, c.onKeyUp(4600))
    }

    @Test fun lockedSpeedAllowsPromptsWhileTheOriginalOkReleaseStillBelongsToTheHold() {
        val c = PlaybackCenterKeyController()
        c.onKeyDown(0, 0)
        c.onLongPressTimeout(500)
        assertEquals(true, c.defersSkipPrompt)
        c.onKeyDown(1000, 1)
        c.onKeyDown(2000, 2)
        assertEquals(CenterKeyAction.LOCK_BOOST, c.onKeyDown(3000, 3))
        assertEquals(false, c.defersSkipPrompt)
        assertEquals(true, c.hasPendingPress)
        assertEquals(CenterKeyAction.NONE, c.onKeyUp(3100))
        assertEquals(false, c.hasPendingPress)
        assertEquals(true, c.isLocked)
        assertEquals(false, c.defersSkipPrompt)
        assertEquals(CenterKeyAction.STOP_BOOST, c.onBackKey(true))
    }

    @Test fun interruptedRemoteRepeatKeepsCharge() {
        val c = PlaybackCenterKeyController()
        c.onKeyDown(0, 0)
        c.onLongPressTimeout(500)
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(1200, 1))
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(2000, 2))
        c.onKeyUp(2500)
        assertEquals(CenterKeyAction.NONE, c.onReleaseTimeout(2650))
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(2660, 0))
        assertEquals(CenterKeyAction.LOCK_BOOST, c.onLongPressTimeout(3000))
    }
    @Test fun releaseBeforeThresholdCannotLockDuringGrace() {
        val c = PlaybackCenterKeyController()
        c.onKeyDown(0, 0)
        c.onLongPressTimeout(500)
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(1200, 1))
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(2100, 2))
        c.onKeyUp(2900)
        assertEquals(CenterKeyAction.NONE, c.onLongPressTimeout(3000))
        assertEquals(CenterKeyAction.STOP_BOOST, c.onReleaseTimeout(3120))
    }

    @Test fun visibleProgressBarStillAcceptsPlaybackGesture() {
        assertEquals(CenterKeyRoute.GLOBAL_PLAYBACK, PlaybackCenterKeyRoutingPolicy.route(true, false))
    }

    @Test fun releaseAtThreeSecondsLocksBeforeNextFrameAndConsumesOneBackPress() {
        val c = PlaybackCenterKeyController()
        c.onKeyDown(100, 0)
        assertEquals(CenterKeyAction.START_BOOST, c.onLongPressTimeout(600))
        assertEquals(0f, c.charge(600), .001f)
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(1300, 1))
        assertEquals(.5f, c.charge(1850), .001f)
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(2300, 2))
        assertEquals(CenterKeyAction.LOCK_BOOST, c.onKeyUp(3100))
        assertEquals(1f, c.charge(3120), .001f)
        assertEquals(CenterKeyAction.STOP_BOOST, c.onBackKey(true))
        assertEquals(CenterKeyAction.NONE, c.onBackKey(true, 1))
        assertEquals(CenterKeyAction.NONE, c.onBackKey(false))
        assertEquals(false, c.isActive)
        assertEquals(null, c.onBackKey(true))
        assertEquals(null, c.onBackKey(false))
    }

    @Test fun backWhileStillHoldingDoesNotRestartOrClick() {
        val c = PlaybackCenterKeyController()
        c.onKeyDown(0, 0)
        c.onLongPressTimeout(500)
        assertEquals(CenterKeyAction.STOP_BOOST, c.onBackKey(true))
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(1100, 4))
        assertEquals(CenterKeyAction.NONE, c.onBackKey(false))
        assertEquals(CenterKeyAction.NONE, c.onKeyUp(1300))
        assertEquals(false, c.isActive)
    }

    @Test fun droppedKeyUpWithoutRepeatCancelsInsteadOfLocking() {
        val c = PlaybackCenterKeyController()
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(1_000L, 0))
        assertEquals(CenterKeyAction.START_BOOST, c.onLongPressTimeout(1_500L))
        // No repeat or key-up arrives after the initial press: must auto-cancel instead of locking at 3s.
        assertEquals(CenterKeyAction.STOP_BOOST, c.onLongPressTimeout(2_200L))
        assertEquals(false, c.isBoosting)
        assertEquals(false, c.isLocked)
        assertEquals(false, c.isActive)
    }

    @Test fun freshInitialPressResetsOrphanedDownTimestamp() {
        val c = PlaybackCenterKeyController()
        // Earlier tap dropped its ACTION_UP at t=1000.
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(1_000L, 0))
        // User taps OK again 350ms later; must start a clean short press rather than boost immediately.
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(1_350L, 0))
        assertEquals(CenterKeyAction.NONE, c.onLongPressTimeout(1_600L))
        assertEquals(CenterKeyAction.SHORT_PRESS, c.onKeyUp(1_650L))
        assertEquals(false, c.isBoosting)
        assertEquals(false, c.isLocked)
    }

    @Test fun singleKeyUpAtThreeSecondsWithoutContinuationCannotLock() {
        val c = PlaybackCenterKeyController()
        assertEquals(CenterKeyAction.NONE, c.onKeyDown(0L, 0))
        assertEquals(CenterKeyAction.START_BOOST, c.onLongPressTimeout(500L))
        // Even if a delayed UP arrives at 3s without any repeat/re-press heartbeat, do not lock.
        assertEquals(CenterKeyAction.NONE, c.onKeyUp(3_000L))
        assertEquals(false, c.isLocked)
        assertEquals(CenterKeyAction.STOP_BOOST, c.onReleaseTimeout(3_220L))
    }
}
