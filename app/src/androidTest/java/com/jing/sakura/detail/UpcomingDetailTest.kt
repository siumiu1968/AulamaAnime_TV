package com.jing.sakura.detail

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.auth.*
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.screen.DetailScreen
import com.jing.sakura.compose.theme.AulamaTvRoot
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.room.SakuraDatabase
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalTestApi::class)
class UpcomingDetailTest {
    @get:Rule val compose = createComposeRule()

    @Test fun retryThenSaveAndNavigateRelatedTitlesBeforeTheFirstRelease() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, SakuraDatabase::class.java).build()
        val directory = File(app.cacheDir, "announcement-${UUID.randomUUID()}")
        val cache = DetailPageCache(directory, usableSpace = { 0L })
        val source = CycaniSource.SOURCE_ID
        val id = "cw:4039"
        val coreAttempts = AtomicInteger()
        val released = AtomicBoolean(false)
        val saved = AtomicBoolean(false)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            val core = url.pathSegments.last() == id && url.queryParameter("stage") == "core"
            // Keep the outage through the signed-in client's automatic retry.
            val failed = core && coreAttempts.incrementAndGet() <= 2
            val body = when {
                failed -> "Unavailable"
                core && released.get() -> """{"ok":true,"item":{"id":"$id","title":"新一季",
                    "completion":{"finished":true,"expectedEpisodes":1},
                    "episodes":[{"webSectionId":"101","label":"第01集"}]}}"""
                core -> """{"ok":true,"item":{"id":"$id","title":"新一季","summary":"新故事",
                    "catalogOnly":true,"status":"即將放送","episodes":[],"providerEpisodeCounts":{"age":1}}}"""
                url.queryParameter("sections") == "related" -> """{"ok":true,"item":{"id":"$id","title":"新一季",
                    "catalogOnly":true,"relatedReady":true,"related":[{"id":"cw:11","title":"上一季"}]}}"""
                request.method == "POST" && url.pathSegments.last() == "favorites" -> {
                    saved.set(true)
                    """{"ok":true}"""
                }
                else -> """{"ok":true,"items":[],"recommendations":[]}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (failed) 503 else 200)
                .message("fixture").body(body.toResponseBody()).build()
        }.build()
        val auth = AulamaAuthRepository(client, object : AulamaAuthStorage {
            override fun loadSession() = AuthSession("fixture", "Bearer", Long.MAX_VALUE,
                AulamaAccount("test", "free", "viewer@example.test"))
            override fun saveSession(session: AuthSession) = Unit
            override fun clearSession() = Unit
            override fun stableDeviceId() = "fixture"
        })
        val model = DetailPageViewModel(id, WebPageRepository(client, auth), db.getVideoHistoryDao(),
            auth, GuestLibraryStore(app), source, cache)
        try {
            compose.setContent {
                AulamaTvRoot {
                    CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional) { DetailScreen(model) }
                }
            }
            fun waitFor(label: String) = compose.waitUntil(8_000L) {
                compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            waitFor("重新嘗試")
            assertTrue(coreAttempts.get() == 2)
            compose.onNodeWithText("重新嘗試").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            waitFor("即將放送")
            assertTrue(coreAttempts.get() == 3)
            waitFor("相關作品")
            compose.onNodeWithText("播放", substring = true).assertDoesNotExist()
            compose.onNodeWithText("後備 B").assertDoesNotExist()
            compose.onNodeWithText("全部集數", substring = true).assertDoesNotExist()
            compose.waitUntil(5_000L) { !model.favoriteUiState.value.isLoading }
            compose.onNodeWithText("收藏").assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            waitFor("已收藏")
            assertTrue(saved.get())
            compose.onNodeWithText("已收藏").performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithContentDescription("上一季").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
            compose.onNodeWithText("已收藏").assertIsFocused()
            assertNull(cache.peek(source, id))
            runBlocking {
                // Mimic leaving and returning. The real foreground observer must discover the release.
                launch(start = CoroutineStart.UNDISPATCHED) { model.observeSeriesStatus() }.cancelAndJoin()
                released.set(true)
                withTimeout(8_000L) { model.observeSeriesStatus() }
            }
            waitFor("播放  第01集")
            compose.onNodeWithText("即將放送").assertDoesNotExist()
            compose.onNodeWithText("cyc線路").assertIsDisplayed()
            compose.onNodeWithContentDescription("第01集").assertExists()
            assertTrue(cache.peek(source, id)!!.detail.hasEpisodes)
        } finally {
            runBlocking { model.viewModelScope.coroutineContext.job.cancelAndJoin() }
            db.close()
            directory.delete()
        }
    }
}
