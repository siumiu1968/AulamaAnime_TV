package com.jing.sakura.detail

import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.AulamaAuthStorage
import com.jing.sakura.auth.AuthSession
import com.jing.sakura.auth.GuestLibraryStore
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.room.SakuraDatabase
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class EnglishRelatedLoadingTest {
    private val id = "en:205907:59637"
    private val source = EnglishSource.ID
    private val coreStarted = CountDownLatch(1)
    private val rankingStarted = CountDownLatch(1)
    private val releaseCore = CountDownLatch(1)
    private val releaseRanking = CountDownLatch(1)
    private val coreCalls = AtomicInteger()
    private val rankingCalls = AtomicInteger()
    private val expected = listOf("en:102:202", "en:101:201")

    private val subject = """"id":"$id","title":"Test","anilistId":205907,"malId":59637,
        "providerEpisodeCounts":{"en1":1},"catalogEpisodeCount":1,"completion":{"finished":true}"""
    private val core = """{"ok":true,"item":{$subject,
        "episodes":[{"episodeIndex":0,"id":"en1:205907:59637:1"}]}}"""
    private fun ranking(cards: Boolean = true): String {
        val rows = if (!cards) "" else listOf(2, 1, 2).joinToString(",") {
            """{"id":"en:10$it:20$it","anilistId":10$it,"malId":20$it,"title":"Related $it",
               "providerEpisodeCounts":{"en1":1}}"""
        }
        return """{"ok":true,"item":{$subject,"relatedReady":true,"related":[$rows]}}"""
    }

    private fun exercise(
        failedFirst: Boolean = false,
        cachedAt: Long? = null,
        empty: Boolean = false,
        check: suspend (DetailPageViewModel) -> Unit
    ) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, SakuraDatabase::class.java).build()
        val directory = File(app.cacheDir, "related-${UUID.randomUUID()}")
        val cache = DetailPageCache(directory, usableSpace = { 0L })
        if (cachedAt != null) {
            val stored = AnimeDetailPageData(id, "Test", "", "",
                playLists = listOf(AnimePlayList("Line", listOf(AnimePlayListEpisode("Ep 1", "en1:205907:59637:1")))),
                otherAnimeList = listOf(AnimeData("en:1:2", "", "Previous", sourceId = source)))
            cache.put(source, stored, enrichedAt = cachedAt)
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when {
                request.url.queryParameter("stage") == "core" -> {
                    val first = coreCalls.incrementAndGet() == 1
                    coreStarted.countDown()
                    releaseCore.await(8, TimeUnit.SECONDS)
                    if (first && failedFirst) core.replace(id, "en:1:2") else core
                }
                request.url.queryParameter("sections") == "related" -> {
                    val first = rankingCalls.incrementAndGet() == 1
                    rankingStarted.countDown()
                    if (first) releaseRanking.await(8, TimeUnit.SECONDS)
                    ranking(!empty && !(failedFirst && first))
                }
                else -> """{"ok":true,"items":[],"recommendations":[]}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()
        val auth = AulamaAuthRepository(client, object : AulamaAuthStorage {
            override fun loadSession(): AuthSession? = null
            override fun saveSession(session: AuthSession) = Unit
            override fun clearSession() = Unit
            override fun stableDeviceId() = "test"
        })
        val model = DetailPageViewModel(id, WebPageRepository(client, auth) { TvLanguage.English },
            db.getVideoHistoryDao(), auth, GuestLibraryStore(app), source, cache,
            expectedEpisodes = if (cachedAt != null && !empty) 2 else 1)
        try {
            withTimeout(7_000) { check(model) }
        } finally {
            releaseCore.countDown()
            releaseRanking.countDown()
            model.viewModelScope.coroutineContext.job.cancelAndJoin()
            db.close()
            directory.delete()
        }
    }

    @Test fun coldRankingStartsWhileCoreIsBlockedAndDrawsWithFirstPage() = exercise { model ->
        assertTrue(coreStarted.await(3, TimeUnit.SECONDS))
        assertTrue(rankingStarted.await(3, TimeUnit.SECONDS))
        assertTrue(model.detailPageData.value.isLoading())
        releaseRanking.countDown()
        releaseCore.countDown()
        val first = model.detailPageData.first { !it.isLoading() }.getOrNull()!!
        assertEquals(expected, first.otherAnimeList.map { it.id })
        assertTrue(first.hasEpisodes)
        assertEquals(1, rankingCalls.get())
    }

    @Test fun slowRankingCannotDelayTheEpisodeMenuOrTheReleaseCheck() = exercise { model ->
        releaseCore.countDown()
        assertTrue(rankingStarted.await(3, TimeUnit.SECONDS))
        val first = model.detailPageData.first { !it.isLoading() }.getOrNull()!!
        assertTrue(first.hasEpisodes)
        assertTrue(first.otherAnimeList.isEmpty())
        model.observeSeriesStatus()
        releaseRanking.countDown()
        val ranked = model.detailPageData.first { it.getOrNull()?.otherAnimeList?.isNotEmpty() == true }
        assertEquals(expected, ranked.getOrNull()!!.otherAnimeList.map { it.id })
        assertEquals(1, rankingCalls.get())
    }

    @Test fun leavingBeforeRankingReturnsDiscardsTheLateResponse() = exercise { model ->
        releaseCore.countDown()
        assertTrue(rankingStarted.await(3, TimeUnit.SECONDS))
        val first = model.detailPageData.first { !it.isLoading() }.getOrNull()!!
        assertTrue(first.otherAnimeList.isEmpty())
        val owner = model.viewModelScope.coroutineContext.job
        owner.cancel()
        releaseRanking.countDown()
        owner.join()
        assertEquals(first, model.detailPageData.value.getOrNull())
        assertEquals(1, rankingCalls.get())
    }

    @Test fun retryAfterMismatchedCoreStartsANewRanking() = exercise(failedFirst = true) { model ->
        assertTrue(rankingStarted.await(3, TimeUnit.SECONDS))
        releaseCore.countDown()
        model.detailPageData.first { it.isError() }
        model.loadData()
        val page = model.detailPageData.first { it.getOrNull()?.otherAnimeList?.isNotEmpty() == true }
        assertEquals(expected, page.getOrNull()!!.otherAnimeList.map { it.id })
        assertEquals(2, rankingCalls.get())
        assertEquals(2, coreCalls.get())
    }

    @Test fun freshRankingIsReusedWhileEpisodeListRefreshes() = exercise(cachedAt = System.currentTimeMillis()) { model ->
        releaseCore.countDown()
        val first = model.detailPageData.first { it.getOrNull()?.seriesFinished == true }.getOrNull()!!
        assertEquals("en:1:2", first.otherAnimeList.single().id)
        assertEquals(1, coreCalls.get())
        assertEquals(0, rankingCalls.get())
    }

    @Test fun temporaryEmptyRankingKeepsPreviousVerifiedTitles() = exercise(cachedAt = 1L, empty = true) { model ->
        releaseRanking.countDown()
        val page = model.detailPageData.first { it.getOrNull()?.seriesFinished == true }.getOrNull()!!
        assertEquals("en:1:2", page.otherAnimeList.single().id)
        assertEquals(0, coreCalls.get())
        assertEquals(1, rankingCalls.get())
    }
}
