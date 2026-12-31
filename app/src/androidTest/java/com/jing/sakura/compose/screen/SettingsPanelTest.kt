package com.jing.sakura.compose.screen

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import com.jing.sakura.TvOptions
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.filters.SdkSuppress
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.TvPreviewPreferences
import com.jing.sakura.home.PreviewTimer
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SettingsPanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun movingOffTheLanguageRowCancelsTheSwitchEvenWithReducedMotion() {
        val reduced = TvOptions.simpleMotion
        val focus = FocusRequester()
        val saved = mutableListOf<TvLanguage>()
        var reloads = 0
        try {
            TvOptions.simpleMotion = true
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.English) {
                    Column {
                        LanguageSetting(Modifier.width(300.dp).focusRequester(focus), { saved.add(it) }) { reloads++ }
                        androidx.compose.material3.Text("Next", Modifier.focusable())
                    }
                }
            }
            compose.runOnIdle { focus.requestFocus() }
            compose.mainClock.autoAdvance = false
            val row = compose.onNodeWithText("Language")
            row.performKeyInput { pressKey(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(1700)
            row.performKeyInput { pressKey(Key.DirectionDown) }
            compose.mainClock.advanceTimeBy(3000)
            compose.onNodeWithText("Next").assertIsFocused()
            row.assertTextContains("English")
            compose.runOnIdle {
                assertTrue(saved.isEmpty())
                assertEquals(0, reloads)
            }
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnIdle { TvOptions.simpleMotion = reduced }
        }
    }

    @Test fun languagePillWaitsForReleaseThenFillsBeforeSwitchingToEnglish() {
        val saved = mutableListOf<TvLanguage>()
        var reloads = 0
        val focus = FocusRequester()
        val reduced = TvOptions.simpleMotion
        try {
            TvOptions.simpleMotion = false
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Simplified) {
                    LanguageSetting(Modifier.width(300.dp).focusRequester(focus), { saved.add(it) }) { reloads++ }
                }
            }
            compose.runOnIdle { focus.requestFocus() }
            val row = compose.onNode(isFocused())
            compose.mainClock.autoAdvance = false
            fun colors(): Pair<Color, Color> {
                val pixels = row.captureToImage().toPixelMap()
                return pixels[pixels.width / 4, pixels.height / 6] to
                    pixels[pixels.width * 3 / 4, pixels.height / 6]
            }
            row.performKeyInput { keyDown(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(3100)
            row.assertTextContains("English")
            compose.runOnIdle { assertTrue(saved.isEmpty()) }
            row.performKeyInput { keyUp(Key.DirectionRight) }
            compose.mainClock.advanceTimeBy(420)
            assertEquals(Color.White to Color.White, colors())
            compose.mainClock.advanceTimeBy(1100)
            val middle = colors()
            assertTrue(middle.first.blue > middle.first.red)
            assertEquals(Color.White, middle.second)
            compose.mainClock.advanceTimeBy(860)
            assertTrue(colors().second != Color.White)
            compose.runOnIdle { assertTrue(saved.isEmpty()) }
            compose.mainClock.advanceTimeBy(300)
            compose.runOnIdle {
                assertEquals(listOf(TvLanguage.English), saved)
                assertEquals(1, reloads)
            }
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnIdle { TvOptions.simpleMotion = reduced }
        }
    }

    @Test fun onlyTheLastLanguageCommitsAfterChargingAndLeavingCancelsIt() {
        val language = mutableStateOf(TvLanguage.English)
        val visible = mutableStateOf(true)
        val saved = mutableListOf<TvLanguage>()
        var reloads = 0
        val focus = FocusRequester()
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides language.value) {
                if (visible.value) LanguageSetting(Modifier.focusRequester(focus), {
                    saved.add(it)
                    language.value = it
                }) { reloads++ }
            }
        }
        compose.runOnIdle { focus.requestFocus() }
        compose.mainClock.autoAdvance = false
        try {
            fun step(key: Key) {
                compose.onNode(isFocused()).performKeyInput { pressKey(key) }
                compose.mainClock.advanceTimeBy(300)
            }
            step(Key.DirectionRight)
            compose.mainClock.advanceTimeBy(2100)
            step(Key.DirectionRight)
            compose.mainClock.advanceTimeBy(2100)
            compose.onNode(isFocused()).assertTextContains("繁體中文")
            compose.runOnIdle { assertEquals(emptyList<TvLanguage>(), saved) }
            compose.mainClock.advanceTimeBy(900)
            compose.runOnIdle {
                assertEquals(listOf(TvLanguage.Traditional), saved)
                assertEquals(1, reloads)
            }
            step(Key.DirectionRight)
            compose.runOnIdle { assertEquals(TvLanguage.Simplified, saved.last()) }
            step(Key.DirectionRight)
            step(Key.DirectionRight)
            compose.mainClock.advanceTimeBy(3200)
            compose.runOnIdle {
                assertEquals(TvLanguage.Cantonese, saved.last())
                assertEquals(1, reloads)
            }
            step(Key.DirectionLeft)
            compose.runOnIdle { visible.value = false }
            compose.mainClock.advanceTimeBy(3500)
            compose.runOnIdle {
                assertEquals(1, reloads)
                assertEquals(false, TvLanguage.English in saved)
            }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun englishSettingsExposeLanguageAndCommentControls() {
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.English) {
                Preferences(null, false, {}, {}, {}, {}, {}, null, {})
            }
        }
        compose.onNodeWithText("Interface and sound").performTouchInput { click() }
        compose.onNodeWithText("Language").assertIsFocused().assertTextContains("English")
        compose.onNodeWithText("Back to settings").performTouchInput { click() }
        compose.onNodeWithText("Interface and sound").assertIsFocused().performKeyInput { repeat(2) { pressKey(Key.DirectionDown) } }
        compose.onNodeWithText("Comments").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("Show comments").assertIsFocused().assertIsToggleable()
        listOf("Text size", "Opacity", "Rows").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            repeat(4) { compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) } }
            compose.onNodeWithText("About translation").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("Back").assertIsFocused().performClick()
            compose.onNodeWithText("About translation").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("Back to settings").assertIsFocused()
        }
    }

    @Test fun englishCommentToggleKeepsTheChineseChoiceAndOffersTheModelNotice() {
        val previous = TvOptions.commentsFor(true)
        val chinese = TvOptions.comments
        try {
            TvOptions.comments = true
            TvOptions.setCommentsFor(true, false)
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.English) {
                    CommentControls(true, {}, episodeCommentsEmpty = true) {}
                }
            }
            compose.onNodeWithText("Show comments").assertIsOff().assertIsFocused()
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                compose.onNodeWithText("30 MB", substring = true).assertIsDisplayed()
            }
            compose.onNodeWithText("Show comments").performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("Show comments").assertIsOn()
            compose.runOnIdle { TvOptions.comments = false }
            compose.onNodeWithText("Show comments").assertIsOn().performClick()
            compose.onNodeWithText("Show comments").assertIsOff()
            assertEquals(false, TvOptions.comments)
        } finally {
            compose.runOnIdle {
                TvOptions.comments = chinese
                TvOptions.setCommentsFor(true, previous)
            }
        }
    }

    @Test fun pictureNoticeAllowsContinueAndDelaysOnlyTheOptOut() {
        val choices = mutableListOf<Boolean>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                PictureNotice { choices.add(it) }
            }
        }
        compose.mainClock.advanceTimeBy(350)
        compose.onNodeWithText("播放教學", substring = true).assertExists()
        compose.onNodeWithText("連接 MacBook", substring = true).assertDoesNotExist()
        compose.onNodeWithText("不再顯示", substring = true).assertHasNoClickAction()
        compose.onNodeWithText("繼續").performClick()
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("不再顯示", substring = true).assertHasNoClickAction()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("不再顯示").performClick()
        compose.runOnIdle { assertEquals(listOf(false, true), choices) }
    }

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

    @Test fun playbackChoicesWorkWithPreviewsOffAndKeepTheirValuesOnReopen() {
        val prefs = TvPreviewPreferences.get(InstrumentationRegistry.getInstrumentation().targetContext)
        val preview = prefs.previewEnabled.value
        val line = TvOptions.playbackLine
        val intro = TvOptions.introPrompt
        val outro = TvOptions.outroPrompt
        try {
            prefs.setPreviewEnabled(false)
            TvOptions.playbackLine = PlaybackLinePreference.AUTO
            TvOptions.introPrompt = true
            TvOptions.outroPrompt = true
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    Preferences(null, false, {}, {}, {}, {}, {}, null, {})
                }
            }
            val group = compose.onNodeWithText("預覽與播放")
            val picker = compose.onNodeWithText("預設線路")
            val opening = compose.onNodeWithText("跳過片頭提示")
            val ending = compose.onNodeWithText("跳過片尾提示")
            group.performTouchInput { click() }
            compose.onNodeWithText("自動播放預覽").assertIsOff().performKeyInput { pressKey(Key.DirectionDown) }
            picker.assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            picker.assertIsFocused().assertTextContains("後備 B")
            picker.performKeyInput { pressKey(Key.DirectionRight) }
            picker.assertTextContains("自動").performKeyInput { pressKey(Key.DirectionRight) }
            picker.assertTextContains("cyc線路").performKeyInput { pressKey(Key.DirectionDown) }
            opening.assertIsFocused().assertIsOn().performKeyInput { pressKey(Key.DirectionCenter) }
            opening.assertIsOff()
            ending.assertIsOn().performTouchInput { click() }
            ending.assertIsOff()
            compose.onNodeWithText("返回設定").performTouchInput { click() }
            group.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            picker.assertTextContains("cyc線路")
            opening.assertIsOff()
            ending.assertIsOff()
            compose.onNodeWithText("自動播放預覽").performKeyInput { pressKey(Key.Tab) }
            picker.assertIsFocused()
        } finally {
            compose.runOnIdle {
                TvOptions.playbackLine = line
                TvOptions.introPrompt = intro
                TvOptions.outroPrompt = outro
                prefs.setPreviewEnabled(preview)
            }
        }
    }

    @Test fun englishDefaultSourceCyclesWithTheRemoteAndStaysIndependentWhenChangingLanguage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = TvPreviewPreferences.get(context)
        val storage = context.getSharedPreferences("cinema", Context.MODE_PRIVATE)
        val preview = prefs.previewEnabled.value
        val chinese = TvOptions.playbackLine
        val english = TvOptions.englishPlaybackLine
        val rawChinese = storage.getString("playback_line", null)
        val rawEnglish = storage.getString("playback_line_en", null)
        val language = mutableStateOf(TvLanguage.English)
        try {
            prefs.setPreviewEnabled(false)
            TvOptions.playbackLine = PlaybackLinePreference.CYC
            TvOptions.englishPlaybackLine = PlaybackLinePreference.AUTO
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides language.value) {
                    Preferences(null, false, {}, {}, {}, {}, {}, null, {})
                }
            }
            val group = compose.onNodeWithText("Previews & playback")
            val picker = compose.onNodeWithText("Default source")
            group.performTouchInput { click() }
            compose.onNodeWithText("Autoplay previews").assertIsOff().performKeyInput { pressKey(Key.DirectionDown) }
            picker.assertIsFocused().assertTextContains("Auto").performKeyInput { pressKey(Key.DirectionRight) }
            picker.assertTextContains("Source A").performKeyInput { pressKey(Key.DirectionRight) }
            picker.assertTextContains("Source B").performKeyInput { pressKey(Key.DirectionRight) }
            picker.assertTextContains("Auto").performKeyInput { repeat(2) { pressKey(Key.DirectionRight) } }
            picker.assertIsFocused().assertTextContains("Source B")
            compose.onNodeWithText("Back to settings").performTouchInput { click() }
            group.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            picker.assertTextContains("Source B")
            compose.runOnIdle {
                assertEquals("en2", storage.getString("playback_line_en", null))
                assertEquals("cycani", storage.getString("playback_line", null))
                assertEquals(PlaybackLinePreference.ENGLISH_BACKUP, TvOptions.playbackLineFor(EnglishSource.ID))
                assertEquals(PlaybackLinePreference.CYC, TvOptions.playbackLineFor(CycaniSource.SOURCE_ID))
                language.value = TvLanguage.Traditional
            }
            compose.onNodeWithText("自動播放預覽").performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("預設線路").assertIsFocused().assertTextContains("cyc線路")
                .performKeyInput { pressKey(Key.DirectionLeft) }
            compose.onNodeWithText("預設線路").assertTextContains("自動")
            compose.runOnIdle { language.value = TvLanguage.English }
            picker.assertTextContains("Source B")
            compose.runOnIdle {
                assertEquals("auto", storage.getString("playback_line", null))
                assertEquals("en2", storage.getString("playback_line_en", null))
            }
        } finally {
            compose.runOnIdle {
                TvOptions.playbackLine = chinese
                TvOptions.englishPlaybackLine = english
                storage.edit().putString("playback_line", rawChinese).putString("playback_line_en", rawEnglish).apply()
                prefs.setPreviewEnabled(preview)
            }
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

    @Test fun playerCommentPreviewYieldsToEpisodeCommentsAndStopsOnClose() {
        val original = TvOptions.comments
        val hasComments = mutableStateOf(false)
        val allowed = mutableStateOf(true)
        try {
            TvOptions.comments = true
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Simplified) {
                    CommentControls(allowed.value, {}, episodeCommentsEmpty = !hasComments.value) {}
                }
            }
            val preview = compose.onNodeWithContentDescription("弹幕预览")
            val toggle = compose.onNodeWithText("显示弹幕")
            preview.assertIsDisplayed()
            assertTrue(preview.fetchSemanticsNode().boundsInRoot.right < toggle.fetchSemanticsNode().boundsInRoot.left)
            compose.runOnIdle { hasComments.value = true }
            preview.assertDoesNotExist()
            toggle.assertIsFocused()
            compose.runOnIdle {
                hasComments.value = false
                allowed.value = false
            }
            preview.assertDoesNotExist()
            compose.runOnIdle { allowed.value = true }
            preview.assertIsDisplayed()
            compose.onNodeWithText("返回播放").performTouchInput { click() }
            preview.assertDoesNotExist()
        } finally {
            compose.runOnIdle { TvOptions.comments = original }
        }
    }

    @Test fun homeCommentPreviewFollowsToggleAndStopsOnReturn() {
        val original = TvOptions.comments
        try {
            TvOptions.comments = false
            compose.setContent {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Cantonese) {
                    Preferences(null, false, {}, {}, {}, {}, {}, null, {})
                }
            }
            val preview = compose.onNodeWithContentDescription("彈幕預覽")
            compose.onNodeWithText("彈幕").performTouchInput { click() }
            preview.assertDoesNotExist()
            val toggle = compose.onNodeWithText("顯示彈幕")
            toggle.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            preview.assertIsDisplayed()
            assertTrue(preview.fetchSemanticsNode().boundsInRoot.right < toggle.fetchSemanticsNode().boundsInRoot.left)
            toggle.performTouchInput { click() }
            preview.assertDoesNotExist()
            toggle.performTouchInput { click() }
            preview.assertIsDisplayed()
            compose.onNodeWithText("返回設定").performTouchInput { click() }
            preview.assertDoesNotExist()
            compose.onNodeWithText("彈幕").assertIsFocused()
        } finally {
            compose.runOnIdle { TvOptions.comments = original }
        }
    }

    @SdkSuppress(minSdkVersion = 26)
    @Test fun previewRedrawsAllThreeSettingsEvenWithMotionDisabled() {
        val comments = TvOptions.comments
        val simple = TvOptions.simpleMotion
        val size = TvOptions.size
        val opacity = TvOptions.opacity
        val lanes = TvOptions.lanes
        try {
            TvOptions.comments = true
            TvOptions.simpleMotion = true
            TvOptions.size = 14
            TvOptions.opacity = 100
            TvOptions.lanes = 1
            compose.setContent {
                Box(Modifier.fillMaxSize().background(Color.Black)) { DanmakuPreview(250.dp) }
            }
            fun ink(): Float {
                val image = compose.onNodeWithContentDescription("彈幕預覽").captureToImage().toPixelMap()
                var total = 0f
                for (y in 0 until image.height step 2) for (x in 0 until image.width step 2) {
                    total += image[x, y].green
                }
                return total
            }
            val small = ink()
            assertTrue(small > 0)
            compose.runOnIdle { TvOptions.size = 22 }
            val large = ink()
            assertTrue(large > small)
            compose.runOnIdle { TvOptions.lanes = 8 }
            val full = ink()
            assertTrue(full > large * 4)
            compose.runOnIdle { TvOptions.opacity = 25 }
            val dim = ink()
            assertTrue(dim > 0 && dim < full / 2)
        } finally {
            compose.runOnIdle {
                TvOptions.comments = comments
                TvOptions.simpleMotion = simple
                TvOptions.size = size
                TvOptions.opacity = opacity
                TvOptions.lanes = lanes
            }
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
                    CommentControls(true, {}, episodeCommentsEmpty = true) {}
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
                    CommentControls(true, {}, episodeCommentsEmpty = true, showControls = { atClose = TvOptions.opacity }) {}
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

    @Test fun guideLivesInSystemAndReturnsToItsOwnRow() {
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                Preferences(null, false, {}, {}, {}, {}, {}, null, {})
            }
        }
        val guide = compose.onNodeWithText("播放教學")
        guide.assertDoesNotExist()
        compose.onNodeWithText("系統與更新").performTouchInput { click() }
        guide.performKeyInput { repeat(5) { pressKey(Key.DirectionDown) } }
        guide.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        val next = compose.onNodeWithText("下一步")
        next.performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("連接 Mac 增強畫質").assertIsDisplayed()
        val download = compose.onNodeWithText("掃碼下載")
        download.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("下載中心").assertIsDisplayed()
        compose.onNodeWithText("返回設定").assertIsFocused().performKeyInput { pressKey(Key.Back) }
        download.assertIsFocused().performKeyInput { pressKey(Key.Back) }
        next.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("跳過教學").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        guide.assertIsFocused()
        compose.onNodeWithText("返回設定").performTouchInput { click() }
        guide.assertDoesNotExist()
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
        for (label in listOf("預覽同播放", "彈幕", "系統同更新", "回報問題", "網頁版同其他 App", "帳戶")) {
            val group = compose.onNodeWithText(label)
            group.performTouchInput { click() }
            if (label == "回報問題") {
                compose.onNodeWithText("support@aulama.org").assertIsDisplayed()
                compose.onNodeWithText("用手機掃碼寫電郵").assertIsDisplayed()
                back.assertIsFocused()
            }
            if (label == "網頁版同其他 App") {
                compose.onNodeWithText("下載 macOS 同 Android App").assertIsDisplayed()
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
            compose.onNodeWithText("網頁版與其他 App").assertIsDisplayed()
        } finally {
            compose.runOnIdle { TvOptions.hideStarEntry = original }
        }
    }
}
