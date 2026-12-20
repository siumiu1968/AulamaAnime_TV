package com.jing.sakura.compose.screen

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.Espresso
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.player.Tv4kMode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class PictureControlsTest {
    @get:Rule val compose = createComposeRule()
    private val updates = mutableListOf<Tv4kMode>()
    private var closing = 0
    private var closed = 0
    private val quality get() = compose.onNodeWithContentDescription("4K")

    private fun open(initialMode: Tv4kMode = Tv4kMode.OFF, includeSaver: Boolean = false) {
        compose.setContent {
            var mode by remember { mutableStateOf(initialMode) }
            var visible by remember { mutableStateOf(true) }
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                if (visible) PictureControls(mode, close = { closed++; visible = false },
                    showControls = { closing++ }, includeSaver = includeSaver) { next ->
                    mode = next
                    updates.add(next)
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun rapidStepsStopAtBothEndsAndOkReturnsToPlayer() {
        open()
        compose.onNodeWithContentDescription("HDR").assertDoesNotExist()
        quality.assertIsFocused().performKeyInput { repeat(5) { pressKey(Key.DirectionRight) } }
        quality.assertTextContains("畫質")
        assertTrue(updates.isEmpty())
        quality.performKeyInput { repeat(5) { pressKey(Key.DirectionLeft) } }
        quality.assertTextContains("關閉")
        assertTrue(updates.isEmpty())
        quality.performKeyInput { repeat(3) { pressKey(Key.DirectionRight) } }
        quality.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, closing)
            assertEquals(1, closed)
            assertEquals(listOf(Tv4kMode.QUALITY), updates)
        }
        quality.assertDoesNotExist()
    }

    @Test fun holdRepeatsAndStopsOnRelease() {
        open()
        // The local slider must share the player window and have input focus.
        Espresso.onView(isRoot()).check { view, error ->
            if (error != null) throw error
            assertTrue(view.hasWindowFocus())
        }
        quality.assertIsFocused()
        compose.mainClock.autoAdvance = false
        try {
            quality.performKeyInput { keyDown(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(2_000)
            quality.assertTextContains("畫質")
            assertTrue(updates.isEmpty())
            quality.performKeyInput { keyUp(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(800)
            assertTrue(updates.isEmpty())
            compose.mainClock.advanceTimeBy(400)
            assertEquals(listOf(Tv4kMode.QUALITY), updates)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun deltasSpacedBeyondTheOldDelayStillCommitOnlyTheFinalLevel() {
        open()
        compose.mainClock.autoAdvance = false
        try {
            repeat(3) {
                quality.performKeyInput { pressKey(Key.DirectionRight) }
                compose.mainClock.advanceTimeBy(600)
                assertTrue(updates.isEmpty())
            }
            quality.assertTextContains("畫質")
            compose.mainClock.advanceTimeBy(600)
            assertEquals(listOf(Tv4kMode.QUALITY), updates)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun tabAccessibilityTouchAndBackKeepLiveValues() {
        open(Tv4kMode.QUALITY)
        quality.performKeyInput { pressKey(Key.Tab) }
        quality.assertIsFocused().performSemanticsAction(SemanticsActions.SetProgress) { it(.9f) }
        quality.assertTextContains("快速")
        quality.performTouchInput { click(Offset(width * .18f, centerY)) }
        quality.assertTextContains("關閉")
        quality.performTouchInput { click(Offset(width * .70f, centerY)) }
        quality.assertTextContains("畫質")
        Espresso.pressBack()
        compose.runOnIdle {
            assertEquals(1, closing)
            assertEquals(1, closed)
            assertEquals(listOf(Tv4kMode.QUALITY), updates)
        }
    }

    @Test fun macPairingFollowsRemoteTouchAndBack() {
        var presses = 0
        compose.setContent {
            var stage by remember { mutableIntStateOf(0) }
            var open by remember { mutableStateOf(true) }
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                if (open) PictureControls(Tv4kMode.OFF, close = { open = false }, showControls = {},
                    includeSaver = false, mac = com.jing.sakura.player.mac.MacControl(
                        listOf("Mac 4K HDR","停止 Mac 4K HDR")[stage],
                        { presses++; stage = 1 - stage }, active = stage == 1
                    )) {}
            }
        }
        quality.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("Mac 4K HDR").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        quality.assertDoesNotExist()
        compose.onNodeWithText("停止 Mac 4K HDR").assertIsFocused().performTouchInput { click() }
        quality.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithText("Mac 4K HDR").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        quality.assertIsFocused()
        Espresso.pressBack()
        compose.waitForIdle()
        quality.assertDoesNotExist()
        assertEquals(2, presses)
    }

    @Test fun firstPairingKeepsLeadingZeroAndCanBeCancelled() {
        compose.setContent {
            var pin by remember { mutableStateOf<String?>("012345") }
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Cantonese) {
                PictureControls(Tv4kMode.OFF, close = {}, showControls = {}, includeSaver = false,
                    mac = com.jing.sakura.player.mac.MacControl("取消連線", { pin = null }, code = pin)) {}
            }
        }
        compose.onNodeWithText("012345").assertExists()
        compose.onNodeWithText("取消連線").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("012345").assertDoesNotExist()
        quality.assertIsFocused()
    }

    @Test fun forgetMacRunsOnceAndClosesPanel() {
        var removed = 0
        compose.setContent {
            var open by remember { mutableStateOf(true) }
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                if (open) PictureControls(Tv4kMode.OFF, close = { open = false }, showControls = {},
                    includeSaver = false, mac = com.jing.sakura.player.mac.MacControl(
                        "Mac 4K HDR", {}, forget = { removed++ })) {}
            }
        }
        quality.performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("Mac 4K HDR").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("解除 Mac 配對").assertIsFocused().performKeyInput {
            pressKey(Key.DirectionCenter)
            pressKey(Key.DirectionCenter)
        }
        compose.waitForIdle()
        quality.assertDoesNotExist()
        assertEquals(1,removed)
    }

    @Test fun saverIsSelectableWhereSupported() {
        open(includeSaver = true)
        quality.performKeyInput { pressKey(Key.DirectionRight) }
        quality.assertTextContains("省電")
        quality.performKeyInput { pressKey(Key.DirectionRight) }
        quality.assertTextContains("快速")
        assertTrue(updates.isEmpty())
        compose.mainClock.advanceTimeBy(1_100)
        assertEquals(listOf(Tv4kMode.FAST), updates)
    }
}
