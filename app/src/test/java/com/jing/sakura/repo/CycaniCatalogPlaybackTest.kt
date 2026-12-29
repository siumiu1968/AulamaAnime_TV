package com.jing.sakura.repo

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.auth.AulamaAccount
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.AulamaAuthStorage
import com.jing.sakura.auth.AuthSession
import com.jing.sakura.data.NamedValue
import com.jing.sakura.data.Resource
import com.jing.sakura.home.CategoryViewModel
import com.jing.sakura.home.previewEpisode
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.Dispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.TimeUnit

class CycaniCatalogPlaybackTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var source: CycaniSource

    @Before
    fun setUp() {
        server = MockWebServer()
        // Keep a cancelled request from redirecting the next read to a different localhost address.
        server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
        client = OkHttpClient.Builder()
            .callTimeout(5, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val original = chain.request()
                val localUrl = server.url("/").newBuilder()
                    .host("127.0.0.1")
                    .encodedPath(original.url.encodedPath)
                    .encodedQuery(original.url.encodedQuery)
                    .build()
                chain.proceed(original.newBuilder().url(localUrl).build())
            }
            .build()
        val repository = AulamaAuthRepository(client, SignedInStorage())
        source = CycaniSource(client, repository)
    }

    @After
    fun tearDown() {
        server.shutdown()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    @Test
    fun discoverShowsOnlySelectableGenres() = runBlocking {
        enqueue("""{"categories":[{"id":"20","name":"TV","classes":[
            {"value":"分类资源不代表全部资源"},{"value":"原創"},{"value":" 分類資源不代表全部資源 "},
            {"value":"原創"},{"value":"奇幻"}]}]}""")
        val genres = source.getVideoCategories().single { it.key == "class" } as VideoCategoryGroup.DynamicCategoryGroup
        val values = genres.categoriesProvider(emptyList()).categories.map { it.value }
        assertEquals(listOf("", "原創", "奇幻"), values)
    }

    @Test
    fun slowFiltersAllowDiscoveryToOpenAndDoNotReplaceRealFilters() = runBlocking {
        enqueue("""{"total":1,"items":[{"id":"cw:1","title":"首集"}]}""")
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBodyDelay(300, TimeUnit.MILLISECONDS)
            .setBody("""{"categories":[{"id":"20","name":"TV"},{"id":"21","name":"劇場",
            "classes":[{"value":"青春"}],"years":[{"value":"2027"}]}]}"""))
        val repo = WebPageRepository(client, AulamaAuthRepository(client, SignedInStorage()))
        val model = CategoryViewModel(repo, CycaniSource.SOURCE_ID)
        val groups = withTimeout(2_000) { model.categories.first { it.isSuccess() }.getOrNull()!! }
        assertEquals(0, server.requestCount)
        val types = groups.first().group
        assertEquals(listOf("20", "21"), types.categories.map { it.value })
        val page = repo.queryByCategory(listOf(NamedValue("type_id", "20")), 1, CycaniSource.SOURCE_ID)
        assertEquals("cw:1", page.animeList.single().id)
        assertEquals("/anime/api/list", takeRequest().requestUrl?.encodedPath)
        model.refreshMissingFilters()
        assertEquals("/anime/api/categories", takeRequest().requestUrl?.encodedPath)
        val refresh = async { model.refreshMissingFilters() }
        kotlinx.coroutines.yield()
        model.onUserSelect("type_id", "21")
        model.refreshMissingFilters()
        refresh.await()
        val restored = model.categories.value.getOrNull()!!.associate { it.group.key to it.group.categories.map { c -> c.value } }
        assertEquals(listOf("", "青春"), restored["class"])
        assertEquals(listOf("", "2027"), restored["year"])
        assertEquals("21", model.userSelectedCategories.value["type_id"])
        assertEquals("20", model.selectedCategories.value["type_id"])
        model.refreshMissingFilters()
        assertEquals(3, server.requestCount)
    }

    @Test
    fun currentTitleLoadsCoreWithoutWaitingForSlowEnrichment() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.requestUrl?.queryParameter("stage") == "core") {
                    MockResponse().setHeader("Content-Type", "application/json").setBody(currentDetail())
                } else {
                    MockResponse().setHeadersDelay(1, TimeUnit.SECONDS).setBody("{}")
                }
        }
        val fastClient = client.newBuilder().readTimeout(300, TimeUnit.MILLISECONDS).build()
        val repository = AulamaAuthRepository(fastClient, SignedInStorage())
        val detail = CycaniSource(fastClient, repository).fetchDetailPage("cw:3939")
        assertEquals("cw:3939", detail.animeId)
        assertEquals(3, detail.playLists.first().episodeList.size)
        assertEquals("core", takeRequest().requestUrl?.queryParameter("stage"))
    }

    @Test
    fun announcedDetailsKeepMetadataButNeverOpenPlaceholderBackupEpisodes() = runBlocking {
        val announcement = """{"ok":true,"item":{"id":"cw:4039","title":"拉麵赤貓 第二季",
            "year":"2027","summary":"拉麵店的故事。","poster":"https://img.example/cats.jpg",
            "status":"即將放送","completion":{"sourceStatus":"即将放送","finished":false,"expectedEpisodes":12},
            "catalogOnly":true,"episodes":[],"playLists":[],"providerEpisodeCounts":{"cycani":0},
            "related":[{"id":"cw:11","title":"拉麵赤貓"},{"id":"cw:12","title":"不公開","hidden":true},
                {"id":"cw:13","title":"未上架","catalogOnly":true},{"id":"en:1:2","title":"Other catalogue"}]}}"""
        enqueue(announcement)
        enqueue(announcement.replace("\"cycani\":0", "\"cycani\":0,\"age\":1")
            .replace("\"episodes\":[]", """ "episodes":[{"id":"age-0","label":"第01集"}]"""))
        repeat(2) {
            val detail = source.fetchDetailPage("cw:4039")
            assertEquals("拉麵赤貓 第二季", detail.animeName)
            assertEquals("拉麵店的故事。", detail.description)
            assertEquals("https://img.example/cats.jpg", detail.imageUrl)
            assertEquals("cw:11", detail.otherAnimeList.single().id)
            assertTrue(detail.upcoming)
            assertEquals(false, detail.seriesFinished)
            assertTrue(detail.playLists.isEmpty())
            assertEquals(null, previewEpisode(detail, null, null))
        }
        enqueue(currentDetail("cw:4039"))
        val released = source.fetchDetailPage("cw:4039")
        assertFalse(released.upcoming)
        assertTrue(released.hasEpisodes)
        assertEquals(3, released.playLists.first().episodeList.size)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun finishedWithoutStreamsIsNotAnAnnouncementAndErrorsStillRequireRetry() = runBlocking {
        val noLines = """{"ok":true,"item":{"id":"cw:11","title":"已完結作品","status":"已完結",
            "completion":{"finished":true,"expectedEpisodes":12},"episodes":[],"providerEpisodeCounts":{"cycani":0}}}"""
        enqueue(noLines)
        val finished = source.fetchDetailPage("cw:11")
        assertTrue(finished.seriesFinished == true)
        assertFalse(finished.upcoming)
        assertFalse(finished.hasEpisodes)
        for (invalid in listOf(noLines.replace("cw:11", "cw:22"), noLines.replace("\"ok\":true", "\"ok\":false"),
            noLines.replace("\"title\":", "\"hidden\":true,\"title\":"),
            """{"ok":true,"item":{"id":"cw:11","title":"缺少分集欄位"}}""", "malformed")) {
            enqueue(invalid)
            assertTrue(runCatching { source.fetchDetailPage("cw:11") }.isFailure)
        }
        repeat(2) { server.enqueue(MockResponse().setResponseCode(503).setBody(noLines)) }
        assertTrue(runCatching { source.fetchDetailPage("cw:11") }.isFailure)
        val beforeRetry = server.requestCount
        server.enqueue(MockResponse().setResponseCode(503).setBody(noLines))
        enqueue(currentDetail("cw:11"))
        assertTrue(source.fetchDetailPage("cw:11").hasEpisodes)
        assertEquals(2, server.requestCount - beforeRetry)
    }

    @Test
    fun newTitleDetailPlaysItsExactSectionWithoutLegacyLookupOrTitleSearch() = runBlocking {
        enqueue(currentDetail())
        enqueue("""{"ok":true,"url":"https://media.example/goblin-01.mp4"}""")

        val detail = source.fetchDetailPage("cw:3939")

        assertEquals("cw:3939", detail.animeId)
        assertEquals(0, detail.defaultPlayListIndex)
        val main = detail.playLists.first()
        assertEquals("cyc線路", main.name)
        assertTrue(main.defaultPlayList)
        assertEquals(listOf("第01集", "第02集", "第03集"), main.episodeList.map { it.episode })
        val payloads = main.episodeList.map { decodePayload(it.episodeId) }
        assertEquals(listOf("52401", "52479", "52516"), payloads.map { it.get("ws").asString })
        assertTrue(payloads.all { it.get("s").asString == "CYC_Main" })
        assertTrue(payloads.all { it.get("u").asString.isEmpty() })
        assertTrue(payloads.all { it.get("wt").asString.isEmpty() })
        assertEquals(1, server.requestCount)

        val backup = detail.playLists[1]
        assertFalse(backup.defaultPlayList)
        assertEquals(5, backup.episodeList.size)
        val backupPayload = decodePayload(backup.episodeList.last().episodeId)
        assertEquals("girigiri_cht", backupPayload.get("xp").asString)
        assertEquals("cw:3939", backupPayload.get("xa").asString)
        assertEquals(4, backupPayload.get("xi").asInt)

        val result = source.fetchVideoUrl("cw:3939", main.episodeList.first().episodeId)

        assertTrue(result is Resource.Success)
        val video = checkNotNull(result.getOrNull())
        assertEquals("https://media.example/goblin-01.mp4", video.url)
        assertEquals("https://www.cycani.org/", video.headers["Referer"])
        assertEquals("https://www.cycani.org", video.headers["Origin"])
        assertCatalogAndSectionRequests("cw:3939", "52401")
    }

    @Test
    fun newTitleHlsPlaybackUsesTheManifestBridgeForTheSelectedSection() = runBlocking {
        enqueue(currentDetail())
        enqueue(
            """{"ok":true,"data":{"url":"https://media.example/signed/episode.mp3?token=opaque","mediaKind":"hls"}}"""
        )

        val detail = source.fetchDetailPage("cw:3939")
        val result = source.fetchVideoUrl("cw:3939", detail.playLists.first().episodeList[2].episodeId)

        assertTrue(result is Resource.Success)
        assertEquals(
            "https://aulama.org/anime/api/cycani/sections/52516/manifest.m3u8",
            checkNotNull(result.getOrNull()).url
        )
        assertCatalogAndSectionRequests("cw:3939", "52516")
    }

    @Test
    fun futureCatalogNamespacesUseTheWebsiteDetailAndExactSectionPlayback() = runBlocking {
        val id = "next:season-A-2027"
        enqueue(currentDetail(id))
        enqueue("""{"url":"https://media.example/future-01.mp4"}""")

        val detail = source.fetchDetailPage(id)
        val result = source.fetchVideoUrl(id, detail.playLists.first().episodeList.first().episodeId)

        assertTrue(result is Resource.Success)
        assertEquals(id, detail.animeId)
        assertEquals("https://media.example/future-01.mp4", checkNotNull(result.getOrNull()).url)
        assertCatalogAndSectionRequests(id, "52401")
    }

    @Test
    fun savedLegacyBase64PayloadsStillPlayWithoutNetworkRequests() = runBlocking {
        val legacyJson = """{"u":"https://media.example/legacy-01.mp4","p":false}"""
        val legacyPayload = "cycapi:" + Base64.getMimeEncoder(20, byteArrayOf(10))
            .encodeToString(legacyJson.toByteArray(Charsets.UTF_8))

        val result = source.fetchVideoUrl("12781", legacyPayload)

        assertTrue(result is Resource.Success)
        assertEquals("https://media.example/legacy-01.mp4", checkNotNull(result.getOrNull()).url)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun xifanLineResolvesFallbackUrlsAndDetailRevisionUsesCanonicalEndpoint() = runBlocking {
        val repository = AulamaAuthRepository(client, SignedInStorage())
        val localSource = CycaniSource(client, repository)
        enqueue(
            """{"ok":true,"item":{
              "id":"cw:3958","title":"測試新番","year":"2026","summary":"簡介","poster":"https://img.example/a.jpg",
              "episodes":[{"id":"1","webVideoId":"3958","webSectionId":"1","webSourceCode":"cychub","label":"第01集","sourceLine":"CYC_Main"}],
              "playLists":[{"code":"cychub","name":"CYC_Main","count":1},{"code":"xifan","name":"xf線路","count":2}],
              "providerEpisodeCounts":{"cycani":1,"girigiri_cht":1,"xifan":2}
            }}"""
        )
        enqueue(
            """{"ok":true,"provider":"xifan","directUrl":"https://xf1.example/1.mp4","fallbackUrls":["https://xf2.example/1.mp4","https://xf3.example/1.m3u8"]}"""
        )
        enqueue("""{"ok":true,"animeId":"cw:3958","revision":"facts-providers-v1:art-1:rev-2"}""")

        val detail = localSource.fetchDetailPage("cw:3958")
        assertEquals(listOf("cyc線路", "gg線路（繁中）", "xf線路"), detail.playLists.map { it.name })
        val xifanVideo = checkNotNull(localSource.fetchVideoUrl("cw:3958", detail.playLists[2].episodeList[1].episodeId).getOrNull())
        assertEquals("https://xf1.example/1.mp4", xifanVideo.url)
        assertEquals(listOf("https://xf2.example/1.mp4", "https://xf3.example/1.m3u8"), xifanVideo.fallbackUrls)
        assertFalse(xifanVideo.headers.containsKey("Referer"))
        assertEquals("facts-providers-v1:art-1:rev-2", repository.fetchDetailRevision("cw:3958"))

        takeRequest()
        val providerRequest = takeRequest()
        assertEquals("xifan", providerRequest.requestUrl?.queryParameter("provider"))
        assertEquals("1", providerRequest.requestUrl?.queryParameter("episodeIndex"))
        val revRequest = takeRequest()
        assertEquals(listOf("anime", "api", "detail-revision", "cw:3958"), revRequest.requestUrl?.pathSegments)
    }

    @Test
    fun numericRelatedIdUsesBackendCatalogBeforeDeadLegacyEndpoint() = runBlocking {
        enqueue(currentDetail("cw:3124"))
        val detail = source.fetchDetailPage("3552")
        assertEquals("3552", detail.animeId)
        assertEquals("cyc線路", detail.playLists.first().name)
        assertEquals(1, server.requestCount)
        assertEquals(listOf("anime", "api", "detail", "3552"), takeRequest().requestUrl?.pathSegments)
    }

    private fun assertCatalogAndSectionRequests(animeId: String, sectionId: String) {
        assertEquals(2, server.requestCount)
        val detailRequest = takeRequest()
        val playbackRequest = takeRequest()
        assertEquals(listOf("anime", "api", "detail", animeId), detailRequest.requestUrl?.pathSegments)
        assertEquals("core", detailRequest.requestUrl?.queryParameter("stage"))
        assertEquals(
            listOf("anime", "api", "cycani", "sections", sectionId, "play-url"),
            playbackRequest.requestUrl?.pathSegments
        )
        assertEquals("Bearer test-access-token", detailRequest.getHeader("Authorization"))
        assertEquals("Bearer test-access-token", playbackRequest.getHeader("Authorization"))
        assertTrue(listOf(detailRequest, playbackRequest).none {
            it.path.orEmpty().contains("/video/info/") || it.path.orEmpty().contains("/videos/search")
        })
    }

    private fun takeRequest(): RecordedRequest =
        checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)) { "Expected backend request" }

    private fun decodePayload(episodeId: String): JsonObject {
        assertTrue(episodeId.startsWith("cycapi:"))
        val raw = Base64.getDecoder().decode(episodeId.removePrefix("cycapi:"))
        return JsonParser.parseString(String(raw, Charsets.UTF_8)).asJsonObject
    }

    private fun enqueue(body: String) {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
        )
    }

    private fun currentDetail(id: String = "cw:3939"): String = """
        {"ok":true,"item":{
          "id":"$id","title":"轉生哥布林有問題嗎？","year":"2026",
          "summary":"由哥布林掀起的奇幻故事。","poster":"https://img.example/goblin.jpg",
          "episodes":[
            {"id":"52401","webVideoId":"3939","webSectionId":"52401","webSourceCode":"cychub","label":"第01集","sourceLine":"CYC_Main"},
            {"id":"52479","webVideoId":"3939","webSectionId":"52479","webSourceCode":"cychub","label":"第02集","sourceLine":"CYC_Main"},
            {"id":"52516","webVideoId":"3939","webSectionId":"52516","webSourceCode":"cychub","label":"第03集","sourceLine":"CYC_Main"},
            {"id":"provider-only-4","label":"第04集"},
            {"id":"provider-only-5","label":"第05集"}
          ],
          "playLists":[{"code":"cychub","name":"CYC_Main","count":3}],
          "providerEpisodeCounts":{"cycani":3,"girigiri_cht":5}
        }}
    """.trimIndent()

    private class SignedInStorage : AulamaAuthStorage {
        private var session: AuthSession? = AuthSession(
            accessToken = "test-access-token",
            tokenType = "Bearer",
            expiresAtEpochMs = Long.MAX_VALUE,
            account = AulamaAccount("Test viewer", "user")
        )

        override fun loadSession(): AuthSession? = session

        override fun saveSession(session: AuthSession) {
            this.session = session
        }

        override fun clearSession() {
            session = null
        }

        override fun stableDeviceId(): String = "test-tv-device"
    }
}
