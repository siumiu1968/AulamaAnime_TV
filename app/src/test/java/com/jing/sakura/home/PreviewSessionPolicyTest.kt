package com.jing.sakura.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class PreviewSessionPolicyTest {
    @Test
    fun allowsReadingAndDimmingBeforePlayingAndWatchingBeforeContinuing() {
        assertEquals(5_000L, PreviewTimer.Focus.defaultMs)
        assertEquals(60_000L, PreviewTimer.AutoEnter.defaultMs)
        assertEquals(3_000L, PreviewTimer.Focus.values.first)
        assertEquals(30_000L, PreviewTimer.Focus.values.last)
        assertEquals(15_000L, PreviewTimer.AutoEnter.values.first)
        assertEquals(180_000L, PreviewTimer.AutoEnter.values.last)
        assertTrue(previewDimDelayMs(PreviewTimer.Focus.values.first) >= 2_000L)
    }

    @Test
    fun previewPreparesEarlyButNeverArmsBeforeTheSharedDwell() = runBlocking {
        var clock = 0L
        val events = mutableListOf<Pair<String, Long>>()
        runPreviewFocusDwell(
            prepare = { events += "prepare" to clock },
            dim = { events += "dim" to clock },
            arm = { events += "arm" to clock },
            wait = { clock += it }
        )
        assertEquals(listOf("prepare" to 120L, "dim" to 4_400L, "arm" to 5_000L), events)
    }

    @Test
    fun customDwellNeverPlaysEarlyOrPreloadsForTheEntireWait() = runBlocking {
        for (ms in PreviewTimer.Focus.values) {
            var clock = 0L
            var prepared = -1L
            var dimmed = -1L
            var armed = -1L
            runPreviewFocusDwell(
                prepare = { prepared = clock }, dim = { dimmed = clock }, arm = { armed = clock },
                dwellMs = ms, wait = { assertTrue(it >= 0); clock += it }
            )
            assertTrue(prepared >= PREVIEW_PREPARE_DELAY_MS)
            assertTrue(prepared <= dimmed && dimmed < armed)
            assertTrue(armed - dimmed >= 500L)
            assertTrue(armed - prepared <= PREVIEW_PRELOAD_WINDOW_MS)
            if (ms <= PREVIEW_PRELOAD_WINDOW_MS) assertEquals(PREVIEW_PREPARE_DELAY_MS, prepared)
            assertEquals(ms, armed)
        }
    }

    @Test
    fun timerStepsStopAtTheEdgesEvenWithKeyRepeats() {
        for (timer in PreviewTimer.entries) {
            assertTrue(timer.defaultMs in timer.values)
            assertEquals(timer.values.first, timer.adjust(timer.values.first, -5))
            assertEquals(timer.values.last, timer.adjust(timer.values.last - timer.values.step, 5))
            assertEquals(timer.defaultMs, timer.adjust(timer.adjust(timer.defaultMs, 1), -1))
        }
    }

    @Test
    fun passingOverACardDoesNotStartANetworkPreparation() = runBlocking {
        var prepared = false
        var armed = false
        try {
            runPreviewFocusDwell(
                prepare = { prepared = true }, dim = {}, arm = { armed = true },
                wait = { throw CancellationException("焦點已移走") }
            )
        } catch (_: CancellationException) { }
        assertFalse(prepared)
        assertFalse(armed)
    }

    @Test
    fun leavingFocusDuringPreparationCannotStartPlayback() = runBlocking {
        var clock = 0L
        var prepared = false
        var armed = false
        try {
            runPreviewFocusDwell(
                prepare = { prepared = true }, dim = {}, arm = { armed = true },
                wait = { interval ->
                    clock += interval
                    if (clock >= 900L) throw CancellationException("焦點已移走")
                }
            )
        } catch (_: CancellationException) { }
        assertTrue(prepared)
        assertFalse(armed)
    }

    @Test
    fun returningToScreenRejectsOldPreviewTimerAndAcceptsNewSession() {
        assertFalse(
            shouldStartPreview(
                scheduledSession = 4,
                currentSession = 5,
                isScreenResumed = true,
                hasFocusedContent = true,
                previewEnabled = true
            )
        )
        assertTrue(
            shouldStartPreview(
                scheduledSession = 5,
                currentSession = 5,
                isScreenResumed = true,
                hasFocusedContent = true,
                previewEnabled = true
            )
        )
    }

    @Test
    fun pausedOrUnfocusedScreenCannotStartPreview() {
        assertFalse(shouldStartPreview(3, 3, false, true, previewEnabled = true))
        assertFalse(shouldStartPreview(3, 3, true, false, previewEnabled = true))
    }

    @Test
    fun disabledPreferenceRejectsPreviewAndKeepsCardsOpaque() {
        assertFalse(shouldStartPreview(3, 3, true, true, previewEnabled = false))
        assertEquals(
            1f,
            previewCardAlpha(
                rowFocused = true,
                selected = false,
                dimUnselected = true,
                previewActive = true,
                previewEnabled = false
            )
        )
    }

    @Test
    fun enabledPreviewUsesSharedDimAndPlaybackOpacity() {
        assertEquals(.86f, previewCardAlpha(true, false, false, false, true))
        assertEquals(.24f, previewCardAlpha(true, false, true, false, true))
        assertEquals(0f, previewCardAlpha(true, false, true, true, true))
        assertEquals(0f, previewCardAlpha(true, false, false, true, true))
        assertEquals(1f, previewCardAlpha(true, true, true, true, true))
        assertEquals(.15f, previewCardAlpha(false, false, true, true, true, unfocused = .15f))
    }

    @Test
    fun homePreviewOnlyBecomesVisibleForTheFocusedRowSelection() {
        assertTrue(
            isHomePreviewPlaybackActive(
                previewEnabled = true,
                isScreenResumed = true,
                hasFocusedRow = true,
                previewArmed = true,
                firstFrameReady = true,
                readyAnimeId = "row-anime",
                readySourceId = "source-a",
                focusedAnimeId = "row-anime",
                focusedSourceId = "source-a"
            )
        )
        assertFalse(
            isHomePreviewPlaybackActive(
                previewEnabled = true,
                isScreenResumed = true,
                hasFocusedRow = false,
                previewArmed = true,
                firstFrameReady = true,
                readyAnimeId = "row-anime",
                readySourceId = "source-a",
                focusedAnimeId = "featured-anime",
                focusedSourceId = "source-a"
            )
        )
        assertFalse(
            isHomePreviewPlaybackActive(
                previewEnabled = true,
                isScreenResumed = true,
                hasFocusedRow = true,
                previewArmed = true,
                firstFrameReady = true,
                readyAnimeId = "row-anime",
                readySourceId = "source-a",
                focusedAnimeId = "row-anime",
                focusedSourceId = "source-b"
            )
        )
    }

    @Test
    fun timelinePreviewRejectsAReadyVideoFromThePreviousSelection() {
        assertFalse(
            isPreviewPlaybackActive(
                previewEnabled = true,
                isScreenResumed = true,
                hasFocusedContent = true,
                previewArmed = true,
                firstFrameReady = true,
                readyAnimeId = "old-anime",
                readySourceId = "source-a",
                focusedAnimeId = "new-anime",
                focusedSourceId = "source-a"
            )
        )
    }

    @Test
    fun previewLoadRetriesOnlyTheCurrentRequestOnce() {
        assertTrue(shouldRetryPreviewLoad("preview-a", "preview-a", retryCount = 0))
        assertFalse(shouldRetryPreviewLoad("preview-a", "preview-a", retryCount = 1))
        assertFalse(shouldRetryPreviewLoad("preview-a", "preview-b", retryCount = 0))
    }
}
