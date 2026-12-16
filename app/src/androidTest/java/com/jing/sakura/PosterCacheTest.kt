package com.jing.sakura

import android.content.Context
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import coil.decode.DataSource
import coil.disk.DiskCache
import coil.request.SuccessResult
import com.jing.sakura.compose.common.posterImageRequest
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class PosterCacheTest {
    @Test fun concurrentSizesAndAnOfflineRestartReuseTheSameFile() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "posters-test-${System.nanoTime()}")
        val usage = context.getSharedPreferences("poster-cache-test", Context.MODE_PRIVATE)
        val disk = DiskCache.Builder().directory(directory).maxSizeBytes(2_000_000).build()
        val small = posterImageRequest(context, "https://lain.bgm.tv/pic/cover/l/55/e2/568244_e64dA.jpg", 60, 90)
        val large = posterImageRequest(context, "https://lain.bgm.tv/pic/cover/l/55/e2/568244_e64dA.jpg", 240, 360)
        val key = checkNotNull(small.diskCacheKey)
        assertEquals(key, large.diskCacheKey)
        assertNotEquals(small.memoryCacheKey, large.memoryCacheKey)
        val bytes = ByteArrayOutputStream().apply {
            val bitmap = Bitmap.createBitmap(240, 360, Bitmap.Config.ARGB_8888)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, this)
            bitmap.recycle()
        }.toByteArray()
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            if (calls.incrementAndGet() != 1) throw java.io.IOException("Unexpected second download")
            val now = System.currentTimeMillis()
            Response.Builder().request(chain.request()).code(200).message("OK")
                // Coil requires a TLS response before reusing an HTTPS entry.
                .handshake(okhttp3.Handshake.get(okhttp3.TlsVersion.TLS_1_3,
                    okhttp3.CipherSuite.TLS_AES_128_GCM_SHA256, emptyList(), emptyList()))
                .protocol(Protocol.HTTP_1_1).header("Cache-Control", "public, max-age=86400")
                .sentRequestAtMillis(now).receivedResponseAtMillis(now)
                .body(bytes.toResponseBody("image/png".toMediaType())).build()
        }.build()
        fun loader(cache: PosterCache) = ImageLoader.Builder(context)
            .okHttpClient(client).diskCache(disk).components { add(cache) }.build()
        try {
            coroutineScope {
                val first = loader(PosterCache(disk, usage, this))
                try {
                    val results = listOf(small, large).map { async { first.execute(it) } }.awaitAll()
                    assertTrue(results.all { it is SuccessResult })
                    assertEquals(1, calls.get())
                } finally {
                    first.shutdown()
                }
            }
            val seen = usage.getLong(key, 0L)
            assertTrue(seen > 0)
            coroutineScope {
                val next = loader(PosterCache(disk, usage, this))
                try {
                    val online = next.execute(small)
                    assertEquals(DataSource.DISK, (online as SuccessResult).dataSource)
                    val hit = next.execute(large.newBuilder().networkCachePolicy(coil.request.CachePolicy.DISABLED).build())
                    assertEquals(DataSource.DISK, (hit as SuccessResult).dataSource)
                    assertEquals(1, calls.get())
                } finally {
                    next.shutdown()
                }
            }
            val cache = PosterCache(disk, usage, this)
            val day = 86_400_000L
            cache.record(key, seen + 28 * day)
            cache.record(now = seen + POSTER_IDLE_MS + 2 * day)
            assertTrue(disk.openSnapshot(key)?.use { true } == true)
            cache.record(now = seen + 28 * day + POSTER_IDLE_MS + 2 * day)
            assertNull(disk.openSnapshot(key))
            assertFalse(usage.contains(key))
        } finally {
            disk.clear()
            directory.deleteRecursively()
            usage.edit().clear().commit()
        }
    }
}
