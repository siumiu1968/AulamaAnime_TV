package com.jing.sakura.compose.screen

import android.app.Activity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.TvSession
import com.jing.sakura.auth.*
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.theme.AulamaTvRoot
import com.jing.sakura.history.HistoryViewModel
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.room.SakuraDatabase
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class LibraryRefreshTest {
    @get:Rule val compose = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(app, SakuraDatabase::class.java).build()
    private val loads = AtomicInteger()
    @Volatile private var ids = "A"
    @Volatile private var offline = false
    @Volatile private var archive = false
    @Volatile private var completedId: Char? = null
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val section = request.url.pathSegments.last()
        val library = section == "history" || section == "favorites"
        if (library) loads.incrementAndGet()
        val items = if (!library) "" else if (archive) {
            (0 until if (section == "history") 60 else 61).joinToString(",") { i ->
                val id = if (i == 0) "A" else "s$i"
                val month = (12 - i % 12).toString().padStart(2, '0')
                """{"id":"$id","animeId":"$id","title":"作品$id","episodeId":"e1","episodeCount":12,"duration":1200,"currentTime":180,"updatedAt":"${2025 - i / 12}-$month-15T10:00:00Z"}"""
            }
        } else ids.mapIndexed { i, id ->
            val episode = if (id == completedId) 11 else 0
            """{"id":"$id","animeId":"$id","title":"作品$id","episodeId":"e1","episodeIndex":$episode,"completed":${id == completedId},"episodeCount":12,"duration":1200,"currentTime":180,"updatedAt":"2026-08-15T10:00:0${9-i}Z"}"""
        }.joinToString(",")
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(if (offline || !library) 503 else 200).message("fixture")
            .body("""{"ok":true,"items":[$items]}""".toResponseBody()).build()
    }.build()
    private val auth = AulamaAuthRepository(client, object : AulamaAuthStorage {
        override fun loadSession(): AuthSession? = null
        override fun saveSession(session: AuthSession) {}
        override fun clearSession() {}
        override fun stableDeviceId() = "test-tv"
    })
    @After fun close() { db.close() }

    private fun show(favorites: Boolean) {
        auth.authorize(DeviceTokenPollResult.Authorized("fixture", "Bearer", 3600,
            AulamaAccount("test", "free", "test@example.test")), System.currentTimeMillis())
        val model = HistoryViewModel(db.getVideoHistoryDao(), WebPageRepository(client, auth), auth, GuestLibraryStore(app))
        compose.setContent {
            val activity = LocalContext.current as Activity
            DisposableEffect(activity) {
                val previous = TvSession.foreground.value
                val awake = TvSession.awake.value
                TvSession.foreground.value = activity
                TvSession.awake.value = true
                onDispose { TvSession.foreground.value = previous; TvSession.awake.value = awake }
            }
            AulamaTvRoot {
                CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) {
                    VideoHistoryScreen(model, favorites)
                }
            }
        }
        compose.waitUntil(5000) { !model.libraryLoading.value }
        compose.waitForIdle()
        cover("A")
    }
    private fun cover(id: String) {
        compose.onAllNodesWithText("作品$id", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }
    private fun refresh() = compose.onNodeWithContentDescription("重新整理")
    private fun waitFor(text: String) {
        compose.waitUntil(5000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
    @Test fun viewingRelatedTitleReturnsToHistoryWithNewCoverAndOriginalFocus() = returnFromRelated(false)
    @Test fun addingRelatedTitleReturnsToFavoritesWithNewCoverAndOriginalFocus() = returnFromRelated(true)

    private fun returnFromRelated(favorites: Boolean) {
        show(favorites)
        val original = compose.onNodeWithContentDescription("作品A")
        original.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        original.assertIsFocused()
        val activity = TvSession.foreground.value
        compose.runOnIdle { TvSession.foreground.value = null }
        compose.waitForIdle()
        ids = "BA"
        compose.runOnIdle { TvSession.foreground.value = activity }
        waitFor("作品B")
        compose.mainClock.advanceTimeBy(700)
        original.assertIsFocused()
        cover("A")
        cover("B")
        original.performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithContentDescription("作品B").assertIsFocused()
    }
    @Test fun switchingAccountsRemovesThePreviousLibraryBeforeTheNextRequest() {
        show(false)
        waitFor("作品A")
        compose.runOnIdle { auth.clearSession() }
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("作品A", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test fun remoteHistoryInsertsOneThenManyAndKeepsTheButtonFocused() {
        show(false)
        refresh().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        assertEquals(1, loads.get())
        ids = "BA"
        // Keep both presses inside the same refresh even if the fake server replies immediately.
        compose.mainClock.autoAdvance = false
        try {
            repeat(2) {
                refresh().performKeyInput { pressKey(Key.DirectionCenter) }
                compose.mainClock.advanceTimeBy(80)
            }
            TvSession.awake.value = false
            compose.mainClock.advanceTimeBy(32)
            TvSession.awake.value = true
            compose.mainClock.advanceTimeBy(32)
            compose.onNodeWithText("更新中…").assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
        }
        waitFor("已更新")
        cover("B")
        cover("A")
        assertEquals(2, loads.get())
        ids = "EDCBA"
        refresh().assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        waitFor("已更新")
        for (id in ids) cover(id.toString())
        refresh().assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        waitFor("已是最新")
        assertEquals(4, loads.get())
    }
    @Test fun favoritesSurviveAFailedRefreshAndCanRetry() {
        show(true)
        compose.onNodeWithText("跳至月份").assertDoesNotExist()
        offline = true
        refresh().performClick()
        waitFor("更新失敗，請重試")
        cover("A")
        offline = false
        ids = "BA"
        refresh().performClick()
        waitFor("已更新")
        cover("B")
    }
    @Test fun favoritesJumpFiveYearsInOneSelectionAndKeepTheUnwatchedShelf() {
        archive = true
        show(true)
        fun key(key: Key) = compose.onRoot().performKeyInput { pressKey(key) }
        fun dialogKey(key: Key) = compose.onNode(isDialog()).performKeyInput { pressKey(key) }
        compose.onNodeWithContentDescription("第1層，共61層").assertIsDisplayed()
        key(Key.DirectionUp)
        compose.onNodeWithText("跳至月份").assertIsFocused()
        key(Key.Tab)
        refresh().assertIsFocused()
        key(Key.DirectionLeft)
        key(Key.DirectionCenter)
        compose.onNodeWithText("2025年").assertIsFocused()
        repeat(4) { dialogKey(Key.DirectionDown) }
        compose.onNodeWithText("2021年").assertIsFocused()
        dialogKey(Key.DirectionCenter)
        compose.onNodeWithText("1月").assertIsFocused()
        dialogKey(Key.DirectionLeft)
        compose.onNodeWithText("2021年").assertIsFocused()
        dialogKey(Key.DirectionRight)
        dialogKey(Key.DirectionCenter)
        compose.onNodeWithContentDescription("作品s59").assertIsFocused()
        compose.onNodeWithContentDescription("第60層，共61層").assertIsDisplayed()
        key(Key.DirectionDown)
        compose.onNodeWithContentDescription("作品s60").assertIsFocused()
        key(Key.Menu)
        compose.onNode(hasText("未有觀看紀錄") and hasClickAction()).assertIsFocused()
        dialogKey(Key.DirectionCenter)
        compose.onNodeWithContentDescription("作品s60").assertIsFocused()
        key(Key.Menu)
        compose.onNodeWithText("12月").performTouchInput { click() }
        compose.onNodeWithContentDescription("作品A").assertIsFocused()
        compose.onNodeWithContentDescription("第1層，共61層").assertIsDisplayed()
    }

    @Test fun historyMarksOnlyShowForMultipleSections() {
        ids = "AB"
        show(false)
        compose.onNodeWithContentDescription("第1層，共2層").assertDoesNotExist()
        completedId = 'C'
        ids = "ABC"
        refresh().performClick()
        waitFor("已更新")
        compose.onNodeWithContentDescription("第1層，共2層").assertIsDisplayed()
        compose.onNodeWithContentDescription("作品A").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithContentDescription("第2層，共2層").assertIsDisplayed()
    }
}
