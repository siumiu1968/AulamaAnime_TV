package com.jing.sakura.compose.common

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.intercept.Interceptor
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.ImageResult
import java.net.URLEncoder
import org.koin.core.context.GlobalContext
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.http.canonicalPosterImageUrl
import com.jing.sakura.http.isPublicPosterUrl
import com.jing.sakura.http.posterBackups
import com.jing.sakura.http.reviewedPosterImageUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.encodeUtf8

internal fun posterDownloadUrl(imageUrl: String, widthPx: Int = 420): String {
    if (!imageUrl.startsWith("https://") && !imageUrl.startsWith("http://")) return imageUrl
    if (imageUrl.startsWith("https://aulama.org/anime/api/image?")) return imageUrl
    val width = when { widthPx <= 320 -> 320; widthPx <= 540 -> 540; widthPx <= 960 -> 960; else -> 1600 }
    return "https://aulama.org/anime/api/image?w=$width&url=${URLEncoder.encode(imageUrl, "UTF-8")}"
}

// Old TV trust stores may reject the cover host. Fetch only known public paths
// through our HTTPS image service, retaining normal certificate checks.
internal fun guestPosterUrl(imageUrl: String, widthPx: Int, sdk: Int): String {
    val canonical = canonicalPosterImageUrl(imageUrl)
    if (sdk >= Build.VERSION_CODES.O || canonical.toHttpUrlOrNull()?.let(::reviewedPosterImageUrl) == null) {
        return canonical
    }
    return posterDownloadUrl(canonical, widthPx)
}

// Keep the existing public cache keys. Never copy opaque URLs or credentials into the usage index.
internal fun posterCacheKey(url: String): String {
    val publicUrl = if (url.startsWith("https://aulama.org/anime/api/image?")) {
        val parsed = url.toHttpUrlOrNull()
        val original = parsed?.queryParameter("url")
        val width = parsed?.queryParameter("w")?.toIntOrNull()
        original?.takeIf { width != null && url == posterDownloadUrl(it, width) }
    } else url
    if (publicUrl != null && isPublicPosterUrl(publicUrl)) return url
    return "poster-" + url.encodeUtf8().sha256().hex()
}

private fun ImageRequest.Builder.posterSource(
    imageUrl: String, widthPx: Int, heightPx: Int
): ImageRequest.Builder {
    val session = GlobalContext.getOrNull()?.getOrNull<AulamaAuthRepository>()?.session?.value
    val downloadUrl = if (session != null) posterDownloadUrl(imageUrl, widthPx)
        else guestPosterUrl(imageUrl, widthPx, Build.VERSION.SDK_INT)
    val key = posterCacheKey(downloadUrl)
    return data(downloadUrl)
        .apply { if (session != null && downloadUrl.startsWith("https://aulama.org/anime/api/image?")) addHeader("Authorization", "Bearer ${session.accessToken}") }
        .memoryCacheKey("$key@${widthPx}x$heightPx")
        .diskCacheKey(key)
        // The versioned, public image path changes when the art changes. Respect no-store
        // and must-revalidate, but reuse these covers between ordinary cache validations.
        .apply { if (key == downloadUrl) addHeader("Cache-Control", "max-stale=2592000") }
}

private data class PosterAlternates(val urls: List<String>, val width: Int, val height: Int)

// Wrap PosterCache so a failed decode releases its lock before we try another cover.
internal object PosterAlternatesInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val primary = chain.request
        val alternates = primary.tags.tag(PosterAlternates::class.java) ?: return chain.proceed(primary)
        var result = load(chain, primary)
        if (result !is ErrorResult) return result
        val tried = mutableSetOf(primary.diskCacheKey)
        for (url in alternates.urls) {
            // Retain the original size resolver, target, hardware settings and cache policies.
            // Only the new destination may supply headers and cache keys.
            val next = primary.newBuilder()
                .tag(PosterAlternates::class.java, null)
                .headers(Headers.Builder().build())
                .posterSource(url, alternates.width, alternates.height)
                .build()
            if (!tried.add(next.diskCacheKey)) continue
            result = load(chain, next)
            if (result !is ErrorResult) break
        }
        return result
    }

    private suspend fun load(chain: Interceptor.Chain, request: ImageRequest): ImageResult {
        currentCoroutineContext().ensureActive()
        val result = try {
            chain.proceed(request)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ErrorResult(request.error, request, error)
        }
        if (result is ErrorResult) {
            val cause = result.throwable
            if (cause is CancellationException || cause !is Exception) throw cause
        }
        return result
    }
}

internal fun posterImageRequest(
    context: Context, imageUrl: String, widthPx: Int = 420, heightPx: Int = 600, fadeMs: Int = 0,
    posterAlternates: List<String>? = null
): ImageRequest {
    return ImageRequest.Builder(context)
        .posterSource(imageUrl, widthPx, heightPx)
        .apply {
            if (!posterAlternates.isNullOrEmpty()) {
                posterBackups(imageUrl, posterAlternates)?.let {
                    tag(PosterAlternates::class.java, PosterAlternates(it, widthPx, heightPx))
                }
            }
        }
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .networkCachePolicy(CachePolicy.ENABLED)
        .placeholder(android.graphics.drawable.ColorDrawable(android.graphics.Color.rgb(21, 27, 39)))
        .error(android.graphics.drawable.ColorDrawable(android.graphics.Color.rgb(21, 27, 39)))
        .crossfade(fadeMs)
        .size(widthPx, heightPx)
        .build()
}

@Composable
fun rememberPosterImageRequest(
    imageUrl: String, widthPx: Int = 420, heightPx: Int = 600, fadeMs: Int = 0,
    posterAlternates: List<String>? = null
): ImageRequest {
    val context = LocalContext.current
    return remember(context, imageUrl, widthPx, heightPx, fadeMs, posterAlternates) {
        posterImageRequest(context, imageUrl, widthPx, heightPx, fadeMs, posterAlternates)
    }
}
