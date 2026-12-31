package com.jing.sakura.compose.screen

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.espresso.Espresso
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.theme.AulamaTvRoot
import com.jing.sakura.player.Tv4kMode
import com.jing.sakura.player.mac.Mac4kLevel
import com.jing.sakura.player.mac.MacAssistConfig
import com.jing.sakura.player.mac.MacConnectionIssue
import com.jing.sakura.player.mac.MacControl
import com.jing.sakura.player.mac.MacHdrLevel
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

    private fun continueFromNotice() {
        val proceed = hasText("繼續") or hasText("继续") or hasText("Continue")
        if (compose.onAllNodes(proceed).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(proceed).performClick()
        }
    }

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
        continueFromNotice()
        compose.waitForIdle()
    }

    @Test fun englishValuesFitAndKeepTheTrackStableAtBothFontSizes() {
        var scale by mutableFloatStateOf(1.2f)
        var mac by mutableStateOf(true)
        var hdr by mutableStateOf(true)
        var local by mutableStateOf(Tv4kMode.QUALITY)
        var config by mutableStateOf(MacAssistConfig(Mac4kLevel.QUALITY, MacHdrLevel.MEDIUM))
        compose.setContent {
            AulamaTvRoot {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.English,
                    LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    val assisted = if (mac) MacControl.Connected(true, config, hdr, { config = it }, {}) else null
                    PictureControls(local, {}, {}, false, assisted) { local = it }
                }
            }
        }
        continueFromNotice()
        fun fits(label: String): Int {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val result = layouts.single()
            assertFalse("$label clipped at font scale $scale", result.hasVisualOverflow)
            assertEquals(1, result.lineCount)
            return result.size.width
        }
        for (font in listOf(1.2f, 1f)) {
            compose.runOnIdle { scale = font; mac = true; hdr = true }
            compose.waitForIdle()
            val width = fits("Quality")
            fits("Medium")
            fits("Neutral")
            quality.assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            assertEquals(width, fits("Balanced"))
            quality.performKeyInput { pressKey(Key.DirectionRight) }
            assertEquals(width, fits("Quality"))
            compose.runOnIdle { hdr = false }
            fits("Unavailable")
            compose.runOnIdle { local = Tv4kMode.QUALITY; mac = false }
            compose.waitForIdle()
            quality.assertIsFocused().assertTextContains("Quality")
            val localWidth = fits("Quality")
            quality.performKeyInput { pressKey(Key.DirectionLeft) }
            assertEquals(localWidth, fits("Balanced"))
        }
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

    @Test fun connectCancelRetryAndDisconnectKeepThePanelOpen() {
        var attempts = 0
        var disconnects = 0
        var mac by mutableStateOf<MacControl?>(null)
        fun local(paired: Boolean = false, issue: MacConnectionIssue? = null) =
            MacControl.Local(paired, issue) { attempts++ }
        mac = local()
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                PictureControls(Tv4kMode.OFF, { closed++ }, {}, false, mac) { updates.add(it) }
            }
        }
        continueFromNotice()
        compose.onNodeWithText("電視本機").assertIsDisplayed()
        quality.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("連接 MacBook").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, attempts); mac = MacControl.Connecting(null) { mac = local() } }
        compose.onNodeWithText("正在連接 Mac…").assertIsDisplayed()
        compose.onNodeWithText("取消連線").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        quality.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithText("連接 MacBook").assertIsFocused().performTouchInput { click() }
        compose.runOnIdle { assertEquals(2, attempts); mac = local(issue = MacConnectionIssue.NOT_FOUND) }
        compose.onNodeWithText("找不到 Mac", substring = true).assertIsDisplayed()
        compose.onNodeWithText("重試連線").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(3, attempts)
            mac = MacControl.Connected(true, MacAssistConfig.DEFAULT, true, {}, disconnect = {
                disconnects++
                mac = local(paired = true)
            })
        }
        compose.onNodeWithText("電腦輔助運算").assertIsDisplayed()
        quality.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithContentDescription("HDR 增強").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("斷開 Mac 連線").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("Mac 已配對").assertIsDisplayed()
        quality.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("重新連接 Mac").assertIsFocused().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(4, attempts)
            assertEquals(1, disconnects)
            assertEquals(0, closed)
            assertTrue(updates.isEmpty())
        }
    }

    @Test fun firstPairingKeepsLeadingZeroAndBackCancelsAndClosesThePanel() {
        val local = MacControl.Local(false, null) {}
        var mac by mutableStateOf<MacControl>(local)
        mac = MacControl.Connecting("012345") { mac = local }
        var panelBack: (() -> Unit)? = null
        compose.setContent {
            var visible by remember { mutableStateOf(true) }
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Cantonese) {
                if (visible) PictureControls(Tv4kMode.OFF, { closed++; visible = false }, { closing++ },
                    false, mac, registerBack = { panelBack = it }) {}
            }
        }
        continueFromNotice()
        compose.onNodeWithText("012345").assertIsDisplayed()
        compose.onNodeWithText("取消連線").assertIsFocused()
        // The player forwards Back to this callback when it hosts the panel in its window.
        compose.runOnIdle { checkNotNull(panelBack).invoke() }
        compose.onNodeWithText("012345").assertDoesNotExist()
        quality.assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(local, mac)
            assertEquals(1, closing)
            assertEquals(1, closed)
            assertEquals(null, panelBack)
        }
    }

    @Test fun connectedDoesNotMeanProcessingAndUnsupportedHdrIsSkipped() {
        var config by mutableStateOf(MacAssistConfig(upscale = Mac4kLevel.OFF))
        var disconnected = false
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Simplified) {
                PictureControls(Tv4kMode.OFF, {}, {}, false, MacControl.Connected(
                    config.isEnabled, config, false, { config = it }, { disconnected = true }
                )) {}
            }
        }
        continueFromNotice()
        compose.onNodeWithText("电视本机").assertIsDisplayed()
        compose.onNodeWithText("Mac 已连接").assertIsDisplayed()
        compose.onNodeWithContentDescription("HDR 增强").assertIsNotEnabled()
        quality.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("电脑辅助运算").assertIsDisplayed()
        quality.performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("断开 Mac 连接").assertIsFocused().performTouchInput { click() }
        compose.runOnIdle { assertTrue(disconnected) }
    }

    @Test fun saverIsSelectableWhereSupported() {
        open(includeSaver = true)
        compose.mainClock.autoAdvance = false
        try {
            quality.performKeyInput { pressKey(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(100)
            quality.assertTextContains("省電")
            quality.performKeyInput { pressKey(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(100)
            quality.assertTextContains("快速")
            assertTrue(updates.isEmpty())
            compose.mainClock.advanceTimeBy(1_100)
            assertEquals(listOf(Tv4kMode.FAST), updates)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
