package com.jing.sakura.compose.common

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import coil.intercept.Interceptor
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.ImageResult
import coil.request.SuccessResult
import coil.size.Size
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class PosterAlternatesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val primary = "https://lain.bgm.tv/pic/cover/l/55/e2/568244_e64dA.jpg"
    private val backup = "https://s4.anilist.co/img/anime/cover/large/test-a.jpg"
    private val last = "https://cdn.myanimelist.net/images/anime/1/test-b.jpg"

    @Test fun decodeFailureUsesSeparateKeysAndPrimaryCanRecover() = runBlocking {
        val png = ByteArrayOutputStream().apply {
            val bitmap = Bitmap.createBitmap(90, 120, Bitmap.Config.ARGB_8888)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, this)
            bitmap.recycle()
        }.toByteArray()
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val bytes = if (calls.incrementAndGet() == 1) png.copyOf(8) else png
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(bytes.toResponseBody("image/png".toMediaType())).build()
        }.build()
        val loader = ImageLoader.Builder(context).okHttpClient(client)
            .components { add(PosterAlternatesInterceptor) }.build()
        val request = posterImageRequest(context, primary, 90, 120, posterAlternates = listOf(backup, last))
            .newBuilder().allowHardware(false).diskCachePolicy(CachePolicy.DISABLED)
            .addHeader("Authorization", "only-for-primary").addHeader("Cookie", "only-for-primary").build()
        val expected = posterImageRequest(context, backup, 90, 120)
        try {
            val result = loader.execute(request) as SuccessResult
            assertEquals(2, calls.get())
            assertEquals(expected.data, result.request.data)
            assertEquals(expected.diskCacheKey, result.request.diskCacheKey)
            assertEquals(expected.memoryCacheKey, result.request.memoryCacheKey)
            assertNotEquals(request.diskCacheKey, result.request.diskCacheKey)
            assertNotEquals(request.memoryCacheKey, result.request.memoryCacheKey)
            assertFalse(result.request.allowHardware)
            assertEquals(CachePolicy.DISABLED, result.request.diskCachePolicy)
            assertSame(request.sizeResolver, result.request.sizeResolver)
            assertFalse("only-for-primary" in result.request.headers.values("Authorization"))
            assertNull(result.request.headers["Cookie"])
            val recovered = loader.execute(request) as SuccessResult
            assertEquals(request.data, recovered.request.data)
            assertEquals(3, calls.get())
        } finally {
            loader.shutdown()
        }
    }

    @Test fun retriesThrownAndReturnedFailuresOncePerPublicSource() = runBlocking {
        val tried = mutableListOf<ImageRequest>()
        val request = posterImageRequest(context, primary, posterAlternates =
            listOf(primary, "https://example.invalid/private", backup, backup, last))
            .newBuilder().networkCachePolicy(CachePolicy.DISABLED).memoryCachePolicy(CachePolicy.READ_ONLY).build()
        val result = intercept(request) {
            tried.add(it)
            if (tried.size == 1) throw IOException("Failed fetch")
            ErrorResult(null, it, IllegalStateException("Failed decode"))
        }
        assertTrue(result is ErrorResult)
        assertEquals(listOf(primary, backup, last).map { posterImageRequest(context, it).data }, tried.map { it.data })
        assertTrue(tried.all { it.networkCachePolicy == CachePolicy.DISABLED && it.memoryCachePolicy == CachePolicy.READ_ONLY })
    }

    @Test fun cancellationNeverStartsAnotherSourceAndUntaggedRequestsPassThrough() = runBlocking {
        val tagged = posterImageRequest(context, primary, posterAlternates = listOf(backup))
        for (wrapped in listOf(false, true)) {
            var calls = 0
            val cancelled = CancellationException("Left the detail page")
            val failure = runCatching {
                intercept(tagged) {
                    calls++
                    if (wrapped) ErrorResult(null, it, cancelled) else throw cancelled
                }
            }.exceptionOrNull()
            assertSame(cancelled, failure)
            assertEquals(1, calls)
        }
        val ordinary = posterImageRequest(context, primary)
        val failure = IOException("No fallback")
        assertSame(failure, runCatching { intercept(ordinary) { throw failure } }.exceptionOrNull())
    }

    private suspend fun intercept(primary: ImageRequest, load: (ImageRequest) -> ImageResult): ImageResult =
        PosterAlternatesInterceptor.intercept(object : Interceptor.Chain {
            override val request = primary
            override val size = Size.ORIGINAL
            override fun withSize(size: Size): Interceptor.Chain = error("Unexpected resize")
            override suspend fun proceed(request: ImageRequest) = load(request)
        })
}
