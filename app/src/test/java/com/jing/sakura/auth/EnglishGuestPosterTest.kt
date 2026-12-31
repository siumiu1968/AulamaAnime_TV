package com.jing.sakura.auth

import com.jing.sakura.data.AnimeData
import com.jing.sakura.repo.EnglishSource
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishGuestPosterTest {
    private val id = "en:219548:65323"
    private val chinese = "https://img1.cycapp.org/pic/cover/l/a6/a8/718694_o0TAd.jpg"
    private val english = "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/bx219548-VaPHiy1b7U2X.jpg"
    private val card = AnimeData(id, "", "Spirit Circle", imageUrl = english,
        sourceId = EnglishSource.ID, year = "2027", rating = "8.1", favoriteAddedAtEpochMs = 77L)

    private fun proxy(url: String) = "/anime/api/image?url=" + URLEncoder.encode(url, "UTF-8")

    private fun repository(signedIn: Boolean = false, reply: (Request) -> String): AulamaAuthRepository {
        val storage = object : AulamaAuthStorage {
            override fun loadSession() = if (signedIn) AuthSession("test", "Bearer", Long.MAX_VALUE,
                AulamaAccount("Test", "free", "test@example.test")) else null
            override fun saveSession(session: AuthSession) = Unit
            override fun clearSession() = Unit
            override fun stableDeviceId() = "test"
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(reply(chain.request()).toResponseBody()).build()
        }.build()
        return AulamaAuthRepository(client, storage)
    }

    @Test fun guestRefreshBatchesOnlyExactPairsAndKeepsTheOldEnglishFallback() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        val repo = repository { request ->
            requests += request
            """{"ok":true,"posters":{"$id":"${proxy(chinese)}","en:1:2":"$chinese"}}"""
        }
        val valid = listOf(card) + (1..32).map { card.copy(id = "en:$it:$it") }
        val cards = valid + listOf(card.copy(imageUrl = proxy(english)), card.copy(id = "en:1:0"),
            card.copy(id = "en:1:1,en:2:2"))
        val refreshed = repo.withCatalogRatings(cards, refreshPosters = true)
        assertEquals(2, requests.size)
        assertTrue(requests.all { it.url.encodedPath == "/anime/api/en/catalog-ratings" &&
            it.header("Authorization") == null && it.header("X-Aulama-TV-Trial") == null })
        val batches = requests.map { it.url.queryParameter("ids")!!.split(',') }
        assertEquals(listOf(1, 32), batches.map { it.size }.sorted())
        assertEquals(valid.map { it.id }.toSet(), batches.flatten().toSet())
        val updated = card.copy(imageUrl = chinese, posterAlternates = listOf(english))
        assertEquals(cards.map { if (it.id == id) updated else it }, refreshed)
    }

    @Test fun oldChineseCoverGetsTheCorrectEnglishBackupWithoutAnExtraRequest() = runBlocking {
        var calls = 0
        val repo = repository { request ->
            calls++
            assertEquals("1", request.url.queryParameter("alternates"))
            """{"ok":true,"posters":{"$id":"${proxy(chinese)}"},
                "posterAlternates":{"$id":["${proxy(english)}","https://invalid.test/image"],"en:1:2":["$chinese"]}}"""
        }
        val old = card.copy(imageUrl = chinese)
        assertEquals(old.copy(posterAlternates = listOf(english)),
            repo.withCatalogRatings(listOf(old), refreshPosters = true).single())
        assertEquals(1, calls)
    }

    @Test fun missingWrongSeasonInvalidAndOfflineCoversLeaveTheGuestCardIntact() = runBlocking {
        val cards = listOf(card)
        val samples = listOf("""{"ok":true,"posters":{"en:219548:65324":"$chinese"}}""",
            """{"ok":true,"posters":{"$id":"https://untrusted.example/cover.png"}}""",
            """{"ok":false,"posters":{"$id":"$chinese"}}""", """{"ok":true,"posters":{}}""", "bad json", null)
        for (sample in samples) {
            val repo = repository { sample ?: throw IOException("offline") }
            assertEquals(cards, repo.withCatalogRatings(cards, refreshPosters = true))
        }
    }

    @Test fun signedInHistoryAndFavoritesReuseBothCoversWithoutAnotherRequest() = runBlocking {
        val paths = CopyOnWriteArrayList<String>()
        val repo = repository(signedIn = true) { request ->
            paths += request.url.encodedPath
            """{"ok":true,"items":[{"id":"$id","animeId":"$id","title":"Spirit Circle",
                "anilistId":219548,"malId":65323,"poster":"${proxy(chinese)}","posterAlternates":["${proxy(english)}"],
                "episodeIndex":0,"episodeId":"en1:219548:65323:1","episodeLabel":"Episode 1","provider":"en1",
                "currentTime":45,"duration":1440,"updatedAt":"2026-12-29T09:20:00Z","completed":false}]}"""
        }
        val library = repo.fetchTvLibrary(sourceId = EnglishSource.ID)
        val cards = listOf(library.favorites.single(), library.continueWatching.single())
        assertTrue(cards.all { it.imageUrl == chinese && it.posterAlternates == listOf(english) })
        assertEquals(cards, repo.withCatalogRatings(cards, refreshPosters = true))
        assertEquals(listOf("/anime/api/en/favorites", "/anime/api/en/history"), paths.sorted())
    }
}
