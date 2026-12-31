package com.jing.sakura.detail

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.auth.*
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.screen.DetailScreen
import com.jing.sakura.compose.theme.AulamaTvRoot
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.player.NavigateToPlayerArg
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.room.SakuraDatabase
import com.jing.sakura.room.VideoHistoryEntity
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DetailResumeTest {
    @get:Rule val compose = createComposeRule()

    private fun captureLaunches(launched: MutableList<NavigateToPlayerArg>) =
        object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                @Suppress("DEPRECATION")
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                    input: I, options: ActivityOptionsCompat?) {
                    launched += (input as Intent).getSerializableExtra("video") as NavigateToPlayerArg
                    dispatchResult(requestCode, Activity.RESULT_OK, null)
                }
            }
        }

    @Test fun englishMovieShowsOnePlayableCardWithProgressBetweenLineAndRelatedTitles() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, SakuraDatabase::class.java).build()
        val dao = db.getVideoHistoryDao()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body("""{"ok":true,"items":[]}""".toResponseBody()).build()
        }.build()
        val auth = AulamaAuthRepository(client, object : AulamaAuthStorage {
            override fun loadSession(): AuthSession? = null
            override fun saveSession(session: AuthSession) = Unit
            override fun clearSession() = Unit
            override fun stableDeviceId() = "fixture"
        })
        val source = EnglishSource.ID
        val target = "en:200:300"
        val directory = File(app.cacheDir, "movie-${UUID.randomUUID()}")
        val cache = DetailPageCache(directory, usableSpace = { 0L })
        val film = AnimePlayListEpisode("Movie", "en1:200:300:1")
        cache.put(source, AnimeDetailPageData(target, "Your Name.", "", "",
            playLists = listOf(AnimePlayList("English Sub", listOf(film))),
            otherAnimeList = listOf(AnimeData("en:201:301", "", "Related film", sourceId = source))))
        val model = DetailPageViewModel(target, WebPageRepository(client, auth) { TvLanguage.English },
            dao, auth, GuestLibraryStore(app), source, cache)
        val launched = mutableListOf<NavigateToPlayerArg>()
        val receiver = captureLaunches(launched)
        try {
            compose.setContent {
                AulamaTvRoot {
                    CompositionLocalProvider(LocalTvLanguage provides TvLanguage.English,
                        LocalActivityResultRegistryOwner provides receiver) { DetailScreen(model) }
                }
            }
            fun waitFor(label: String) {
                compose.waitUntil(8_000L) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            }
            waitFor("Play movie")
            compose.onNodeWithText("Movie").assertIsDisplayed()
            compose.onNodeWithText("Episodes (1)").assertDoesNotExist()
            dao.saveHistory(VideoHistoryEntity(film.episodeId, source, "Your Name.", target, film.episode,
                System.currentTimeMillis(), 600_000L, 1_200_000L, accountKey = auth.session.value.historyKey))
            waitFor("Resume movie")
            compose.onNodeWithText("Movie").assert(hasProgressBarRangeInfo(ProgressBarRangeInfo(.5f, 0f..1f)))
            fun press(label: String, key: Key) = compose.onNodeWithText(label).assertIsFocused()
                .performKeyInput { pressKey(key) }
            val card = compose.onNodeWithContentDescription("Movie")
            press("Resume movie", Key.DirectionDown)
            press("English Sub", Key.DirectionDown)
            card.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNodeWithContentDescription("Related film").assertIsFocused()
                .performKeyInput { pressKey(Key.DirectionUp) }
            card.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
            press("English Sub", Key.DirectionDown)
            card.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            compose.runOnIdle {
                val arg = launched.single()
                assertEquals(film, arg.playlist[arg.playIndex])
                assertEquals(600_000L, arg.resumePositionMs)
            }
        } finally {
            runBlocking { model.viewModelScope.coroutineContext.job.cancelAndJoin() }
            db.close()
            directory.delete()
        }
    }

    @Test fun returningBeforeTheSaveCompletesUpdatesTheButtonRailAndActualPlayerIntent() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, SakuraDatabase::class.java).build()
        val dao = db.getVideoHistoryDao()
        val release = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = if (request.url.pathSegments.last() == "history") {
                release.await(15, TimeUnit.SECONDS)
                // An old offline upload has a later receipt than the rewatch on this TV.
                """{"ok":true,"items":[{"animeId":"17","title":"作品","episodeId":"a0",
                    "episodeLabel":"第01集","episodeIndex":0,"currentTime":55,"duration":1200,
                    "clientUpdatedAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-04T00:00:00Z"}]}"""
            } else """{"ok":true,"items":[]}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(body.toResponseBody()).build()
        }.build()
        val auth = AulamaAuthRepository(client, object : AulamaAuthStorage {
            override fun loadSession() = AuthSession("fixture", "Bearer", Long.MAX_VALUE,
                AulamaAccount("test", "free", "viewer@example.test"))
            override fun saveSession(session: AuthSession) = Unit
            override fun clearSession() = Unit
            override fun stableDeviceId() = "fixture"
        })
        val owner = auth.session.value.historyKey
        val source = CycaniSource.SOURCE_ID
        val directory = File(app.cacheDir, "resume-${UUID.randomUUID()}")
        val cache = DetailPageCache(directory, usableSpace = { 0L })
        val episodes = listOf("第01集", "第02集", "第03集", "第3.5集", "OVA", "第04集")
            .mapIndexed { i, title -> AnimePlayListEpisode(title, "a$i") }
        cache.put(source, AnimeDetailPageData("17", "作品", "", "",
            playLists = listOf(AnimePlayList("Line", episodes))))
        val paused = VideoHistoryEntity("retired3", source, "作品", "cycani:17", "第3集",
            CloudTimestamp.parseEpochMs("2026-01-03T00:00:00Z"), 600_000L, 1_200_000L, accountKey = owner)
        dao.saveHistory(paused)
        dao.saveHistory(paused.copy(episodeId = "a5", animeId = "17", lastEpisodeName = "第04集",
            updateTime = paused.updateTime - 1_000L))
        dao.saveHistory(paused.copy(episodeId = "a0", lastEpisodeName = "第01集", accountKey = "another",
            updateTime = paused.updateTime + 9_000L))
        val model = DetailPageViewModel("17", WebPageRepository(client, auth), dao,
            auth, GuestLibraryStore(app), source, cache)
        val launched = mutableListOf<NavigateToPlayerArg>()
        val receiver = captureLaunches(launched)
        try {
            compose.setContent {
                AulamaTvRoot {
                    CompositionLocalProvider(LocalTvLanguage provides TvLanguage.Traditional,
                        LocalActivityResultRegistryOwner provides receiver) {
                        DetailScreen(model)
                    }
                }
            }
            fun checkButton(label: String, index: Int, start: Long) {
                compose.waitUntil(8_000L) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithContentDescription(episodes[index].episode).assertExists()
                val count = launched.size
                compose.onNodeWithText(label).assertIsDisplayed().assertIsFocused()
                    .performKeyInput { pressKey(Key.DirectionCenter) }
                compose.runOnIdle {
                    assertEquals(count + 1, launched.size)
                    val arg = launched.last()
                    assertEquals(index, arg.playIndex)
                    assertEquals(episodes[index], arg.playlists[arg.playlistIndex].episodeList[index])
                    assertEquals(start, arg.resumePositionMs)
                }
            }
            checkButton("繼續觀看  第03集", 2, 600_000L)
            // The activity result has already returned. No manual refresh or new detail request.
            dao.saveHistory(paused.copy(animeId = "17", episodeId = "a2", lastEpisodeName = "第03集",
                updateTime = paused.updateTime + 100L, lastPlayTime = paused.videoDuration))
            release.countDown()
            compose.waitUntil(8_000L) { model.watchState.value?.remote?.episodeId == "a0" }
            checkButton("播放  第04集", 5, 0L)
            dao.saveHistory(paused.copy(animeId = "17", episodeId = "a2", lastEpisodeName = "第03集",
                updateTime = paused.updateTime + 200L, lastPlayTime = 31_000L))
            checkButton("繼續觀看  第03集", 2, 31_000L)
            assertNull(dao.queryHistoryByEpisodeId(owner, "a0", source, "17"))
        } finally {
            release.countDown()
            runBlocking { model.viewModelScope.coroutineContext.job.cancelAndJoin() }
            db.close()
            directory.delete()
        }
    }
}
