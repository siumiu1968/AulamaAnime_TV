package com.jing.sakura.compose.common

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.net.URLEncoder
import org.koin.core.context.GlobalContext
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.http.canonicalPosterImageUrl
import com.jing.sakura.http.reviewedPosterImageUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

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

internal fun posterImageRequest(
    context: Context, imageUrl: String, widthPx: Int = 420, heightPx: Int = 600, fadeMs: Int = 0
): ImageRequest {
    val session = GlobalContext.getOrNull()?.getOrNull<AulamaAuthRepository>()?.session?.value
    val downloadUrl = if (session != null) posterDownloadUrl(imageUrl, widthPx)
        else guestPosterUrl(imageUrl, widthPx, Build.VERSION.SDK_INT)
    return ImageRequest.Builder(context)
        .data(downloadUrl)
        .apply { if (session != null && downloadUrl.startsWith("https://aulama.org/anime/api/image?")) addHeader("Authorization", "Bearer ${session.accessToken}") }
        .memoryCacheKey("$imageUrl@${widthPx}x$heightPx")
        .diskCacheKey(downloadUrl)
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
    imageUrl: String, widthPx: Int = 420, heightPx: Int = 600, fadeMs: Int = 0
): ImageRequest {
    val context = LocalContext.current
    return remember(context, imageUrl, widthPx, heightPx, fadeMs) {
        posterImageRequest(context, imageUrl, widthPx, heightPx, fadeMs)
    }
}
