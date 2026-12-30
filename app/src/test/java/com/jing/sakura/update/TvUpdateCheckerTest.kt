package com.jing.sakura.update

import com.jing.sakura.compose.common.TvLanguage
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class TvUpdateCheckerTest {
    private val server = MockWebServer()

    @Before
    fun setUp() {
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun parsesPublishedManifestAndResolvesRelativeApkUrl() {
        server.enqueue(jsonResponse(aulamaManifest(version = "3.0.5", versionCode = 1026)))

        val result = checker().checkForUpdateDetailed()

        assertTrue(result is TvUpdateCheckResult.Available)
        val update = (result as TvUpdateCheckResult.Available).update
        assertEquals("3.0.5", update.version)
        assertEquals(1026, update.versionCode)
        assertEquals(server.url("/anime/downloads/aulama-anime-tv.apk").toString(), update.downloadUrl)
        assertEquals(TEST_SHA256, update.sha256)
        assertEquals("primary notes", update.notes)
        assertEquals("/primary", server.takeRequest().path)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun prefersLocalizedNotesAndFallsBackToTheOriginalManifest() {
        val body = aulamaManifest("4.0.1", 1052).replace("\"notes\":", """
            "notesI18n": {"yue-HK":"睇片","zh-Hant":"觀看","zh-Hans":"观看","en":"Watch","unused":"extra"},
            "notes":
        """)
        server.enqueue(jsonResponse(body))
        val update = (checker().checkForUpdateDetailed() as TvUpdateCheckResult.Available).update
        assertEquals(4, update.localizedNotes.size)
        assertEquals("Watch", update.notesFor(TvLanguage.English))
        assertEquals("睇片", update.notesFor(TvLanguage.Cantonese))
        assertEquals("觀看", update.notesFor(TvLanguage.Traditional))
        assertEquals("观看", update.notesFor(TvLanguage.Simplified))
        val partial = update.copy(localizedNotes = mapOf("zh-Hant" to "觀看"))
        assertEquals("primary notes", partial.notesFor(TvLanguage.Cantonese))
        assertEquals("觀看", partial.copy(notes = "").notesFor(TvLanguage.Simplified))
    }

    @Test
    fun legacyManifestUsesThePrimaryDownloadAndHash() {
        val liteHash = "1".repeat(64)
        val body = aulamaManifest("4.0.1", 1052).replace("\"notes\":",
            """ "lite": {"apk":"/v4-lite.apk","sha256":"$liteHash"}, "notes": """)
        server.enqueue(jsonResponse(body))
        val result = checker().checkForUpdateDetailed() as TvUpdateCheckResult.Available
        assertEquals(server.url("/anime/downloads/aulama-anime-tv.apk").toString(), result.update.downloadUrl)
        assertEquals(TEST_SHA256, result.update.sha256)
    }

    @Test
    fun selectsUniversalFromMixedReleasesOnEverySupportedCpu() {
        val release = githubRelease("4.0.1").replace("v4.0.1.apk", "v4.0.1-universal.apk")
        val withLite = release.replace("\"assets\": [", """
            "assets": [{
                "name":"aulama-anime-v4.0.1-lite.apk",
                "browser_download_url":"${server.url("/v4-lite.apk")}",
                "digest":"sha256:$TEST_SHA256"
            },
        """)
        for (abi in listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")) {
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(jsonResponse(withLite))
            val result = checker(abis = listOf(abi)).checkForUpdateDetailed() as TvUpdateCheckResult.Available
            assertTrue(result.update.downloadUrl.endsWith("-universal.apk"))
        }
    }

    @Test
    fun refusesRetiredBuildEvenWhenItIsTheOnlyDownload() {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(jsonResponse(githubRelease("4.0.1").replace("v4.0.1.apk", "v4.0.1-lite.apk")))
        assertThrows(IOException::class.java) { checker().checkForUpdateDetailed() }
    }

    @Test
    fun usesVersionCodeForPrimaryManifestDecision() {
        server.enqueue(jsonResponse(aulamaManifest(version = "99.0.0", versionCode = 1025)))

        val result = checker().checkForUpdateDetailed()

        assertEquals(TvUpdateCheckResult.UpToDate, result)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun retriesTransientResponseOnlyOnceBeforePrimarySucceeds() {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(jsonResponse(aulamaManifest(version = "3.0.5", versionCode = 1026)))

        val result = checker().checkForUpdateDetailed()

        assertTrue(result is TvUpdateCheckResult.Available)
        assertEquals(2, server.requestCount)
        assertEquals("/primary", server.takeRequest().path)
        assertEquals("/primary", server.takeRequest().path)
    }

    @Test
    fun retriesIOExceptionOnceBeforePrimarySucceeds() {
        var attempts = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                attempts += 1
                if (attempts == 1) throw IOException("temporary connection failure")
                chain.proceed(chain.request())
            }
            .build()
        server.enqueue(jsonResponse(aulamaManifest(version = "3.0.5", versionCode = 1026)))

        val result = checker(client).checkForUpdateDetailed()

        assertTrue(result is TvUpdateCheckResult.Available)
        assertEquals(2, attempts)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun githubFallbackShowsOnlyTheChosenLanguageAndPreservesOldReleaseBodies() {
        fun read(body: String): TvUpdate {
            val release = githubRelease("4.1.0").replace("\"fallback notes\"", com.google.gson.JsonPrimitive(body).toString())
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(jsonResponse(release))
            return (checker().checkForUpdateDetailed() as TvUpdateCheckResult.Available).update
        }
        val notes = read("## English\r\nAdded English.\r\n\r\n## 繁體中文\n更新內容。\n## 廣東話\n更新咗。\n## 简体中文\n更新内容。")
        assertEquals("Added English.", notes.notesFor(TvLanguage.English))
        assertEquals("更新內容。", notes.notesFor(TvLanguage.Traditional))
        assertEquals("更新咗。", notes.notesFor(TvLanguage.Cantonese))
        assertEquals("更新内容。", notes.notesFor(TvLanguage.Simplified))
        val old = "## 更新內容\n改進播放。"
        assertEquals(old, read(old).notesFor(TvLanguage.English))
    }

    @Test
    fun fallsBackToGithubWithoutRetryingPermanentPrimaryFailure() {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(jsonResponse(githubRelease("3.0.5")))

        val result = checker().checkForUpdateDetailed()

        assertTrue(result is TvUpdateCheckResult.Available)
        val update = (result as TvUpdateCheckResult.Available).update
        assertEquals("3.0.5", update.version)
        assertEquals(null, update.versionCode)
        assertEquals(TEST_SHA256, update.sha256)
        assertEquals(server.url("/github/aulama-anime-tv-v3.0.5.apk").toString(), update.downloadUrl)
        assertEquals(2, server.requestCount)
        assertEquals("/primary", server.takeRequest().path)
        assertEquals("/fallback", server.takeRequest().path)
    }

    @Test
    fun prefersUniversalWhenTheFirstAssetIsForADifferentCpu() {
        val release = githubRelease("3.4.0").replace("v3.4.0.apk", "v3.4.0-universal.apk")
            .replace("\"assets\": [", "\"assets\": [{\"name\":\"tv-arm64.apk\"},")
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(jsonResponse(release))
        val update = (checker().checkForUpdateDetailed() as TvUpdateCheckResult.Available).update
        assertTrue(update.downloadUrl.endsWith("-universal.apk"))
    }

    @Test
    fun usesTheDeviceAbiOrderWhenNoUniversalApkIsAvailable() {
        val release = githubRelease("4.0.1").replace("v4.0.1.apk", "v4.0.1-ARM32.apk")
            .replace("\"assets\": [", "\"assets\": [{\"name\":\"tv-arm64-v8a.apk\"},")
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(jsonResponse(release))
        val result = checker(abis = listOf("armeabi-v7a", "armeabi")).checkForUpdateDetailed()
        assertTrue((result as TvUpdateCheckResult.Available).update.downloadUrl.endsWith("-ARM32.apk"))
    }

    @Test
    fun refusesAnIncompatibleApkEvenWhenItIsTheOnlyAsset() {
        for (suffix in listOf("ARM64", "arm64-v8a", "x86_64")) {
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(jsonResponse(githubRelease("4.0.1").replace("v4.0.1.apk", "v4.0.1-$suffix.apk")))
            assertThrows(IOException::class.java) {
                checker(abis = listOf("armeabi-v7a", "x86")).checkForUpdateDetailed()
            }
        }
    }

    @Test
    fun retriesTransientPrimaryAtMostOnceThenUsesFallback() {
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(jsonResponse(githubRelease("3.0.5")))

        val result = checker().checkForUpdateDetailed()

        assertTrue(result is TvUpdateCheckResult.Available)
        assertEquals(3, server.requestCount)
        assertEquals("/primary", server.takeRequest().path)
        assertEquals("/primary", server.takeRequest().path)
        assertEquals("/fallback", server.takeRequest().path)
    }

    @Test
    fun productionPolicyRejectsCleartextAndUnknownDownloadHosts() {
        assertThrows(IOException::class.java) {
            PRODUCTION_TV_UPDATE_URL_POLICY.requireDownloadUrl("http://aulama.org/anime/app.apk")
        }
        assertThrows(IOException::class.java) {
            PRODUCTION_TV_UPDATE_URL_POLICY.requireDownloadUrl("https://example.com/app.apk")
        }
    }

    @Test
    fun calculatesSha256ForDownloadedContent() {
        val hash = sha256Hex(ByteArrayInputStream("Aulama Anime TV".toByteArray()))

        assertEquals("81022aaa9db54f71fc92df48be572cbe081d2d7521cc92985b04c3952d678abd", hash)
    }

    private fun checker(client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build(),
        abis: List<String> = emptyList()
    ): TvUpdateChecker {
        val localhostPolicy = TvUpdateUrlPolicy(
            updateHosts = setOf("localhost"),
            downloadHosts = setOf("localhost"),
            requireHttps = false
        )
        return TvUpdateChecker(
            client = client,
            primary = TvUpdateEndpoint(server.url("/primary").toString(), TvUpdateSourceFormat.AULAMA_MANIFEST),
            fallback = TvUpdateEndpoint(server.url("/fallback").toString(), TvUpdateSourceFormat.GITHUB_RELEASE),
            currentVersionCode = 1025,
            currentVersionName = "3.0.4",
            userAgent = "Aulama-Anime-TV/Test",
            urlPolicy = localhostPolicy,
            retryDelayMillis = 0L,
            supportedAbis = abis
        )
    }

    private fun aulamaManifest(version: String, versionCode: Int): String = """
        {
          "status": "published",
          "platform": "android-tv",
          "version": "$version",
          "versionCode": $versionCode,
          "apk": "/anime/downloads/aulama-anime-tv.apk",
          "sha256": "$TEST_SHA256",
          "notes": "primary notes"
        }
    """.trimIndent()

    private fun githubRelease(version: String): String = """
        {
          "tag_name": "v$version",
          "draft": false,
          "prerelease": false,
          "body": "fallback notes",
          "assets": [
            {
              "name": "aulama-anime-tv-v$version.apk",
              "browser_download_url": "${server.url("/github/aulama-anime-tv-v$version.apk")}",
              "digest": "sha256:$TEST_SHA256"
            }
          ]
        }
    """.trimIndent()

    private fun jsonResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private companion object {
        const val TEST_SHA256 = "cb62fc760382caaf5341a78e013910e61344da456cee92008ef0dacf7937b97f"
    }
}
