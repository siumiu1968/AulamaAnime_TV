package com.jing.sakura.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class RegionSkipPermissionTest {
    private class Storage : AulamaAuthStorage {
        var current: AuthSession? = AuthSession(
            "test-token", "Bearer", Long.MAX_VALUE, AulamaAccount("Test", "super_admin")
        )
        override fun loadSession() = current
        override fun saveSession(session: AuthSession) { current = session }
        override fun clearSession() { current = null }
        override fun stableDeviceId() = "test-device"
    }

    private fun client(server: MockWebServer) = OkHttpClient.Builder()
        .callTimeout(3, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            val local = server.url("/").newBuilder()
                .encodedPath(request.url.encodedPath).encodedQuery(request.url.encodedQuery).build()
            chain.proceed(request.newBuilder().url(local).build())
        }.build()

    @Test
    fun initialProbeAndOrdinaryRetryRemainAnonymousEvenForCachedSuperAdmin() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val repository = AulamaAuthRepository(client(server), Storage())
            for (country in listOf("JP", "US")) {
                server.enqueue(MockResponse().setResponseCode(403).setHeader(REGION_BLOCK_HEADER, "1")
                    .setHeader(REGION_COUNTRY_HEADER, country))
                assertEquals(RegionAccessProbeResult.Blocked, repository.probeRegionAccess())
                assertEquals(country, repository.regionBlock.value?.countryCode)
                val probe = server.takeRequest()
                assertEquals("/anime/api/region-probe", probe.path)
                assertEquals(null, probe.getHeader("Authorization"))
            }
            server.enqueue(MockResponse().setResponseCode(503))
            assertEquals(RegionAccessProbeResult.Unavailable, repository.probeRegionAccess())
            assertEquals("US", repository.regionBlock.value?.countryCode)
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
            assertEquals(RegionAccessProbeResult.Allowed, repository.probeRegionAccess())
            assertEquals(null, repository.regionBlock.value)
            assertEquals(4, server.requestCount)
        }
    }

    private fun denied() = MockResponse().setResponseCode(403).setHeader(REGION_BLOCK_HEADER, "1")
        .setHeader(REGION_COUNTRY_HEADER, "JP")

    private fun permission() = MockResponse().setBody("""{"can_skip":true}""")

    @Test
    fun onlyAnExplicitVerifiedSkipAllowsAuthenticatedProbesUntilLogout() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val auth = AulamaAuthRepository(client(server), Storage())
            server.enqueue(denied())
            assertEquals(RegionAccessProbeResult.Blocked, auth.probeRegionAccess())
            assertEquals(null, server.takeRequest().getHeader("Authorization"))
            server.enqueue(permission())
            assertTrue(auth.canSkipRegion())
            assertEquals("JP", auth.regionBlock.value?.countryCode)
            server.enqueue(permission())
            server.enqueue(MockResponse().setResponseCode(204))
            assertEquals(RegionAccessProbeResult.Allowed, auth.skipRegionRestriction())
            assertEquals(null, auth.regionBlock.value)
            repeat(2) {
                val status = server.takeRequest()
                assertEquals("/hermes-auth/anime-region/status", status.path)
                assertEquals("Bearer test-token", status.getHeader("Authorization"))
            }
            server.enqueue(MockResponse().setResponseCode(204))
            assertEquals(RegionAccessProbeResult.Allowed, auth.probeRegionAccess())
            val artwork = auth.englishArtworkRequest()
            assertEquals("https://aulama.org/anime/tv/artwork/v1.json", artwork.url.toString())
            assertEquals("Bearer test-token", artwork.header("Authorization"))
            repeat(2) {
                val probe = server.takeRequest()
                assertEquals("/anime/api/region-probe", probe.path)
                assertEquals("Bearer test-token", probe.getHeader("Authorization"))
            }
            auth.clearSession()
            assertEquals(null, auth.englishArtworkRequest().header("Authorization"))
            server.enqueue(denied())
            assertEquals(RegionAccessProbeResult.Blocked, auth.probeRegionAccess())
            assertEquals(null, server.takeRequest().getHeader("Authorization"))
            assertFalse(auth.canSkipRegion())
            assertEquals(RegionAccessProbeResult.Blocked, auth.skipRegionRestriction())
            assertEquals(6, server.requestCount)
        }
    }

    @Test
    fun unverifiedPermissionAndRevocationLeaveTheNoticeInPlace() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val auth = AulamaAuthRepository(client(server), Storage())
            server.enqueue(denied())
            auth.probeRegionAccess()
            server.enqueue(permission())
            assertTrue(auth.canSkipRegion())
            server.enqueue(MockResponse().setBody("""{"can_skip":false}"""))
            assertEquals(RegionAccessProbeResult.Blocked, auth.skipRegionRestriction())
            for (reply in listOf(MockResponse().setResponseCode(503), MockResponse().setBody("html"),
                MockResponse().setBody("""{"can_skip":"true"}"""), MockResponse().setResponseCode(401))) {
                server.enqueue(reply)
                assertFalse(auth.canSkipRegion())
            }
            assertEquals(7, server.requestCount)
            server.enqueue(permission())
            server.enqueue(denied())
            assertEquals(RegionAccessProbeResult.Blocked, auth.skipRegionRestriction())
            assertEquals("JP", auth.regionBlock.value?.countryCode)
            server.enqueue(denied())
            auth.probeRegionAccess()
            repeat(9) { server.takeRequest() }
            assertEquals(null, server.takeRequest().getHeader("Authorization"))
        }
    }

    @Test
    fun logoutDuringFinalProbeDiscardsLateSuccess() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val auth = AulamaAuthRepository(client(server), Storage())
            server.enqueue(denied())
            auth.probeRegionAccess()
            server.enqueue(permission())
            server.enqueue(MockResponse().setBody("""{"ok":true}""").setBodyDelay(350, TimeUnit.MILLISECONDS))
            val attempt = async(Dispatchers.IO) { auth.skipRegionRestriction() }
            repeat(3) { checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
            auth.clearSession()
            assertEquals(RegionAccessProbeResult.Blocked, attempt.await())
            assertEquals("JP", auth.regionBlock.value?.countryCode)
        }
    }
}
