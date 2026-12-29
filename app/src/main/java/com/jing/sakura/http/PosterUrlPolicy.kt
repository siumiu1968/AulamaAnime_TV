package com.jing.sakura.http

import java.net.URLDecoder
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val reviewedPosterHosts = setOf("img1.cycapp.org", "img2.cycimg.me", "lain.bgm.tv")
private val editorialPoster = Regex("""https://aulama\.org/anime/api/image\?artwork=[0-9a-f]{64}\.webp""")

internal fun isEditorialPosterUrl(url: String): Boolean = editorialPoster.matches(url)

/** A catalogue edit takes priority over provider artwork, including a cached provider detail. */
internal fun preferredPosterUrl(primary: String, fallback: String): String =
    if (primary.isBlank() || isEditorialPosterUrl(fallback)) fallback else primary

private val reviewedPosterPath = Regex(
    "^/pic/cover/[lms]/[a-f0-9]{2}/[a-f0-9]{2}/[0-9]+_[A-Za-z0-9]+\\.(jpg|jpeg|png|webp)$",
    RegexOption.IGNORE_CASE
)

/** Keep the exact cover path; only the reviewed mirrors may change hosts. */
internal fun canonicalPosterImageUrl(imageUrl: String): String =
    imageUrl.toHttpUrlOrNull()?.let(::reviewedPosterImageUrl)
        ?.newBuilder()?.host("lain.bgm.tv")?.build()?.toString() ?: imageUrl

internal fun reviewedPosterImageUrl(imageUrl: HttpUrl): HttpUrl? {
    if (!imageUrl.isHttps || imageUrl.port != 443 || imageUrl.username.isNotEmpty() || imageUrl.password.isNotEmpty()) return null
    var cover = imageUrl
    if (Regex("gimg[0-9]+\\.baidu\\.com").matches(cover.host) && cover.encodedPath.startsWith("/gimg/")) {
        val encoded = Regex("[?&]src=([^&]+)").find(cover.toString())?.groupValues?.get(1) ?: return null
        val nested = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull() ?: return null
        cover = (if (nested.startsWith("//")) "https:$nested" else if (nested.startsWith("https://")) nested else "https://$nested")
            .toHttpUrlOrNull() ?: return null
    }
    return cover.takeIf {
        it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
            it.host in reviewedPosterHosts && reviewedPosterPath.matches(it.encodedPath)
    }
}

/** Only canonical public versioned paths are safe to store verbatim. */
internal fun isPublicPosterUrl(url: String): Boolean {
    if (isEditorialPosterUrl(url)) return true
    val source = url.toHttpUrlOrNull() ?: return false
    return source.toString() == url && source.query == null && source.fragment == null &&
        reviewedPosterImageUrl(source) == source
}

// Only public, unsigned catalogue images may become additional network requests.
private val englishCover = Regex(
    """https://(?:s4?\.anilist\.co/(?:img|file/anilistcdn/media)/anime/cover/|cdn\.myanimelist\.net/images/anime/)[a-zA-Z0-9_/-]+\.(?:jpe?g|png|webp|avif)"""
)

internal fun isEnglishCover(url: String): Boolean = englishCover.matches(url)

private val otherCover = Regex("""https://(?:jpg\.girigirilove\.com/upload/vod/[0-9-]+|i0\.hdslb\.com/bfs/album)/[a-zA-Z0-9_-]+\.(?:webp|jpe?g|png)""")
internal fun isCatalogCover(url: String) = isPublicPosterUrl(url) || otherCover.matches(url)

internal fun posterBackups(primary: String, candidates: List<String>): List<String>? {
    val urls = candidates.asSequence().filter { it != primary && it.length in 1..1024 }
        .filter { isEnglishCover(it) || isCatalogCover(it) }
        .distinct().sortedBy(::isEnglishCover).toList()
    // A row may contain several Chinese mirrors. Keep a slot for a different provider.
    val firstEnglish = urls.firstOrNull(::isEnglishCover)
    return if (firstEnglish != null && firstEnglish !in urls.take(3)) urls.take(2) + firstEnglish
        else urls.take(3).ifEmpty { null }
}
