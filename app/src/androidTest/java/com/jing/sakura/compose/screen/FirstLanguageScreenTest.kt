package com.jing.sakura.compose.screen

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.jing.sakura.TvSession
import com.jing.sakura.TvOptions
import androidx.test.filters.SdkSuppress
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import com.jing.sakura.compose.common.ChineseText
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.TvLanguagePreferences
import com.jing.sakura.home.FirstLaunchSupportStore
import com.jing.sakura.home.SupportAudience
import com.jing.sakura.home.SetupOrigin
import com.jing.sakura.home.GuidePage
import com.jing.sakura.auth.AuthUiState
import com.jing.sakura.auth.DeviceCode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class FirstLanguageScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun withLanguageStore(
        legacyKey: String? = null,
        locale: Locale? = null,
        test: (Context, TvLanguagePreferences) -> Unit
    ) {
        val app = compose.activity.applicationContext
        val prefs = app.getSharedPreferences("test-setup-language", Context.MODE_PRIVATE)
        val base = if (locale == null) app else app.createConfigurationContext(
            Configuration(app.resources.configuration).apply { setLocale(locale) }
        )
        val local = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = prefs
        }
        val motion = TvOptions.simpleMotion
        try {
            TvOptions.simpleMotion = true
            prefs.edit().clear().apply {
                if (legacyKey != null) putBoolean(legacyKey, true)
            }.apply()
            test(local, TvLanguagePreferences(local))
        } finally {
            prefs.edit().clear().apply()
            TvOptions.simpleMotion = motion
        }
    }

    @Test fun englishTvPreservesImplicitChineseUntilAnExplicitSwitch() =
        withLanguageStore("seen", Locale.US) { local, languages ->
            assertEquals(SupportAudience.Upgrade, FirstLaunchSupportStore(local).pending())
            assertEquals(TvLanguage.Traditional, languages.language.value)
            assertEquals(false, languages.hasSelection)
            FirstLaunchSupportStore(local).markSeen(skipGuide = true)
            assertEquals(TvLanguage.Traditional, TvLanguagePreferences(local).language.value)
            languages.setLanguage(TvLanguage.English)
            assertEquals(TvLanguage.English, TvLanguagePreferences(local).language.value)
            assertEquals(null, FirstLaunchSupportStore(local).pending())
        }

    @Test fun firstInstallKeepsEnglishThroughSupportAndSignIn() = withLanguageStore { local, languages ->
        var setup by mutableStateOf(true)
        var page by mutableStateOf<AuthUiState>(AuthUiState.Welcome)
        showActiveSetup {
            val current by languages.language.collectAsState()
            CompositionLocalProvider(LocalTvLanguage provides current) {
                if (setup) FirstLaunchSetup(SupportAudience.NewInstall, {}, languages) { setup = false }
                else DeviceLoginScreen(page, { page = AuthUiState.RequestingCode }, {}, {}, {}, null)
            }
        }
        compose.onNodeWithText("4.1.0").assertIsDisplayed()
        compose.onNodeWithText("English").assertIsDisplayed().performTouchInput { click() }
        compose.onNodeWithText("Enjoying Aulama Anime TV?").assertIsDisplayed()
        compose.onNodeWithText("Next").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("What's on tonight?").assertIsDisplayed()
        compose.onNodeWithText("Sign in").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("Getting a code…").assertIsDisplayed()
        compose.runOnIdle { page = AuthUiState.Error("登入回應格式不正確") }
        compose.onNodeWithText("Couldn't confirm sign-in. Try again.").assertIsDisplayed()
        compose.onNodeWithText("Try again").assertIsFocused()
        assertEquals(true, TvLanguagePreferences(local).hasSelection)
        assertEquals(TvLanguage.English, TvLanguagePreferences(local).language.value)
    }

    @Test fun upgradeCanPreviewCancelThenSaveEnglishWithoutSkippingHighlights() = withLanguageStore("seen") { local, languages ->
        languages.setLanguage(TvLanguage.Traditional)
        val store = FirstLaunchSupportStore(local)
        var setup by mutableStateOf(store.pending())
        showActiveSetup {
            val current by languages.language.collectAsState()
            CompositionLocalProvider(LocalTvLanguage provides current) {
                val pending = setup
                if (pending != null) FirstLaunchSetup(pending, { error("Unexpected exit") }, languages) {
                    store.markSeen()
                    setup = null
                } else DeviceLoginScreen(AuthUiState.Welcome, {}, {}, {}, {}, null)
            }
        }
        fun previewEnglish() {
            compose.onNodeWithText("下一步").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithText("語言 / Language").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            compose.onNodeWithText("繁體中文").assertIsFocused().performKeyInput { repeat(2) { pressKey(Key.DirectionDown) } }
            compose.onNodeWithText("English").assertIsFocused()
            compose.onNodeWithContentDescription("Choose your language").assertExists()
            assertEquals(TvLanguage.Traditional, TvLanguagePreferences(local).language.value)
        }
        previewEnglish()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        previewEnglish()
        compose.onNodeWithText("English").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithContentDescription("Welcome back Aulama Anime TV").assertExists()
        compose.onNodeWithContentDescription("New in 4.1.0").assertExists()
        compose.onNodeWithText("English subtitles").assertIsDisplayed()
        compose.onNodeWithText("Next").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("GitHub").assertDoesNotExist()
        compose.onNodeWithText("Sign in").assertIsFocused()
        assertEquals(TvLanguage.English, TvLanguagePreferences(local).language.value)
        val afterRestart = FirstLaunchSupportStore(local)
        assertEquals(null, afterRestart.pending())
        assertEquals(true, afterRestart.playerGuidePending)
    }

    @Test fun oldUpgradeCanSkipTheGuideAndGoStraightHome() = withLanguageStore("github_star_dismissed") { local, languages ->
        languages.setLanguage(TvLanguage.English)
        val store = FirstLaunchSupportStore(local)
        var setup by mutableStateOf(store.pending())
        showActiveSetup {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.English) {
                val pending = setup
                if (pending != null) FirstLaunchSetup(pending, onExit = {
                    store.markSeen(skipGuide = true)
                    setup = null
                }, languages = languages) { error("Skip should not request the guide") }
                else Row { HomeTools(null, onSearch = {}, onSettings = {}) }
            }
        }
        compose.onNodeWithText("Next").assertIsFocused().performKeyInput { repeat(2) { pressKey(Key.DirectionDown) } }
        compose.onNodeWithText("Skip guide").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("GitHub").assertDoesNotExist()
        compose.onNodeWithContentDescription("Settings").assertExists()
        val afterRestart = FirstLaunchSupportStore(local)
        assertEquals(null, afterRestart.pending())
        assertEquals(false, afterRestart.playerGuidePending)
        assertEquals(false, afterRestart.updateHintPending)
    }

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
        val names = mapOf("zh-TW" to "繁體中文", "zh-CN" to "简体中文", "en-US" to "English", "zh-HK" to "廣東話")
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
            compose.onNodeWithContentDescription(when (tag) { "en-US" -> "Choose your language"; "zh-CN" -> "请选择语言"; "zh-HK" -> "請揀語言"; else -> "請選擇語言" }).assertExists()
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

    @Test fun upgradeHighlightsStaySeparateFromTheGuideInAllLanguages() {
        val original = TvOptions.simpleMotion
        var language by mutableStateOf(TvLanguage.Cantonese)
        var dismissed = 0
        try {
            TvOptions.simpleMotion = true
            showActiveSetup {
                key(language) {
                    CompositionLocalProvider(LocalTvLanguage provides language) {
                        FirstLaunchSetup(SupportAudience.Upgrade, onExit = { error("Unexpected exit") }) { dismissed++ }
                    }
                }
            }
            for (locale in TvLanguage.entries) {
                compose.runOnIdle { language = locale }
                val highlights = when (locale) {
                    TvLanguage.Cantonese -> listOf("4K 畫質增強", "加入彈幕功能", "中英文片庫", "撳實 OK 加速")
                    TvLanguage.English -> listOf("4K upscaling", "English subtitles", "Chinese & English", "Hold OK for 2×")
                    TvLanguage.Traditional -> listOf("4K 畫質增強", "新增彈幕功能", "中英文片庫", "長按 OK 加速")
                    TvLanguage.Simplified -> listOf("4K 画质增强", "新增弹幕功能", "中英文片库", "长按 OK 加速")
                }
                highlights.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
                compose.onNodeWithText(if (locale == TvLanguage.English) "previous speed" else "3 秒", substring = true).assertDoesNotExist()
                compose.onNodeWithText(if (locale == TvLanguage.English) "Next" else "下一步").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                compose.onNodeWithText("GitHub").assertDoesNotExist()
                compose.onNodeWithText("macOS", substring = true).assertDoesNotExist()
                compose.onNodeWithText(if (locale == TvLanguage.English) "Player controls" else "播放器操作").assertDoesNotExist()
            }
            compose.runOnIdle { assertEquals(TvLanguage.entries.size, dismissed) }
        } finally {
            TvOptions.simpleMotion = original
        }
    }

    @Test fun playerThenMacThenBothQrCodesInAllLanguages() {
        var language by mutableStateOf(TvLanguage.Cantonese)
        val visits = mutableListOf<GuidePage>()
        var completed = 0
        showActiveSetup {
            key(language) {
                CompositionLocalProvider(LocalTvLanguage provides language) {
                    PlayerGuide(active = true, onPageChange = { visits.add(it) }) { completed++ }
                }
            }
        }
        for (locale in TvLanguage.entries) {
            compose.runOnIdle { language = locale }
            val cn = locale == TvLanguage.Simplified
            compose.onNodeWithText(if (locale == TvLanguage.English) "Player controls" else "播放器操作").assertIsDisplayed()
            compose.onNodeWithText(if (locale == TvLanguage.English) "Next" else "下一步").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            val preparation = when (locale) {
                TvLanguage.Cantonese -> "準備兩部機"
                TvLanguage.English -> "Set up both devices"
                TvLanguage.Traditional -> "準備兩部裝置"
                TvLanguage.Simplified -> "准备两台设备"
            }
            compose.onNodeWithText(preparation).assertIsDisplayed()
            compose.onNodeWithText(if (locale == TvLanguage.English) "6 digits" else if (cn) "6 位数字" else "6 位數字", substring = true).assertIsDisplayed()
            compose.onNodeWithText(if (locale == TvLanguage.English) "Scan to download" else if (cn) "扫码下载" else "掃碼下載").assertIsFocused().performTouchInput { click() }
            compose.onNodeWithText(if (locale == TvLanguage.English) "Web app" else if (cn) "网页版" else "網頁版").assertIsDisplayed()
            compose.onNodeWithText(if (locale == TvLanguage.English) "Downloads" else if (cn) "下载中心" else "下載中心").assertIsDisplayed()
            val home = when (locale) {
                TvLanguage.Cantonese -> "入首頁"
                TvLanguage.English -> "Go home"
                TvLanguage.Traditional -> "進入首頁"
                TvLanguage.Simplified -> "进入首页"
            }
            compose.onNodeWithText(home).assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        }
        compose.runOnIdle {
            assertEquals(TvLanguage.entries.flatMap { listOf(GuidePage.Mac, GuidePage.Links) }, visits)
            assertEquals(TvLanguage.entries.size, completed)
        }
    }

    @Test fun fourMarkersSuppressAllAutomaticSetupEvenIfTheGuideWasInterrupted() = withLanguageStore { local, _ ->
        val prefs = local.getSharedPreferences("first_launch_support_notice", Context.MODE_PRIVATE)
        for (key in listOf("welcome_v4_finished", "welcome_v4_links", "welcome_v5_finished", "welcome_v5_page",
            "player_guide_v1_finished", "player_guide_v2_page", "player_guide_v2_finished")) {
            prefs.edit().clear().putBoolean("seen", true).apply {
                if (key.endsWith("_page")) putString(key, "Mac") else putBoolean(key, true)
            }.apply()
            repeat(2) {
                val store = FirstLaunchSupportStore(local)
                assertEquals(key, null, store.pending())
                assertEquals(key, false, store.playerGuidePending)
                assertEquals(key, false, store.updateHintPending)
            }
        }
    }

    @Test fun markerlessExternalUpdateHintDoesNotRepeatOnColdStart() = withLanguageStore { local, _ ->
        local.getSharedPreferences("first_launch_support_notice", Context.MODE_PRIVATE).edit()
            .putString("setup_410_origin", SetupOrigin.UnknownUpgrade.name).apply()
        val store = FirstLaunchSupportStore(local)
        assertEquals(null, store.pending())
        assertEquals(false, store.playerGuidePending)
        assertEquals(true, store.updateHintPending)
        store.markSeen()
        assertEquals(false, FirstLaunchSupportStore(local).updateHintPending)
    }

    @Test fun firstInstallAndOlderUpgradeResumeOnlyTheirOwnGuideAfterRestart() = withLanguageStore { local, _ ->
        val prefs = local.getSharedPreferences("first_launch_support_notice", Context.MODE_PRIVATE)
        for (origin in listOf(SetupOrigin.NewInstall, SetupOrigin.LegacyUpgrade)) {
            prefs.edit().clear().putString("setup_410_origin", origin.name).apply()
            val store = FirstLaunchSupportStore(local)
            assertEquals(origin.audience, store.pending())
            store.markSeen()
            assertEquals(null, FirstLaunchSupportStore(local).pending())
            assertEquals(true, FirstLaunchSupportStore(local).playerGuidePending)
            assertEquals(GuidePage.Playback, store.pendingGuidePage)
            for (page in listOf(GuidePage.Mac, GuidePage.Links, GuidePage.Mac)) {
                store.rememberGuidePage(page)
                assertEquals(page, FirstLaunchSupportStore(local).pendingGuidePage)
            }
            store.finishPlayerGuide()
            assertEquals(false, FirstLaunchSupportStore(local).playerGuidePending)
            assertEquals(GuidePage.Playback, store.pendingGuidePage)
        }
    }

    @Test fun playbackGuideTeachesBoostAndAvailableFeaturesInAllLanguages() {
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
                    TvLanguage.English -> "Hold OK for 2×"
                    TvLanguage.Traditional -> "長按 OK 加速"
                    TvLanguage.Simplified -> "长按 OK 加速"
                }
                compose.onNodeWithText(boost).assertIsDisplayed()
                compose.onNodeWithText(if (locale == TvLanguage.English) "previous speed" else "2×", substring = true).assertIsDisplayed()
                    .assertTextContains(if (locale == TvLanguage.English) "3 seconds" else "3 秒", substring = true)
                compose.onNodeWithText(if (locale == TvLanguage.English) "If the timing is off" else if (cn) "显示弹幕" else "顯示彈幕", substring = true)
                    .assertIsDisplayed().assertTextContains(if (locale == TvLanguage.English) "English Sub (Backup)" else "不透明度", substring = true)
                if (locale == TvLanguage.English) {
                    compose.onNodeWithText("Show comments in Chat", substring = true).assertIsDisplayed()
                    compose.onNodeWithText("half a second", substring = true).assertIsDisplayed()
                }
                compose.onNodeWithText(if (locale == TvLanguage.English) "Next" else "下一步").assertIsFocused()
                compose.runOnIdle { assertEquals(false, TvOptions.comments) }
            }
        } finally {
            TvOptions.comments = original
        }
    }

    @Test fun confirmingAgainDuringTheTransitionDoesNotSkipTheMacGuide() {
        val original = TvOptions.simpleMotion
        val visits = mutableListOf<GuidePage>()
        try {
            TvOptions.simpleMotion = false
            compose.mainClock.autoAdvance = false
            showActiveSetup {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    PlayerGuide(active = true, onPageChange = { visits.add(it) }) { error("Unexpected exit") }
                }
            }
            compose.mainClock.advanceTimeBy(400)
            compose.onNodeWithText("下一步").performClick()
            compose.mainClock.advanceTimeBy(95)
            compose.onNodeWithText("掃碼下載").performClick()
            compose.mainClock.advanceTimeBy(400)
            compose.runOnIdle { assertEquals(listOf(GuidePage.Mac), visits) }
            compose.onNodeWithText("掃碼下載").assertIsFocused().performClick()
            compose.mainClock.advanceTimeBy(400)
            compose.onNodeWithText("下載中心").assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
            TvOptions.simpleMotion = original
        }
    }

    @Test fun guideResumesAtTheCodesAndBackRestoresEachPreviousPage() {
        var completed = 0
        showActiveSetup {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                PlayerGuide(active = true, initialPage = GuidePage.Links) { completed++ }
            }
        }
        compose.onNodeWithText("進入首頁").assertIsFocused()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("macOS 版正式上線").assertIsDisplayed()
        compose.onNodeWithText("掃碼下載").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
        compose.onNodeWithText("跳過").assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("掃碼下載").assertIsFocused().performKeyInput { pressKey(Key.Back) }
        compose.onNodeWithText("播放器操作").assertIsDisplayed()
        compose.onNodeWithText("下一步").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("掃碼下載").assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("跳過").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, completed) }
    }

    @Test fun replayReturnsToSettingsAfterBothTutorialsAndTheCodes() {
        var completed = 0
        showActiveSetup {
            CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                PlayerGuide(active = true, replay = true) { completed++ }
            }
        }
        compose.onNodeWithText("顯示彈幕", substring = true).assertIsDisplayed()
        compose.onNodeWithText("2×", substring = true).assertIsDisplayed()
        compose.onNodeWithText("下一步").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("連接 Mac 增強畫質").assertIsDisplayed()
        compose.onNodeWithText("macOS 版正式上線").assertDoesNotExist()
        compose.onNodeWithText("掃碼下載").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.onNodeWithText("返回設定").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(1, completed) }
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
            compose.onNodeWithContentDescription(if (locale == TvLanguage.English) "Search" else if (simplified) "搜寻" else "搜尋").assertExists()
            compose.onNodeWithContentDescription(if (locale == TvLanguage.English) "Settings" else if (simplified) "设定" else "設定").assertExists()
            compose.onNodeWithText(if (locale == TvLanguage.English) "Comments" else if (simplified) "弹幕" else "彈幕").assertIsDisplayed()
            compose.onNodeWithText(if (locale == TvLanguage.English) "Show comments" else if (simplified) "显示弹幕" else "顯示彈幕").assertIsToggleable()
            compose.onNodeWithText(if (locale == TvLanguage.English) "Text size" else if (simplified) "弹幕字体" else "彈幕字體", substring = true).assertExists()
        }
    }
}
