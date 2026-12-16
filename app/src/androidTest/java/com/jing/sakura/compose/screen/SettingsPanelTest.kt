package com.jing.sakura.compose.screen

import androidx.compose.runtime.CompositionLocalProvider
import com.jing.sakura.TvOptions
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.TvPreviewPreferences
import com.jing.sakura.home.PreviewTimer
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SettingsPanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun reloadRespectsTheViewersSoundChoiceAndDoesNotChangePreviewMute() {
        val effects = TvOptions.effects
        val muted = TvOptions.muted
        val reloads = mutableListOf<Boolean>()
        try {
            TvOptions.effects = true
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    Preferences(null, false, {}, {}, {}, {}, { reloads.add(TvOptions.effects) }, null, {})
                }
            }
            compose.onNodeWithText("介面與音效").performTouchInput { click() }
            val sound = compose.onNodeWithText("介面音效")
            sound.assertIsOn().performTouchInput { click() }
            sound.assertIsOff()
            compose.onNodeWithText("返回設定").performTouchInput { click() }
            compose.onNodeWithText("系統與更新").performTouchInput { click() }
            compose.onNodeWithText("閒置休眠", substring = true).performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("重新載入").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle {
                assertEquals(listOf(false), reloads)
                assertEquals(false, TvOptions.effects)
                assertEquals(muted, TvOptions.muted)
            }
        } finally {
            compose.runOnIdle { TvOptions.effects = effects }
        }
    }

    @Test fun automaticEntryIsIndependentOfPreviewsAndMute() {
        val prefs = TvPreviewPreferences.get(InstrumentationRegistry.getInstrumentation().targetContext)
        val previews = prefs.previewEnabled.value
        val automatic = prefs.autoEnterPlayer.value
        val muted = TvOptions.muted
        try {
            prefs.setPreviewEnabled(true)
            prefs.setAutoEnterPlayer(true)
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    Preferences(null, false, {}, {}, {}, {}, {}, null, {})
                }
            }
            val group = compose.onNodeWithText("預覽與播放")
            val toggle = compose.onNodeWithText("自動進入播放器")
            group.performTouchInput { click() }
            compose.onNodeWithText("自動播放預覽").assertIsOn().performKeyInput {
                repeat(3) { pressKey(Key.DirectionDown) }
            }
            toggle.assertIsFocused().assertIsOn().performKeyInput { pressKey(Key.DirectionCenter) }
            toggle.assertIsOff()
            compose.onNodeWithText("預覽播放時間").assertDoesNotExist()
            compose.onNodeWithText("返回設定").performTouchInput { click() }
            group.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            toggle.assertIsOff().performTouchInput { click() }
            toggle.assertIsOn()
            compose.onNodeWithText("預覽播放時間").assertIsDisplayed()
            compose.onNodeWithText("自動播放預覽").assertIsOn()
            compose.runOnIdle { assertEquals(muted, TvOptions.muted) }
            val mute = compose.onNodeWithText("預覽靜音")
            mute.assertContentDescriptionContains(if (muted) "已靜音" else "有聲音").performTouchInput { click() }
            mute.assertContentDescriptionContains(if (muted) "有聲音" else "已靜音")
            toggle.assertIsOn()
        } finally {
            compose.runOnIdle { TvOptions.muted = muted }
            prefs.setPreviewEnabled(previews)
            prefs.setAutoEnterPlayer(automatic)
        }
    }

    @Test fun timeControlsHandleLeftRightWithoutClosingThePanelAndKeepTheirOwnValues() {
        val prefs = TvPreviewPreferences.get(InstrumentationRegistry.getInstrumentation().targetContext)
        val enabled = prefs.previewEnabled.value
        val automatic = prefs.autoEnterPlayer.value
        val timers = PreviewTimer.entries.associateWith { prefs.timing(it).value }
        try {
            prefs.setPreviewEnabled(true)
            prefs.setAutoEnterPlayer(true)
            PreviewTimer.entries.forEach { prefs.setTiming(it, it.defaultMs) }
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    Preferences(null, false, {}, {}, {}, {}, {}, "A", {})
                }
            }
            val group = compose.onNodeWithText("預覽與播放")
            val primary = compose.onNodeWithText("自動播放預覽")
            val dwell = compose.onNodeWithText("封面停留時間")
            val playback = compose.onNodeWithText("預覽播放時間")
            group.performTouchInput { click() }
            primary.performKeyInput { pressKey(Key.DirectionDown) }
            dwell.assertIsFocused().assertTextContains("5 秒").performKeyInput {
                repeat(4) { pressKey(Key.DirectionRight) }
                pressKey(Key.DirectionLeft)
            }
            dwell.assertIsFocused().assertTextContains("8 秒").performKeyInput {
                repeat(3) { pressKey(Key.DirectionDown) }
            }
            playback.assertIsFocused().assertTextContains("60 秒").performKeyInput {
                repeat(3) { pressKey(Key.DirectionLeft) }
            }
            playback.assertIsFocused().assertTextContains("45 秒")
            playback.performTouchInput { click(percentOffset(.92f, .5f)) }
            playback.assertTextContains("50 秒")
            playback.performTouchInput { click(percentOffset(.59f, .5f)) }
            playback.assertTextContains("45 秒")
            primary.performTouchInput { click() }
            dwell.assertDoesNotExist()
            playback.assertDoesNotExist()
            primary.performTouchInput { click() }
            compose.onNodeWithText("返回設定").performTouchInput { click() }
            group.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            dwell.assertTextContains("8 秒")
            playback.assertTextContains("45 秒")
            primary.assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            group.assertIsFocused()
        } finally {
            prefs.setPreviewEnabled(enabled)
            prefs.setAutoEnterPlayer(automatic)
            timers.forEach { (timer, value) -> prefs.setTiming(timer, value) }
        }
    }

    @Test fun playerArrowsFineTuneAndConfirmKeepsCommentPresets() {
        val font = TvOptions.size
        val opacity = TvOptions.opacity
        val lanes = TvOptions.lanes
        try {
            TvOptions.size = 18
            TvOptions.opacity = 85
            TvOptions.lanes = 5
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Simplified) {
                    CommentControls(true, {}) {}
                }
            }
            compose.onNodeWithText("显示弹幕").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            val size = compose.onNodeWithText("弹幕字体")
            size.assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            size.assertTextContains("17").performKeyInput { pressKey(Key.DirectionCenter) }
            size.assertTextContains("18").performKeyInput { pressKey(Key.Tab) }
            val amount = compose.onNodeWithText("不透明度")
            amount.assertIsFocused().performKeyInput {
                repeat(4) { pressKey(Key.DirectionRight) }
                pressKey(Key.DirectionLeft)
            }
            amount.assertTextContains("88%").performKeyInput { pressKey(Key.DirectionCenter) }
            amount.assertTextContains("100%").performKeyInput { pressKey(Key.DirectionRight) }
            amount.assertTextContains("100%").performKeyInput { pressKey(Key.DirectionDown) }
            val rows = compose.onNodeWithText("弹幕行数")
            rows.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            rows.assertTextContains("6").performKeyInput { pressKey(Key.DirectionCenter) }
            rows.assertTextContains("8").performTouchInput { click() }
            rows.assertTextContains("3")
            amount.performTouchInput { click() }
            amount.assertTextContains("60%").performTouchInput { click(percentOffset(.92f, .5f)) }
            amount.assertTextContains("61%")
        } finally {
            compose.runOnIdle {
                TvOptions.size = font
                TvOptions.opacity = opacity
                TvOptions.lanes = lanes
            }
        }
    }

    @Test fun holdingAnArrowStopsOnReleaseAndOnFocusChange() {
        val opacity = TvOptions.opacity
        val idle = TvOptions.idleMinutes
        val rows = TvOptions.lanes
        try {
            TvOptions.opacity = 60
            TvOptions.idleMinutes = 10
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    Preferences(null, false, {}, {}, {}, {}, {}, null, {})
                }
            }
            compose.onNodeWithText("系統與更新").performTouchInput { click() }
            val sleep = compose.onNodeWithText("閒置休眠")
            sleep.assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            sleep.assertTextContains("9 分鐘").performKeyInput { pressKey(Key.DirectionCenter) }
            sleep.assertTextContains("10 分鐘")
            compose.onNodeWithText("返回設定").performTouchInput { click() }
            compose.onNodeWithText("彈幕").performTouchInput { click() }
            compose.onNodeWithText("顯示彈幕").performKeyInput { repeat(2) { pressKey(Key.DirectionDown) } }
            val amount = compose.onNodeWithText("不透明度")
            amount.assertIsFocused()
            compose.mainClock.autoAdvance = false
            amount.performKeyInput { keyDown(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(610)
            amount.performKeyInput { keyUp(Key.DirectionRight) }
            val released = TvOptions.opacity
            assertTrue(released in 62..85)
            compose.mainClock.advanceTimeBy(500)
            assertEquals(released, TvOptions.opacity)
            amount.performKeyInput { keyDown(Key.DirectionLeft) }
            compose.mainClock.advanceTimeBy(540)
            amount.performKeyInput { pressKey(Key.DirectionDown) }
            val lostFocus = TvOptions.opacity
            assertTrue(lostFocus < released - 1)
            compose.mainClock.advanceTimeBy(600)
            compose.onNodeWithText("彈幕行數").assertIsFocused().performKeyInput { keyUp(Key.DirectionLeft) }
            assertEquals(lostFocus, TvOptions.opacity)
            assertEquals(rows, TvOptions.lanes)
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnIdle {
                TvOptions.opacity = opacity
                TvOptions.idleMinutes = idle
                TvOptions.lanes = rows
            }
        }
    }

    @Test fun closingPlayerPanelStopsAHeldArrowBeforeTheReturnAnimation() {
        val original = TvOptions.opacity
        var atClose = -1
        try {
            TvOptions.opacity = 40
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    CommentControls(true, {}, showControls = { atClose = TvOptions.opacity }) {}
                }
            }
            compose.onNodeWithText("顯示彈幕").performKeyInput { repeat(2) { pressKey(Key.DirectionDown) } }
            val amount = compose.onNodeWithText("不透明度")
            amount.assertIsFocused()
            compose.mainClock.autoAdvance = false
            amount.performKeyInput { keyDown(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(550)
            compose.onNodeWithText("返回播放").performTouchInput { click() }
            compose.mainClock.advanceTimeBy(600)
            amount.performKeyInput { keyUp(Key.DirectionRight) }
            compose.runOnIdle {
                assertTrue(atClose > 41)
                assertEquals(atClose, TvOptions.opacity)
            }
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnIdle { TvOptions.opacity = original }
        }
    }

    @Test fun changingGroupsAndReopeningStarRestoresFocus() {
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Cantonese) {
                Preferences(null, false, {}, {}, {}, {}, {}, null, {})
            }
        }
        val account = compose.onNodeWithText("帳戶")
        val star = compose.onNodeWithText("GitHub Star")
        val sound = compose.onNodeWithText("介面同音效")
        val back = compose.onNodeWithText("返回設定")
        account.assertIsFocused().performKeyInput { repeat(7) { pressKey(Key.DirectionDown) } }
        repeat(2) {
            star.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            back.assertIsFocused()
            back.performTouchInput { click() }
        }
        star.assertIsFocused().performKeyInput { repeat(7) { pressKey(Key.DirectionUp) } }
        account.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        sound.assertIsFocused().performTouchInput { click() }
        compose.onNodeWithText("介面音效", substring = true).assertIsDisplayed()
        compose.onNodeWithText("背景音樂", substring = true).assertDoesNotExist()
        back.performTouchInput { click() }
        sound.assertIsFocused()
        for (label in listOf("預覽同播放", "彈幕", "系統同更新", "回報問題", "網頁版同 Android App", "帳戶")) {
            val group = compose.onNodeWithText(label)
            group.performTouchInput { click() }
            if (label == "回報問題") {
                compose.onNodeWithText("support@aulama.org").assertIsDisplayed()
                compose.onNodeWithText("用手機掃碼寫電郵").assertIsDisplayed()
                back.assertIsFocused()
            }
            if (label == "網頁版同 Android App") {
                compose.onNodeWithText("網頁版同手機版，仲有更多功能").assertIsDisplayed()
                compose.onNodeWithText("網頁版").assertIsDisplayed()
                compose.onNodeWithText("下載中心").assertIsDisplayed()
            }
            back.assertIsDisplayed().performTouchInput { click() }
            group.assertIsFocused()
        }
    }

    @Test fun hidingStarRemovesOnlyItsEntryAfterReopening() {
        val original = TvOptions.hideStarEntry
        try {
            TvOptions.hideStarEntry = false
            val visible = mutableStateOf(true)
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    if (visible.value) Preferences(null, false, {}, {}, {}, {}, {}, null, {})
                }
            }
            val star = compose.onNodeWithText("GitHub Star")
            star.performTouchInput { click() }
            compose.onNodeWithText("返回設定").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNodeWithText("不再顯示").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            star.assertDoesNotExist()
            compose.onNodeWithText("帳戶").assertIsFocused()
            compose.runOnIdle { visible.value = false }
            compose.runOnIdle { visible.value = true }
            star.assertDoesNotExist()
            compose.onNodeWithText("回報問題").assertIsDisplayed()
            compose.onNodeWithText("網頁版與 Android App").assertIsDisplayed()
        } finally {
            compose.runOnIdle { TvOptions.hideStarEntry = original }
        }
    }
}
