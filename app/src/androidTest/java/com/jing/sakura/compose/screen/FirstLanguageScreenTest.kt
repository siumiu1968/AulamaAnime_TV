package com.jing.sakura.compose.screen

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.jing.sakura.TvSession
import com.jing.sakura.TvOptions
import androidx.test.filters.SdkSuppress
import java.util.concurrent.atomic.AtomicBoolean
import com.jing.sakura.compose.common.ChineseText
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.home.FirstLaunchSupportStore
import com.jing.sakura.home.SupportAudience
import com.jing.sakura.home.WelcomePage
import com.jing.sakura.auth.AuthUiState
import com.jing.sakura.auth.DeviceCode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class FirstLanguageScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun onlyColdLaunchHoldsTheDockedLogoAndMissingArtworkCannotBlockIt() {
        val original = TvOptions.simpleMotion
        compose.mainClock.autoAdvance = false
        try {
            TvOptions.simpleMotion = false
            var drawing by mutableStateOf(false)
            var ready by mutableStateOf(true)
            var cold = false
            var warm = false
            compose.setContent {
                cold = homeRevealReady(true, drawing, ready, coldStart = true)
                warm = homeRevealReady(true, drawing, ready, coldStart = false)
            }
            compose.mainClock.advanceTimeBy(3_000)
            compose.runOnIdle { assertEquals(false, cold); drawing = true }
            compose.mainClock.advanceTimeBy(1_850)
            compose.runOnIdle { assertEquals(true, warm); assertEquals(false, cold) }
            compose.mainClock.advanceTimeBy(350)
            compose.runOnIdle { assertEquals(true, cold); ready = false }
            compose.mainClock.advanceTimeBy(80)
            compose.runOnIdle { assertEquals(false, cold) }
            compose.mainClock.advanceTimeBy(2_000)
            compose.runOnIdle { assertEquals(true, cold) }
        } finally {
            TvOptions.simpleMotion = original
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun systemLanguageSetsFocusButDoesNotRewriteTheOtherChoices() {
        val selected = mutableListOf<TvLanguage>()
        var current by mutableStateOf(TvLanguage.Traditional)
        val names = mapOf("zh-TW" to "繁體中文", "zh-CN" to "简体中文", "zh-HK" to "廣東話")
        compose.setContent {
            key(current) {
                CompositionLocalProvider(LocalTvLanguage provides current) {
                    FirstLaunchPages(true, SupportAudience.NewInstall, onDismiss = {}, animate = false) { selected.add(it) }
                }
            }
        }
        for ((tag, label) in names) {
            val language = TvLanguage.fromSystemLanguageTag(tag)
            compose.runOnIdle { current = language }
            compose.waitForIdle()
            names.values.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
            compose.onNodeWithContentDescription(when (tag) { "zh-CN" -> "请选择语言"; "zh-HK" -> "請揀語言"; else -> "請選擇語言" }).assertExists()
            compose.onNodeWithText(label).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { assertEquals(language, selected.last()) }
        }
        compose.onNodeWithContentDescription("歡迎嚟到 Aulama Anime TV").assertExists()
        compose.onNodeWithText("廣東話").performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithContentDescription("請選擇語言").assertExists()
        compose.onNodeWithText("繁體中文").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithContentDescription("请选择语言").assertExists()
        compose.onNodeWithText("简体中文").assertIsFocused()
        compose.onNodeWithText("繁體中文").performTouchInput { click() }
        compose.runOnIdle { assertEquals(TvLanguage.Traditional, selected.last()) }
    }

    @SdkSuppress(minSdkVersion = 26)
    @Test fun independentOpeningPreparesTheLayoutBeforeRevealingAndWaitsForHome() {
        val prepared = AtomicBoolean()
        val drawn = AtomicBoolean()
        val done = AtomicBoolean()
        val failed = AtomicBoolean()
        var ready by mutableStateOf(false)
        compose.setContent {
            SurfaceOpening(
                active = true, ready = ready,
                onPrepare = { show ->
                    if (show) {
                        assertEquals(true, prepared.get())
                        drawn.set(true)
                    } else prepared.set(true)
                },
                done = { done.set(true) }, onFailure = { failed.set(true) }
            )
        }
        compose.waitUntil(8000) { drawn.get() || failed.get() }
        assertEquals(false, failed.get())
        assertEquals(false, done.get())
        compose.runOnIdle { ready = true }
        compose.waitUntil(5000) { done.get() || failed.get() }
        assertEquals(true, done.get())
    }

    @Test fun filmHandoffOnlyRevealsHomeWithoutReplayingTheGlide() {
        var active by mutableStateOf(true)
        var prepared = 0
        var finished = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ComposedOpening(active, ready = true, onPrepare = { prepared++ }, animate = true,
                initialMillis = DOCK_END, auroraMillis = OPENING_HOME_MOVIE_MS) { finished++ }
        }
        compose.mainClock.advanceTimeBy(80)
        compose.runOnIdle {
            assertEquals(1, prepared)
            active = false
        }
        compose.mainClock.advanceTimeBy(4_000)
        compose.runOnIdle {
            assertEquals(0, finished)
            active = true
        }
        compose.mainClock.advanceTimeBy(HOME_REVEAL_DURATION + 80L)
        compose.runOnIdle {
            assertEquals(1, prepared)
            assertEquals(1, finished)
        }
    }

    @Test fun returnOpeningKeepsTheTraceClearAndWaitsForTheDestinationBeforeDocking() {
        var active by mutableStateOf(true)
        var ready by mutableStateOf(false)
        var prepared = 0
        var finished = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ComposedOpening(active, ready, onPrepare = { prepared++ }, animate = true) { finished++ }
        }
        compose.mainClock.advanceTimeBy(1150)
        compose.runOnIdle { active = false }
        compose.mainClock.advanceTimeBy(4000)
        compose.runOnIdle {
            assertEquals(0, prepared)
            active = true
        }
        compose.mainClock.advanceTimeBy(1300)
        compose.runOnIdle { assertEquals(0, prepared) }
        compose.mainClock.advanceTimeBy(500)
        compose.runOnIdle { assertEquals(1, prepared) }
        compose.mainClock.advanceTimeBy(2500)
        compose.runOnIdle {
            assertEquals(0, finished)
            ready = true
        }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle { assertEquals(0, finished) }
        compose.mainClock.advanceTimeBy(900)
        compose.runOnIdle {
            assertEquals(1, prepared)
            assertEquals(1, finished)
        }
    }

    @Test fun reducedMotionPreparesTheScreenImmediatelyButNeverSkipsReadiness() {
        var ready by mutableStateOf(false)
        var prepared = 0
        var finished = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ComposedOpening(true, ready, onPrepare = { prepared++ }, animate = false) { finished++ }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertEquals(1, prepared) }
        compose.mainClock.advanceTimeBy(1000)
        compose.runOnIdle {
            assertEquals(0, finished)
            ready = true
        }
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle { assertEquals(1, finished) }
    }

    @Test fun hiddenControlsDoNotAcceptKeysOrTouchDuringTheWordmark() {
        val selected = mutableListOf<TvLanguage>()
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                FirstLaunchPages(true, SupportAudience.NewInstall, onDismiss = {}, animate = true) { selected.add(it) }
            }
        }
        compose.onNodeWithText("繁體中文").performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.DirectionCenter)
            pressKey(Key.Enter)
        }
        compose.onNodeWithText("廣東話").performTouchInput { click() }
        compose.onNodeWithText("繁體中文").assertIsFocused()
        compose.runOnIdle { assertEquals(emptyList<TvLanguage>(), selected) }
    }

    private fun showActiveSetup(content: @Composable () -> Unit) {
        // The test host is not a CinemaActivity, so it has no foreground TV session.
        val host = compose.activity
        compose.setContent {
            DisposableEffect(host) {
                val previous = TvSession.foreground.value
                val awake = TvSession.awake.value
                TvSession.foreground.value = host
                TvSession.awake.value = true
                onDispose {
                    TvSession.foreground.value = previous
                    TvSession.awake.value = awake
                }
            }
            content()
        }
    }

    @Test fun languageCanBeSelectedDuringThePeek() {
        val selected = mutableListOf<TvLanguage>()
        compose.mainClock.autoAdvance = false
        showActiveSetup {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                FirstLaunchPages(true, SupportAudience.NewInstall, onDismiss = {}, animate = true) { selected.add(it) }
            }
        }
        compose.mainClock.advanceTimeBy(5_200)
        compose.onNodeWithText("繁體中文").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithText("简体中文").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(TvLanguage.Simplified), selected) }
    }

    @Test fun languageChoicesFollowTheMovieWithoutReplayingTheTrace() {
        val selected = mutableListOf<TvLanguage>()
        compose.mainClock.autoAdvance = false
        showActiveSetup {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                FirstLaunchPages(true, SupportAudience.NewInstall, onDismiss = {}, animate = true,
                    initialMillis = WordmarkTrace.DURATION) { selected.add(it) }
            }
        }
        compose.mainClock.advanceTimeBy(900)
        compose.onNodeWithText("繁體中文").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(emptyList<TvLanguage>(), selected) }
        compose.mainClock.advanceTimeBy(1_300)
        compose.onNodeWithText("繁體中文").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf(TvLanguage.Traditional), selected) }
    }

    @Test fun upgradeCanContinueDuringThePeek() {
        var next = 0
        compose.mainClock.autoAdvance = false
        showActiveSetup {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                FirstLaunchPages(true, SupportAudience.Upgrade, onDismiss = {}, animate = true) { next++ }
            }
        }
        compose.mainClock.advanceTimeBy(5_200)
        compose.onNodeWithText("下一步").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals(1, next) }
    }

    @Test fun upgradeShowsMacBeforeDownloadsAndRestoresFocusOnBack() {
        val original = TvOptions.simpleMotion
        val visits = mutableListOf<WelcomePage>()
        var finished: WelcomePage? = null
        try {
            TvOptions.simpleMotion = true
            showActiveSetup {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    FirstLaunchSetup(SupportAudience.Upgrade, true, WelcomePage.Intro,
                        { visits.add(it) }, { error("Unexpected exit") }, { finished = it })
                }
            }
            compose.onNodeWithText("自動切換線路").assertIsDisplayed()
            compose.onNodeWithText("長按 OK 鎖定 2×").assertIsDisplayed()
            compose.onNodeWithText("新增彈幕功能").assertIsDisplayed()
            compose.onNodeWithText("Mac 4K 協作").assertDoesNotExist()
            compose.onNodeWithText("下一步").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            compose.onNodeWithText("我知道了").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("macOS 版正式上線").assertIsDisplayed()
            compose.onNodeWithText("掃碼下載").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
            compose.onNodeWithText("跳過").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
            compose.onNodeWithText("掃碼下載").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.onNodeWithText("下載中心").assertIsDisplayed()
            compose.onNodeWithText("進入首頁").assertIsFocused()
            compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.onNodeWithText("掃碼下載").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNodeWithText("跳過").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle {
                assertEquals(listOf(WelcomePage.Mac, WelcomePage.Links, WelcomePage.Mac), visits)
                assertEquals(WelcomePage.Mac, finished)
            }
        } finally {
            TvOptions.simpleMotion = original
        }
    }

    @Test fun macIntroductionResumesInAllLanguagesAndContinuesToTheRightQrPage() {
        var language by mutableStateOf(TvLanguage.Cantonese)
        val finishes = mutableListOf<WelcomePage>()
        showActiveSetup {
            key(language) {
                CompositionLocalProvider(LocalTvLanguage provides language) {
                    FirstLaunchSetup(SupportAudience.NewInstall, false, WelcomePage.Mac,
                        {}, { error("Unexpected exit") }, { finishes.add(it) })
                }
            }
        }
        for (locale in TvLanguage.entries) {
            compose.runOnIdle { language = locale }
            val cn = locale == TvLanguage.Simplified
            val preparation = when (locale) {
                TvLanguage.Cantonese -> "準備兩部機"
                TvLanguage.Traditional -> "準備兩部裝置"
                TvLanguage.Simplified -> "准备两台设备"
            }
            compose.onNodeWithText(preparation).assertIsDisplayed()
            compose.onNodeWithText(if (cn) "6 位数字" else "6 位數字", substring = true).assertIsDisplayed()
            compose.onNodeWithText(if (cn) "扫码下载" else "掃碼下載").assertIsFocused().performTouchInput { click() }
            compose.onNodeWithText(if (cn) "下载中心" else "下載中心").assertIsDisplayed()
            compose.onNodeWithText(if (cn) "继续" else "繼續").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        }
        compose.runOnIdle { assertEquals(List(3) { WelcomePage.Links }, finishes) }
    }

    @Test fun previousGuideViewersSeeTheNewControlsOnceWithoutRepeatingWelcome() {
        val app = compose.activity.applicationContext
        val prefs = app.getSharedPreferences("test-player-guide", Context.MODE_PRIVATE)
        val local = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = prefs
        }
        try {
            prefs.edit().clear().putBoolean("welcome_v5_finished", true)
                .putBoolean("player_guide_v1_finished", true).apply()
            val store = FirstLaunchSupportStore(local)
            assertEquals(null, store.pending())
            assertEquals(true, store.playerGuidePending)
            store.finishPlayerGuide()
            assertEquals(false, FirstLaunchSupportStore(local).playerGuidePending)
        } finally {
            prefs.edit().clear().apply()
        }
    }

    @Test fun playbackGuideTeachesBoostAndCommentsTogetherInAllLanguages() {
        var language by mutableStateOf(TvLanguage.Cantonese)
        val original = TvOptions.comments
        try {
            TvOptions.comments = false
            showActiveSetup {
                CompositionLocalProvider(LocalTvLanguage provides language) {
                    PlayerGuide(active = true) {}
                }
            }
            for (locale in TvLanguage.entries) {
                compose.runOnIdle { language = locale }
                val cn = locale == TvLanguage.Simplified
                val boost = when (locale) {
                    TvLanguage.Cantonese -> "撳實 OK 加速"
                    TvLanguage.Traditional -> "長按 OK 加速"
                    TvLanguage.Simplified -> "长按 OK 加速"
                }
                compose.onNodeWithText(boost).assertIsDisplayed()
                compose.onNodeWithText("2×", substring = true).assertIsDisplayed()
                    .assertTextContains("3 秒", substring = true)
                compose.onNodeWithText(if (cn) "显示弹幕" else "顯示彈幕", substring = true)
                    .assertIsDisplayed().assertTextContains("不透明度", substring = true)
                compose.onNodeWithText("完成").assertIsFocused()
                compose.runOnIdle { assertEquals(false, TvOptions.comments) }
            }
        } finally {
            TvOptions.comments = original
        }
    }

    @Test fun automaticGuideFinishesAfterPlaybackAndManualReplayShowsOnePairingPage() {
        var replay by mutableStateOf(false)
        var completed = 0
        showActiveSetup {
            key(replay) {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    PlayerGuide(active = true, replay = replay) { completed++ }
                }
            }
        }
        compose.onNodeWithText("播放器操作").assertIsDisplayed()
        compose.onNodeWithText("下一步").assertDoesNotExist()
        compose.onNodeWithText("完成").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, completed)
            replay = true
        }
        compose.onNodeWithText("顯示彈幕", substring = true).assertIsDisplayed()
        compose.onNodeWithText("2×", substring = true).assertIsDisplayed()
        compose.onNodeWithText("下一步").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("連接 Mac 增強畫質").assertIsDisplayed()
        compose.onNodeWithText("6 位數字", substring = true).assertIsDisplayed()
        compose.onNodeWithText("macOS 版正式上線").assertDoesNotExist()
        compose.onNodeWithText("完成").assertIsFocused().performKeyInput { pressKey(Key.Back) }
        compose.onNodeWithText("播放器操作").assertIsDisplayed()
        compose.onNodeWithText("下一步").assertIsFocused()
    }

    @Test fun returningFromPairingRestoresTheLoginButton() {
        var page by mutableStateOf<AuthUiState>(AuthUiState.Welcome)
        val pairing = DeviceCode("test", "TEST-ONLY", "https://example.test/device", 120000, 5)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                DeviceLoginScreen(page, { page = AuthUiState.RequestingCode }, {},
                    { page = AuthUiState.Welcome }, {}, welcomeSlide = null)
            }
        }
        repeat(3) {
            compose.onNodeWithText("登入 Aulama ID").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle { page = AuthUiState.Waiting(pairing, 120) }
            compose.onNodeWithText("TEST-ONLY").assertExists()
            compose.runOnIdle { page = AuthUiState.Waiting(pairing, 119, pending = true) }
            compose.onNodeWithText("返回").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        }
        compose.onNodeWithText("登入 Aulama ID").assertIsFocused()
    }

    @Test fun menuAndSearchFollowTheCurrentLanguage() {
        ChineseText.warmUpAsync()
        compose.waitUntil(15000) { ChineseText.ready.value }
        var language by mutableStateOf(TvLanguage.Traditional)
        compose.setContent {
            CompositionLocalProvider(LocalTvLanguage provides language) {
                Row {
                    HomeTools(null, onSearch = {}, onSettings = {})
                    CommentControls(allowComments = true, close = {}, episodeCommentsEmpty = false, changed = {})
                }
            }
        }
        for (locale in TvLanguage.entries) {
            compose.runOnIdle { language = locale }
            val simplified = locale == TvLanguage.Simplified
            compose.onNodeWithContentDescription(if (simplified) "搜寻" else "搜尋").assertExists()
            compose.onNodeWithContentDescription(if (simplified) "设定" else "設定").assertExists()
            compose.onNodeWithText(if (simplified) "弹幕" else "彈幕").assertIsDisplayed()
            compose.onNodeWithText(if (simplified) "显示弹幕" else "顯示彈幕").assertIsToggleable()
            compose.onNodeWithText(if (simplified) "弹幕字体" else "彈幕字體", substring = true).assertExists()
        }
    }
}
