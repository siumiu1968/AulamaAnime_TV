package com.jing.sakura.auth

import com.jing.sakura.detail.buildEpisodeProgress
import com.jing.sakura.data.AnimeData
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class DetailHistoryTest {
    private class Storage(private val guest: Boolean = false) : AulamaAuthStorage {
        override fun loadSession() = if (guest) null else AuthSession("test-token", "Bearer", Long.MAX_VALUE,
            AulamaAccount("Test", "free", "a@example.com"))
        override fun saveSession(session: AuthSession) = Unit
        override fun clearSession() = Unit
        override fun stableDeviceId() = "test-device"
    }

    @Test fun guestPostersUseBatchesAndKeepLocalImagesWhenAnEditIsUnavailable() = runBlocking {
        MockWebServer().use { server ->
            val cover = "https://aulama.org/anime/api/image?artwork=${"f".repeat(64)}.webp"
            val otherHost = cover.replace("aulama.org", "images.example")
            repeat(2) {
                server.enqueue(MockResponse().setBody("""{"posters":{"1":"$cover","2":"$otherHost","33":"$cover"}}"""))
            }
            server.enqueue(MockResponse().setResponseCode(503))
            server.start()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val localUrl = server.url(request.url.encodedPath).newBuilder().encodedQuery(request.url.encodedQuery).build()
                chain.proceed(request.newBuilder().url(localUrl).build())
            }.build()
            val repository = AulamaAuthRepository(client, Storage(guest = true))
            val items = (1..33).map { AnimeData("cycani:$it", "", "作品", imageUrl = "old", sourceId = "cycani") }
            val updated = repository.withCatalogRatings(items + items.first(), refreshPosters = true)
            assertEquals(2, server.requestCount)
            val batches = List(2) {
                val request = server.takeRequest()
                assertNull(request.getHeader("Authorization"))
                assertEquals("/anime/api/catalog-ratings", request.requestUrl?.encodedPath)
                request.requestUrl!!.queryParameter("ids")!!.split(",")
            }
            assertEquals(listOf(1, 32), batches.map { it.size }.sorted())
            assertEquals((1..33).map(Int::toString).toSet(), batches.flatten().toSet())
            assertEquals(cover, updated.first().imageUrl)
            assertEquals(cover, updated[32].imageUrl)
            assertEquals(cover, updated.last().imageUrl)
            assertEquals(items.subList(1, 32), updated.subList(1, 32))
            assertEquals(updated.take(2), repository.withCatalogRatings(updated.take(2), refreshPosters = true))
        }
    }

    @Test fun aBrokenLibraryEndpointDoesNotEraseTheOtherPage() = runBlocking {
        MockWebServer().use { server ->
            var broken = "favorites"
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val path = request.path.orEmpty().substringAfterLast('/')
                    if (path == broken) return MockResponse().setResponseCode(502)
                    if (broken == "slow" && path == "history") {
                        return MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE)
                    }
                    return when (path) {
                        "history" -> MockResponse().setBody("""{"items":[{"animeId":"11","title":"動畫","rating":"7.1","sourceTypeId":20}]}""")
                        "favorites" -> MockResponse().setBody("""{"items":[{"id":"12","title":"另一套動畫","rating":"8.1"}]}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
            }.build()
            val repository = AulamaAuthRepository(client, Storage())
            val record = repository.fetchTvLibrary(LibraryPage.History).historyItems.single()
            assertEquals("cycani", record.playbackSourceId)
            assertEquals(1, server.requestCount)
            assertEquals("11", repository.fetchTvLibrary().continueWatching.single().id)
            assertTrue(runCatching { repository.fetchTvLibrary(LibraryPage.Favorites) }.isFailure)
            broken = "history"
            assertEquals("12", repository.fetchTvLibrary(LibraryPage.Favorites).favorites.single().id)
            assertEquals("12", repository.fetchTvLibrary().favorites.single().id)
            assertTrue(runCatching { repository.fetchTvLibrary(LibraryPage.History) }.isFailure)
            broken = "slow"
            val items = kotlinx.coroutines.withTimeout(6_000L) {
                repository.fetchTvLibrary(LibraryPage.Favorites).favorites
            }
            assertEquals("12", items.single().id)
        }
    }

    @Test fun webCompletionIsSharedAcrossTvSourcesWithoutLoadingFavoritesOrScores() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                chain.proceed(request.newBuilder().url(server.url(request.url.encodedPath)).build())
            }.build()
            val repository = AulamaAuthRepository(client, Storage())
            fun enqueue(secondComplete: Boolean) = server.enqueue(MockResponse().setBody("""
                {"items":[{"animeId":"cw:3946","animeTitle":"藥屋少女的呢喃 第三季",
                "sourceTypeId":"20","episodeId":"web:3","episodeIndex":2,
                "episodeLabel":"第03集","currentTime":300,"duration":1200,
                "episodeProgress":{"0":{"completed":true,"currentTime":0},
                "1":{"completed":$secondComplete,"currentTime":0}}}]}
            """.trimIndent()))
            enqueue(false)
            val first = checkNotNull(repository.fetchTvHistoryItem("cw:3946"))
            assertEquals("20", first.sourceTypeId)
            assertEquals(1f, buildEpisodeProgress(emptyList(), first)[1])
            assertEquals(0.25f, buildEpisodeProgress(emptyList(), first)[3])
            enqueue(true)
            val updated = checkNotNull(repository.fetchTvHistoryItem("cw:3946"))
            assertEquals(1f, buildEpisodeProgress(emptyList(), updated)[2])
            assertEquals(2, server.requestCount)
            repeat(2) { assertEquals("/anime/api/history", server.takeRequest().path) }
        }
    }

    @Test fun anotherTitleCannotSupplyTheEpisodeProgress() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url("/history")).build())
            }.build()
            server.enqueue(MockResponse().setBody("""{"items":[{"animeId":"cw:999","title":"Other","completed":true}]}"""))
            assertNull(AulamaAuthRepository(client, Storage()).fetchTvHistoryItem("cw:3946"))
        }
    }
}
