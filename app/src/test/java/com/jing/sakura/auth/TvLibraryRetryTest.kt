package com.jing.sakura.auth

import com.jing.sakura.data.NamedValue
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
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
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit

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

    @Test fun translationRequestsUseTheExactEnglishLineWithoutSendingAnEpisodeIdOrComments() = runBlocking {
        val json = """{"ok":true,"items":[]}"""
        val repo = fixture { response(200, json) }
        assertEquals(json, repo.chineseDanmakuForTranslation(en, 7, "en2"))
        val request = requests.single()
        assertEquals("GET", request.method)
        assertEquals("/anime/api/community/danmaku", request.url.encodedPath)
        assertEquals(setOf("animeId", "episodeIndex", "provider", "translationSource"), request.url.queryParameterNames)
        assertEquals(en, request.url.queryParameter("animeId"))
        assertEquals("7", request.url.queryParameter("episodeIndex"))
        assertEquals("en2", request.url.queryParameter("provider"))
        assertEquals("zh", request.url.queryParameter("translationSource"))
        assertEquals("Bearer a", request.header("Authorization"))
        assertNull(request.body)
        assertNull(repo.chineseDanmakuForTranslation(en, -1, "en1"))
        assertNull(repo.chineseDanmakuForTranslation("cw:12", 0, "en1"))
        assertNull(repo.chineseDanmakuForTranslation(en, 0, "cycani"))
        repo.clearSession()
        assertNull(repo.chineseDanmakuForTranslation(en, 0, "en1"))
        assertEquals(1, requests.size)
    }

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

    @Test fun signedInDiscoveryRecoversFromOneUnavailableIdentityCheckWithoutSwitchingToGuest() = runBlocking {
        val repo = fixture {
            if (requests.size == 1) response(503, """{"ok":false,"error":"Aulama ID service is temporarily unavailable"}""")
            else response(200, """{"total":1,"items":[{"id":"cw:12","title":"首集"}]}""")
        }
        val source = CycaniSource(OkHttpClient(), repo)
        val page = source.queryByCategory(listOf(NamedValue("type_id", "20")), 1)
        assertEquals("cw:12", page.animeList.single().id)
        assertEquals(2, requests.size)
        val url = requests.map { it.url }.distinct().single()
        assertEquals("/anime/api/list", url.encodedPath)
        assertEquals("1", url.queryParameter("page"))
        assertEquals("20", url.queryParameter("type_id"))
        assertTrue(requests.all { it.header("Authorization") == "Bearer a" && it.header("X-Aulama-TV-Trial") == null })
    }

    @Test fun chineseDiscoveryReplaysTheSamePageAndFiltersOnlyOnce() = runBlocking {
        val repo = fixture {
            when (requests.size) {
                1 -> throw SocketTimeoutException("connect timed out")
                2 -> response(200, """{"total":45,"items":[{"id":"cw:123","title":"作品"}]}""")
                else -> response(503)
            }
        }
        val source = CycaniSource(OkHttpClient(), repo)
        val filters = listOf(NamedValue("type_id", "20"), NamedValue("year", "2027"), NamedValue("class", "奇幻"))
        val page = source.queryByCategory(filters, 2)
        assertEquals("cw:123", page.animeList.single().id)
        assertTrue(page.hasNextPage)
        assertTrue(runCatching { source.queryByCategory(filters, 2) }.isFailure)
        assertEquals(4, requests.size)
        val url = requests.map { it.url }.distinct().single()
        assertEquals("/anime/api/list", url.encodedPath)
        assertEquals("current", url.queryParameter("catalog_mode"))
        assertEquals("2", url.queryParameter("page"))
        assertEquals("20", url.queryParameter("limit"))
        filters.forEach { assertEquals(it.value, url.queryParameter(it.name)) }
        assertTrue(requests.all { it.header("Authorization") == "Bearer a" })
    }

    @Test fun coldDiscoveryAllowsSlowHeadersWhileHomeKeepsItsOriginalDeadline() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val deadlines = ConcurrentLinkedQueue<Int>()
            val client = OkHttpClient.Builder().readTimeout(150, TimeUnit.MILLISECONDS).addInterceptor { chain ->
                deadlines.add(chain.readTimeoutMillis())
                chain.proceed(chain.request().newBuilder().url(server.url("/list")).build())
            }.build()
            val repo = AulamaAuthRepository(client, storage)
            val filters = mapOf("type_id" to "21")
            server.enqueue(MockResponse().setHeadersDelay(400, TimeUnit.MILLISECONDS)
                .setBody("""{"total":1,"items":[{"id":"9","title":"Film"}]}"""))
            assertEquals("9", repo.fetchCatalogPage(filters, 1, 20, forDiscovery = true)?.animeList?.single()?.id)
            server.enqueue(MockResponse().setResponseCode(503))
            assertTrue(runCatching { repo.fetchCatalogPage(filters, 1, 18) }.isFailure)
            assertEquals(2, server.requestCount)
            assertTrue(deadlines.first() in 16_000..25_000)
            assertEquals(150, deadlines.last())
        }
    }

    @Test fun leavingDiscoveryCancelsAnIncompleteBodyWithoutRetry() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val headers = CompletableDeferred<Unit>()
            val client = OkHttpClient.Builder().eventListener(object : EventListener() {
                override fun responseHeadersEnd(call: Call, response: Response) {
                    headers.complete(Unit)
                }
            }).addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url("/list")).build())
            }.build()
            val repo = AulamaAuthRepository(client, storage)
            server.enqueue(MockResponse().setBodyDelay(2, TimeUnit.SECONDS).setBody("""{"items":[]}"""))
            val load = async { repo.fetchCatalogPage(emptyMap(), 1, 20, forDiscovery = true) }
            withTimeout(2_000) { headers.await() }
            delay(60)
            withTimeout(1_000) { load.cancelAndJoin() }
            assertTrue(load.isCancelled)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun chineseDiscoveryStopsOnAccessDecisionsAccountChangeAndExit() = runBlocking {
        for (code in listOf(401, 403, 429, 503)) {
            requests.clear()
            val repo = fixture { response(code).header("Retry-After", "120") }
            runCatching { repo.fetchCatalogPage(emptyMap(), 1, 20, forDiscovery = true) }
            assertEquals(code.toString(), 1, requests.size)
        }
        for (exit in listOf(true, false)) {
            requests.clear()
            val first = CompletableDeferred<Unit>()
            val repo = fixture { first.complete(Unit); response(502) }
            val load = async { repo.fetchCatalogPage(emptyMap(), 1, 20, forDiscovery = true) }
            first.await()
            delay(60)
            if (exit) load.cancelAndJoin() else {
                repo.authorize(DeviceTokenPollResult.Authorized("b", "Bearer", 3600,
                    AulamaAccount("Other", "free", "other@example.test")), System.currentTimeMillis())
                assertNull(load.await())
            }
            assertEquals(1, requests.size)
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
