package com.jing.sakura.auth

import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue

class TvLibraryRetryTest {
    private val en = "en:154587:52991"
    private val requests = ConcurrentLinkedQueue<Request>()

    private val storage = object : AulamaAuthStorage {
        override fun loadSession() = AuthSession("a", "Bearer", Long.MAX_VALUE,
            AulamaAccount("Test", "free", "test@example.test"))
        override fun saveSession(session: AuthSession) = Unit
        override fun clearSession() = Unit
        override fun stableDeviceId() = "test"
    }

    private fun fixture(reply: (Request) -> Response.Builder): AulamaAuthRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            reply(request).request(request).protocol(Protocol.HTTP_1_1).message("fixture").build()
        }.build()
        return AulamaAuthRepository(client, storage)
    }

    private fun response(code: Int, body: String = "") = Response.Builder().code(code).body(body.toResponseBody())

    @Test fun homeRetriesOnlyTheFailedEnglishSectionAndKeepsProgress() = runBlocking {
        val repo = fixture { request ->
            if (request.url.encodedPath.endsWith("/favorites")) {
                response(200, """{"items":[{"id":"$en","title":"Series"}]}""")
            } else if (requests.count { it.url == request.url } == 1) {
                response(503)
            } else {
                response(200, """{"items":[{"animeId":"$en","title":"Series","currentTime":23,"duration":100}]}""")
            }
        }
        val home = repo.fetchTvLibrary(sourceId = EnglishSource.ID)
        assertEquals(23.0, home.historyItems.single().currentTimeSeconds, 0.001)
        assertEquals(en, home.favorites.single().id)
        assertEquals(2, requests.count { it.url.encodedPath == "/anime/api/en/history" })
        assertEquals(1, requests.count { it.url.encodedPath == "/anime/api/en/favorites" })
        assertTrue(requests.all { it.method == "GET" && it.header("Authorization") == "Bearer a" })
    }

    @Test fun chineseDetailReadsKeepTheEditionAndWaitForShortRetryAfter() = runBlocking {
        val repo = fixture {
            when (requests.size) {
                1 -> response(502).header("Retry-After", "1")
                2 -> response(200, """{"items":[{"animeId":"11","title":"作品"}]}""")
                3 -> response(504)
                else -> response(200, """{"items":[{"id":"11","title":"作品"}]}""")
            }
        }
        val start = System.nanoTime()
        assertEquals("11", repo.fetchTvHistoryItem("11")?.animeId)
        assertTrue(System.nanoTime() - start >= 1_000_000_000L)
        assertEquals("11", repo.fetchFavorites(CycaniSource.SOURCE_ID).single().id)
        assertEquals(listOf("history", "history", "favorites", "favorites"), requests.map { it.url.pathSegments.last() })
        assertTrue(requests.all { it.url.encodedQuery == "edition=zh" })
    }

    @Test fun historyReportsTheLastFailureWithoutAThirdAttempt() = runBlocking {
        val repo = fixture { response(if (requests.size == 1) 503 else 504) }
        val error = runCatching { repo.fetchTvLibrary(LibraryPage.History, EnglishSource.ID) }.exceptionOrNull()
        assertTrue(error is IllegalStateException && error.message.orEmpty().contains("504"))
        assertEquals(2, requests.size)
    }

    @Test fun serverBackoffAndNonTransientErrorsAreNotRetried() = runBlocking {
        for (code in listOf(403, 404, 408, 429, 500, 503)) {
            requests.clear()
            val repo = fixture { response(code).header("Retry-After", if (code == 503) "120" else "0") }
            assertTrue(runCatching { repo.fetchFavorites(EnglishSource.ID) }.isFailure)
            assertEquals(1, requests.size)
        }
        val repo = fixture { response(401) }
        assertNull(repo.fetchTvHistoryItem(en))
        assertNull(repo.session.value)
        assertEquals(2, requests.size)
    }

    @Test fun transportCannotAddAnImmediateThirdRequestOrRetryA408() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url("/history")).build())
            }.build()
            val repo = AulamaAuthRepository(client, storage)
            server.enqueue(MockResponse().setResponseCode(502))
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setResponseCode(408))
            server.enqueue(MockResponse().setResponseCode(500))
            assertTrue(runCatching { repo.fetchTvHistoryItem(en) }.isFailure)
            assertEquals(2, server.requestCount)
            assertTrue(runCatching { repo.fetchTvHistoryItem(en) }.isFailure)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun englishDiscoveryRetriesOnceWithoutDelayingDetailFallbackOrRepeatingRelatedCards() = runBlocking {
        val repo = fixture { request ->
            if (requests.count { it.url == request.url } == 1) response(503) else response(200, "ok")
        }
        val base = "https://aulama.org/anime/api/en/"
        val list = (base + "list?year=2027").toHttpUrl()
        assertEquals("ok", repo.catalogBody(list))
        assertEquals(2, requests.count { it.url == list })
        for (query in listOf("stage=core", "sections=related")) {
            val url = (base + "detail/$en?$query").toHttpUrl()
            assertNull(repo.catalogBody(url))
            assertEquals(1, requests.count { it.url == url })
        }
    }

    @Test fun mutationsAndOtherReadsStillRunOnce() = runBlocking {
        val repo = fixture { response(503) }
        assertFalse(repo.saveFavorite(FavoritePayload(en, "Series")))
        assertFalse(repo.deleteFavorite(en))
        assertTrue(runCatching { repo.fetchSearchHistory() }.isFailure)
        assertEquals(listOf("POST", "DELETE", "GET"), requests.map { it.method })
    }

    @Test fun logoutAccountSwitchAndCancellationStopThePendingRetry() = runBlocking {
        for (action in listOf("logout", "switch", "cancel")) {
            requests.clear()
            val first = CompletableDeferred<Unit>()
            val repo = fixture { first.complete(Unit); response(503) }
            val load = async { repo.fetchTvHistoryItem(en) }
            first.await()
            delay(60)
            when (action) {
                "logout" -> repo.clearSession()
                "switch" -> repo.authorize(DeviceTokenPollResult.Authorized("b", "Bearer", 3600,
                    AulamaAccount("Other", "free", "other@example.test")), System.currentTimeMillis())
                else -> load.cancelAndJoin()
            }
            if (action == "cancel") assertTrue(load.isCancelled) else assertNull(load.await())
            assertEquals(action, 1, requests.size)
        }
    }
}
