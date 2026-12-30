package com.jing.sakura.history

import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.auth.*
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.room.SakuraDatabase
import com.jing.sakura.room.VideoHistoryEntity
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmediateResumeTest {
    @Test fun guestReturnsBeforeTheShelfRefreshes() = verify(signedIn = false)
    @Test fun memberReturnsBeforeTheCloudResponds() = verify(signedIn = true)

    private fun verify(signedIn: Boolean) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, SakuraDatabase::class.java).build()
        val dao = db.getVideoHistoryDao()
        val id = "en:205907:59637"
        val first = "en1:205907:59637:1"
        val second = "en1:205907:59637:2"
        val detail = """{"ok":true,"item":{"id":"$id","title":"Test","anilistId":205907,"malId":59637,
            "providerEpisodeCounts":{"en1":2},"catalogEpisodeCount":2,"completion":{"finished":true},
            "episodes":[{"episodeIndex":0,"id":"$first"},{"episodeIndex":1,"id":"$second"}]}}"""
        val cloud = """{"ok":true,"items":[{"animeId":"$id","title":"Test","episodeId":"$first",
            "episodeIndex":0,"episodeLabel":"Ep 1","episodeCount":2,"provider":"en1",
            "currentTime":120,"duration":1440,"updatedAt":"2023-11-14T22:13:20.000Z"}]}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val body = if (chain.request().url.pathSegments.last() == "history") cloud else detail
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(body.toResponseBody()).build()
        }.build()
        val auth = AulamaAuthRepository(client, object : AulamaAuthStorage {
            override fun loadSession() = if (signedIn)
                AuthSession("fixture", "Bearer", Long.MAX_VALUE, AulamaAccount("test", "free", "viewer@example.test")) else null
            override fun saveSession(session: AuthSession) = Unit
            override fun clearSession() = Unit
            override fun stableDeviceId() = "fixture"
        })
        val repo = WebPageRepository(client, auth) { TvLanguage.English }
        val model = HistoryViewModel(dao, repo, auth, GuestLibraryStore(app))
        try {
            val row = VideoHistoryEntity(first, EnglishSource.ID, "Test", id, "Ep 1",
                1_700_000_000_000, 120_000, 1_440_000, accountKey = auth.session.value.historyKey,
                episodeIndex = 0, episodeCount = 2)
            val card = row.toGuestAnimeData()
            dao.saveHistory(row)
            val button = if (signedIn) {
                model.refreshLibrary(favoritesOnly = false).join()
                model.content.value.library.historyItems.first().toVideoHistoryEntity()
            } else row
            assertEquals(120_000L, model.resume(card, button)?.resumePositionMs)
            val advanced = row.copy(lastPlayTime = 780_000, updateTime = row.updateTime + 1000)
            assertTrue(dao.savePlaybackHistory(advanced))
            dao.saveHistory(advanced.copy(accountKey = "someone-else", updateTime = row.updateTime + 9000, lastPlayTime = 999_000))
            assertEquals(780_000L, model.resume(card, button)?.resumePositionMs)
            val rewind = advanced.copy(lastPlayTime = 480_000, updateTime = row.updateTime + 2000)
            assertTrue(dao.savePlaybackHistory(rewind))
            assertFalse(dao.savePlaybackHistory(advanced)) // Delayed write captured before the rewind.
            assertEquals(480_000L, model.resume(card, button)?.resumePositionMs)
            assertEquals(780_000L, model.resume(card, advanced.copy(updateTime = rewind.updateTime + 1))?.resumePositionMs)
            dao.saveHistory(rewind.copy(episodeId = second, lastEpisodeName = "Ep 2", episodeIndex = 1,
                lastPlayTime = 91_000, updateTime = row.updateTime + 86_400_000))
            val past = requireNotNull(model.resume(card, rewind, WatchCalendar(rewind.updateTime).today))
            assertEquals(0, past.playIndex)
            assertEquals(480_000L, past.resumePositionMs)
            val next = requireNotNull(model.resume(card, button))
            assertEquals(1, next.playIndex)
            assertEquals(91_000L, next.resumePositionMs)
        } finally {
            model.viewModelScope.coroutineContext.job.cancelAndJoin()
            db.close()
        }
    }
}
