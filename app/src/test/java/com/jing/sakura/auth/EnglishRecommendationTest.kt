package com.jing.sakura.auth

import com.jing.sakura.repo.EnglishSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class EnglishRecommendationTest {
    private val work = "en:21087:30276"
    private val sequel = "en:97668:34134"
    private val third = "en:153800:52807"

    private fun card(id: String, counts: String = """{"en1":2,"en2":2}"""): String {
        val (_, ani, mal) = id.split(':')
        return """{"id":"$id","title":"Show $ani","anilistId":$ani,"malId":$mal,
            "poster":"/anime/api/image?url=https%3A%2F%2Fexample.org%2F$ani.jpg","tags":["Action"],
            "anilistRating":8.5,"catalogEpisodeCount":2,"providerEpisodeCounts":$counts}"""
    }

    private fun detail(): String = """{"ok":true,"item":{${card(work).drop(1).dropLast(1)},
        "relatedReady":true,"related":[${card(work)},${card(sequel)},${card(sequel)}],
        "recommendations":[${card(sequel)},${card(third)},${card(work)}],
        "personalizedRecommendations":true,"status":"Completed","completion":{"finished":true,"expectedEpisodes":2},
        "episodes":[{"id":"en1:21087:30276:1"},{"id":"en1:21087:30276:2","alternateId":"en2:21087:30276:2"}]}}"""

    private val home get() = """{"ok":true,"recommendations":[${card(sequel)},${card(third)}]}"""

    private class Storage(private val signedIn: Boolean) : AulamaAuthStorage {
        override fun loadSession() = if (!signedIn) null else AuthSession("test-a", "Bearer", Long.MAX_VALUE,
            AulamaAccount("A", "free", "a@example.test"))
        override fun saveSession(session: AuthSession) = Unit
        override fun clearSession() = Unit
        override fun stableDeviceId() = "test-device"
    }

    private fun repository(signedIn: Boolean, response: (Request) -> Pair<Int, String>): AulamaAuthRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val (status, body) = response(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status)
                .message("fixture").body(body.toResponseBody()).build()
        }.build()
        return AulamaAuthRepository(client, Storage(signedIn))
    }

    @Test fun guestUsesOnlyPublicEnglishPicksAndPublicRelatedWithoutAnAccountOrTrial() = runBlocking {
        val requests = mutableListOf<Request>()
        val repo = repository(false) { request ->
            requests.add(request)
            200 to if (request.url.encodedPath.endsWith("recommendations")) home else detail()
        }
        assertEquals(listOf(sequel, third), repo.fetchEnglishRecommendations()!!.map { it.id })
        val result = repo.fetchEnglishRelated(work)!!
        assertEquals(listOf(sequel), result.related.map { it.id })
        assertTrue(result.recommendations.isEmpty())
        assertFalse(result.personalizedRecommendations)
        assertNull(repo.fetchEnglishRelated(work, "en1:21087:30276:2"))
        assertEquals(listOf("/anime/api/en/recommendations", "/anime/api/en/detail/$work"),
            requests.map { it.url.encodedPath })
        assertEquals("related", requests.last().url.queryParameter("sections"))
        assertTrue(requests.all { it.method == "GET" && it.url.host == "aulama.org" &&
            it.header("Authorization") == null && it.header("X-Aulama-TV-Trial") == null })
    }

    @Test fun signedInFinaleUsesFullDetailAndKeepsRelatedAheadOfPersonalPicks() = runBlocking {
        val requests = mutableListOf<Request>()
        val repo = repository(true) { request ->
            requests.add(request)
            200 to if (request.url.encodedPath.endsWith("recommendations")) home else detail()
        }
        val row = repo.fetchEnglishRecommendations()!!.first()
        assertEquals("https://example.org/97668.jpg", row.imageUrl)
        assertEquals(EnglishSource.ID, row.sourceId)
        assertEquals("8.5", row.rating)
        val result = repo.fetchEnglishRelated(work, "en2:21087:30276:2")!!
        assertEquals(listOf(sequel), result.related.map { it.id })
        assertEquals(listOf(third), result.recommendations.map { it.id })
        assertTrue(result.personalizedRecommendations)
        assertTrue(result.completion.finished)
        assertEquals(2, result.completion.expectedEpisodes)
        assertNull(requests.last().url.query)
        assertEquals("/anime/api/en/detail/$work", requests.last().url.encodedPath)
        assertTrue(requests.all { it.header("Authorization") == "Bearer test-a" })
    }

    @Test fun discardLatePicksWhenTheViewerChanges() = runBlocking {
        lateinit var repo: AulamaAuthRepository
        repo = repository(true) { request ->
            if (request.header("Authorization") == "Bearer test-a") {
                repo.authorize(DeviceTokenPollResult.Authorized("test-b", "Bearer", 3600,
                    AulamaAccount("B", "free", "b@example.test")), System.currentTimeMillis())
                200 to home
            } else 200 to """{"ok":true,"recommendations":[${card(third)}]}"""
        }
        assertNull(repo.fetchEnglishRecommendations())
        assertEquals(listOf(third), repo.fetchEnglishRecommendations()!!.map { it.id })
    }

    @Test fun rejectsUnplayableMixedWrongSeasonAndMalformedCardsWithoutLosingValidRows() {
        val body = """{"ok":true,"recommendations":[null,{"id":"cw:195","title":"Wrong language"},
            ${card(work, """{"en1":0,"cycani":12}""")},${card(work).replace("\"malId\":30276", "\"malId\":34134")},
            ${card(work).replace("\"title\":", "\"hidden\":true,\"title\":")},
            ${card(work).replace("\"title\":", "\"catalogOnly\":true,\"title\":")},
            ${card(work, """{"en2":1}""").replace(work, "en:10:20")},
            ${card(third, """{"en2":1}""")},${card(sequel)},${card(third)}]}"""
        assertEquals(listOf(third, sequel), EnglishRecommendationParser.home(body)!!.map { it.id })
        assertTrue(EnglishRecommendationParser.home("""{"ok":true,"recommendations":[]}""")!!.isEmpty())
        assertNull(EnglishRecommendationParser.home("""{"ok":false,"recommendations":[]}"""))
        assertNull(EnglishRecommendationParser.home("unavailable"))
    }

    @Test fun incompleteSeasonsWrongIdentitiesAndShortLinesCannotOpenTheFinale() {
        val last = "en1:21087:30276:2"
        fun parse(body: String, id: String = last) = EnglishRecommendationParser.detail(body, work, id)
        assertNotNull(parse(detail()))
        assertNull(parse(detail(), "en1:21087:30276:1"))
        assertNull(parse(detail().replace("\"finished\":true", "\"finished\":false")))
        assertNull(parse(detail().replace("\"expectedEpisodes\":2", "\"expectedEpisodes\":3")))
        assertNull(parse(detail().replace("\"relatedReady\":true", "\"relatedReady\":false")))
        assertNull(parse(detail().replaceFirst(card(work).dropLast(1), card(sequel).dropLast(1))))
        assertNull(EnglishRecommendationParser.detail(detail(), sequel, null))
    }

    @Test fun invalidIdsNeverLeaveTheDeviceAndNetworkFailuresDoNotEndTheSession() = runBlocking {
        var calls = 0
        val repo = repository(true) {
            when (++calls) {
                1 -> 503 to "temporarily unavailable"
                2 -> 200 to "{"
                else -> throw IOException("offline")
            }
        }
        assertNull(repo.fetchEnglishRelated("cw:195"))
        assertNull(repo.fetchEnglishRelated(work, "en1:97668:34134:2"))
        assertEquals(0, calls)
        assertNull(repo.fetchEnglishRecommendations())
        assertNull(repo.fetchEnglishRelated(work))
        assertNull(repo.fetchEnglishRecommendations())
        assertEquals(3, calls)
        assertNotNull(repo.session.value)
    }
}
