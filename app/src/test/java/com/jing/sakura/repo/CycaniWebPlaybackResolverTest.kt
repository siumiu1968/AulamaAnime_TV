package com.jing.sakura.repo

import com.jing.sakura.auth.CycaniPlaybackUrl
import com.jing.sakura.auth.RecommendationParser
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CycaniWebPlaybackResolverTest {
    private lateinit var server: MockWebServer
    private lateinit var resolver: CycaniWebPlaybackResolver

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        resolver = CycaniWebPlaybackResolver(
            client = OkHttpClient(),
            apiBaseUrl = server.url("/api/").toString(),
            authenticatedPlayUrlResolver = { error("Playback is not expected in this test") }
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun detailLoadsWebSectionsAndKeepsTheirIdsForDeferredPlayback() = runBlocking {
        enqueue(
            """{"code":0,"msg":"","data":{"list":[{"video_id":3871,"title":"测试动画","year":2026}],"pager":{"page":1,"page_size":20,"total":1}}}"""
        )
        enqueue(
            """{"code":0,"msg":"","data":{"id":3871,"title":"测试动画","description":"简介","cover_url":"https://img.example/cover.jpg","year":2026,"state":"TV","area":"日本","actor":[],"director":[],"writer":"","play_from":[{"code":"cychub","title":"CYC_Main"}]}}"""
        )
        enqueue(
            """{"code":0,"msg":"","data":{"list":[{"id":51500,"title":"第01集"}],"pager":{"page":1,"page_size":100,"total":1}}}"""
        )

        val detail = resolver.fetchDetail(CycaniWebTitleRequest("測試動畫", "2026"))

        assertEquals("测试动画", detail.title)
        assertEquals("51500", detail.playLists.single().sections.single().id)
        val searchRequest = server.takeRequest()
        assertTrue(searchRequest.path.orEmpty().startsWith("/api/videos/search?"))
        assertEquals("cyc_android", searchRequest.getHeader("X-App-Name"))
        assertEquals("/api/videos/3871", server.takeRequest().path)
        val sectionsRequest = server.takeRequest()
        assertTrue(sectionsRequest.path.orEmpty().startsWith("/api/videos/3871/sections?"))
        assertEquals("cyc_android", sectionsRequest.getHeader("X-App-Name"))
    }

    @Test
    fun playUrlIsResolvedThroughAuthenticatedBackendOnlyWhenPlaybackStarts() = runBlocking {
        var resolvedSectionId = ""
        resolver = CycaniWebPlaybackResolver(
            client = OkHttpClient(),
            apiBaseUrl = server.url("/api/").toString(),
            authenticatedPlayUrlResolver = { sectionId ->
                resolvedSectionId = sectionId
                CycaniPlaybackUrl("https://media.example/episode-1.m3u8")
            }
        )

        val url = resolver.resolveSection("51500")

        assertEquals("https://media.example/episode-1.m3u8", url)
        assertEquals("51500", resolvedSectionId)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun vhubHlsUsesTheManifestBridgeForTheSameSection() = runBlocking {
        var bridgedSectionId = ""
        resolver = CycaniWebPlaybackResolver(
            client = OkHttpClient(),
            apiBaseUrl = server.url("/api/").toString(),
            authenticatedPlayUrlResolver = {
                CycaniPlaybackUrl("https://vhub.babel.gold/hls/episode-19/index.m3u8?token=signed")
            },
            manifestBridgeUrlResolver = { sectionId ->
                bridgedSectionId = sectionId
                "https://aulama.org/anime/api/cycani/sections/$sectionId/manifest.m3u8"
            }
        )

        val url = resolver.resolveSection("51796")

        assertEquals("51796", bridgedSectionId)
        assertEquals(
            "https://aulama.org/anime/api/cycani/sections/51796/manifest.m3u8",
            url
        )
    }

    @Test
    fun nonVhubMediaRemainsDirect() = runBlocking {
        resolver = CycaniWebPlaybackResolver(
            client = OkHttpClient(),
            apiBaseUrl = server.url("/api/").toString(),
            authenticatedPlayUrlResolver = {
                CycaniPlaybackUrl("https://media.example/episode-19.m3u8?token=signed")
            },
            manifestBridgeUrlResolver = {
                "https://aulama.org/anime/api/cycani/sections/$it/manifest.m3u8"
            }
        )

        assertEquals(
            "https://media.example/episode-19.m3u8?token=signed",
            resolver.resolveSection("51796")
        )
    }

    @Test
    fun backendHlsKindUsesManifestBridgeEvenWhenUrlSuffixIsOpaque() = runBlocking {
        resolver = CycaniWebPlaybackResolver(
            client = OkHttpClient(),
            apiBaseUrl = server.url("/api/").toString(),
            authenticatedPlayUrlResolver = {
                CycaniPlaybackUrl(
                    url = "https://media.example/signed/episode.mp3?token=opaque",
                    mediaKind = "hls"
                )
            },
            manifestBridgeUrlResolver = {
                "https://aulama.org/anime/api/cycani/sections/$it/manifest.m3u8"
            }
        )

        assertEquals(
            "https://aulama.org/anime/api/cycani/sections/51796/manifest.m3u8",
            resolver.resolveSection("51796")
        )
    }

    @Test fun searchKeepsEditorialArtAndStillRefreshesOrdinaryPosters() = runBlocking {
        val cover = "https://aulama.org/anime/api/image?artwork=${"c".repeat(64)}.webp"
        val page = RecommendationParser.parseSearchPage("""{"items":[
          {"id":"1","title":"動畫甲","year":"2026","poster":"$cover","pic":"old"},
          {"id":"2","title":"動畫乙","year":"2026","poster":"old"}
        ]}""", 1)
        val items = page.animeList
        assertEquals(cover, resolver.refreshArtwork(items.take(1)).single().imageUrl)
        assertEquals(0, server.requestCount)
        enqueue("""{"code":0,"data":{"list":[
          {"id":"11","title":"動畫甲","year":"2026","cover_url":"provider-1"},
          {"id":"12","title":"動畫乙","year":"2026","cover_url":"provider-2"}
        ]}}""")
        assertEquals(listOf(cover, "provider-2"), resolver.refreshArtwork(items).map { it.imageUrl })
        assertEquals(1, server.requestCount)
    }

    private fun enqueue(body: String) {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
        )
    }
}
