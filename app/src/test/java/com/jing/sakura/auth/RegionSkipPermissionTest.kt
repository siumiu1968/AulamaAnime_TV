package com.jing.sakura.auth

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
    fun regionProbeNeverUsesAnAccountExemption() = runBlocking {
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
}
