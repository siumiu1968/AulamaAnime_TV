package com.jing.sakura.detail

import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.AulamaAuthStorage
import com.jing.sakura.auth.AuthSession
import com.jing.sakura.auth.GuestLibraryStore
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.room.SakuraDatabase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class DetailSeriesRefreshTest {
    @Test fun returningToACachedShowRefreshesOnlyItsAiringState() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, SakuraDatabase::class.java).build()
        val requests = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            if (url.queryParameter("sections") == "related" || url.pathSegments.last() == "recommendations") {
                // Ranking is requested independently of the two status checks.
                return@addInterceptor Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("fixture").body("""{"ok":true,"recommendations":[]}""".toResponseBody()).build()
            }
            requests += url.encodedPath
            val finished = requests.size > 1
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("""{"ok":true,"item":{"id":"11","currentEpisode":"2",
                    "completion":{"finished":$finished,"expectedEpisodes":2}}}""".toResponseBody()).build()
        }.build()
        val auth = AulamaAuthRepository(client, object : AulamaAuthStorage {
            override fun loadSession(): AuthSession? = null
            override fun saveSession(session: AuthSession) = Unit
            override fun clearSession() = Unit
            override fun stableDeviceId() = "test"
        })
        val directory = File(app.cacheDir, "status-${UUID.randomUUID()}")
        val cache = DetailPageCache(directory, usableSpace = { 0L })
        val source = CycaniSource.SOURCE_ID
        val detail = AnimeDetailPageData("11", "A", "", "", playLists = listOf(
            AnimePlayList("Line", (1..2).map { AnimePlayListEpisode("Ep $it", "section-$it") })))
        cache.put(source, detail, revision = "same")
        val model = DetailPageViewModel("11", WebPageRepository(client, auth), db.getVideoHistoryDao(),
            auth, GuestLibraryStore(app), source, cache, expectedEpisodes = 2)
        try {
            withTimeout(5_000L) {
                val watching = launch { model.observeSeriesStatus() }
                model.detailPageData.first { it.getOrNull()?.seriesFinished == false }
                watching.cancelAndJoin()
                model.observeSeriesStatus()
            }
            assertEquals(detail.copy(seriesFinished = true), model.detailPageData.value.getOrNull())
            assertEquals(true, cache.peek(source, "11")?.detail?.seriesFinished)
            assertEquals(listOf("/anime/api/preview/11", "/anime/api/preview/11"), requests)
        } finally {
            model.viewModelScope.coroutineContext.job.cancelAndJoin()
            db.close()
            directory.delete()
        }
    }
}
