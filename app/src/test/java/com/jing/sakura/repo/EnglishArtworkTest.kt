package com.jing.sakura.repo

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EnglishArtworkTest {
    @get:Rule val cache = TemporaryFolder()
    private val server = MockWebServer()
    private val url = server.url("/artwork/v1.json").toString()
    private val first = "https://img1.cycapp.org/pic/cover/l/af/db/111_A.jpg"
    private val second = "https://img2.cycimg.me/pic/cover/l/af/db/111_B.jpg"
    private val client = OkHttpClient()
    private val artwork = EnglishArtwork(url, client)
    private fun data(image: String) = """{"version":1,"posters":[[11,22,2026,"$image"]]}"""
    private fun load(image: String) {
        server.enqueue(MockResponse().setHeader("ETag", "\"rev1\"").setBody(data(image)))
    }

    @After fun close() = server.shutdown()

    @Test fun learnsNewSeasonAndCoverWithoutAppUpdate() {
        assertEquals("bundled", artwork.cover(11, 22, "2026", "bundled"))
        load(first)
        artwork.refresh(cache.root, 1)
        assertEquals(first, artwork.cover(11, 22, "2026", null))
        assertNull(artwork.cover(11, 22, "2025", null))
        assertNull(artwork.cover(11, 99, "2026", "old"))
        artwork.refresh(cache.root, 500)
        assertEquals(1, server.requestCount)
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(304))
        artwork.refresh(cache.root, 910000)
        assertEquals("\"rev1\"", server.takeRequest().getHeader("If-None-Match"))
        assertEquals(first, artwork.cover(11, 22, "2026", null))
        load(second)
        artwork.refresh(cache.root, 1820000)
        assertEquals(second, artwork.cover(11, 22, "2026", null))
    }

    @Test fun matchesEnglishNamesAndSeasonNumbersWithoutDroppingOtherSeasons() {
        val payload = data(first).dropLast(1) +
            ""","aliases":[["Medalist Season 2","金牌得主 第二季"],["Medalist","金牌得主"]]}"""
        server.enqueue(MockResponse().setBody(payload))
        artwork.refresh(cache.root, 1)
        assertEquals(listOf("金牌得主 第二季"), artwork.searchTitles("medalist: SEASON 2"))
        assertEquals(listOf("金牌得主", "金牌得主 第二季"), artwork.searchTitles("Medalist"))
        assertTrue(artwork.searchTitles("Medalist Season 3").isEmpty())
        assertTrue(artwork.searchTitles("M").isEmpty())
    }

    @Test fun rejectedResponsesNeverReplaceLastGoodCopy() {
        load(first)
        artwork.refresh(cache.root, 1)
        for (payload in listOf("<html>", data("https://bad.example/image"), data(first).dropLast(2),
            """{"version":1,"posters":[]}""", data(second).replace("2026", "2025").replace("\"version\":1", "\"version\":3"))) {
            server.enqueue(MockResponse().setBody(payload))
            val restarted = EnglishArtwork(url, client)
            restarted.refresh(cache.root)
            assertEquals(first, restarted.cover(11, 22, "2026", null))
        }
        server.enqueue(MockResponse().setResponseCode(503))
        val offline = EnglishArtwork(url, client)
        offline.refresh(cache.root)
        assertEquals(first, offline.cover(11, 22, "2026", null))
    }

    @Test fun missingCacheFallsBackToBundledArtAndRetriesSooner() {
        server.enqueue(MockResponse().setResponseCode(403))
        artwork.refresh(cache.root, 1)
        assertEquals(first, artwork.cover(11, 22, "2026", first))
        load(second)
        artwork.refresh(cache.root, 121000)
        assertEquals(second, artwork.cover(11, 22, "2026", first))
    }
}
