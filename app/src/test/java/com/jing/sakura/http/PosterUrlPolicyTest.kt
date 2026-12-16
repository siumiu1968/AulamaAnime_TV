package com.jing.sakura.http

import com.jing.sakura.compose.common.guestPosterUrl
import com.jing.sakura.compose.common.posterDownloadUrl
import com.jing.sakura.compose.common.posterCacheKey
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import java.net.URLEncoder
import org.junit.Assert.assertEquals
import org.junit.Test

class PosterUrlPolicyTest {
    private val coverPath = "/pic/cover/l/55/e2/568244_e64dA.jpg"
    private val canonical = "https://lain.bgm.tv$coverPath"

    @Test fun onlyExactFirstPartyArtworkUrlsCanOverrideTheProviderCover() {
        val edited = "https://aulama.org/anime/api/image?artwork=${"a".repeat(64)}.webp"
        val replacement = edited.replace("a".repeat(64), "b".repeat(64))
        assertTrue(isEditorialPosterUrl(edited))
        assertTrue(isPublicPosterUrl(edited))
        assertEquals(edited, posterDownloadUrl(edited))
        assertEquals(edited, guestPosterUrl(edited, 420, 21))
        assertNotEquals(posterCacheKey(edited), posterCacheKey(replacement))
        assertEquals(edited, preferredPosterUrl(canonical, edited))
        assertEquals(edited, preferredPosterUrl(edited, canonical))
        assertEquals(replacement, preferredPosterUrl(edited, replacement))
        assertEquals(canonical, preferredPosterUrl("", canonical))
        for (invalid in listOf(
            edited.replace("https:", "http:"), edited.replace("aulama.org", "aulama.org.example"),
            edited.replace("aulama.org", "aulama.org@other.example"), edited.replace("org/", "org:8443/"),
            edited.replace("artwork=a", "artwork="), edited.replace(".webp", ".jpg"),
            "$edited&url=https://example.com", "$edited#fragment", "$edited&token=opaque"
        )) {
            assertFalse(isEditorialPosterUrl(invalid))
            assertFalse(isPublicPosterUrl(invalid))
            assertEquals(canonical, preferredPosterUrl(canonical, invalid))
        }
    }

    @Test fun publicKeysRemainCompatibleButOpaqueUrlsStayOutOfTheIndex() {
        val proxy = posterDownloadUrl(canonical)
        assertEquals(canonical, posterCacheKey(canonical))
        assertEquals(proxy, posterCacheKey(proxy))
        for (privateUrl in listOf(
            "$canonical?session=opaque", "$canonical#opaque", "https://opaque@lain.bgm.tv$coverPath",
            "https://lain.bgm.tv/opaque/..$coverPath", "https://example.com/opaque",
            "$proxy&token=opaque", posterDownloadUrl("$canonical?token=opaque")
        )) {
            val key = posterCacheKey(privateUrl)
            assertTrue(key.matches(Regex("poster-[0-9a-f]{64}")))
            assertEquals(key, posterCacheKey(privateUrl))
        }
    }

    @Test fun guestCoverUsesExactCanonicalPathWithoutAProtectedProxy() {
        for (host in listOf("img1.cycapp.org", "img2.cycimg.me", "lain.bgm.tv")) {
            assertEquals(canonical, canonicalPosterImageUrl("https://$host$coverPath"))
        }
        assertEquals(canonical, canonicalPosterImageUrl("https://gimg1.baidu.com/gimg/app=2001&src=img1.cycapp.org$coverPath&refer=test"))
        val encoded = URLEncoder.encode("https://img2.cycimg.me$coverPath", "UTF-8")
        assertEquals(canonical, canonicalPosterImageUrl("https://gimg2.baidu.com/gimg/app=2001&src=$encoded"))
        assertEquals(canonical, canonicalPosterImageUrl("https://gimg1.baidu.com/gimg/app=2001&src=//img1.cycapp.org$coverPath"))
    }

    @Test fun olderGuestDevicesCanUseTheImageServiceForReviewedCoverPathsOnly() {
        val raw = "https://img2.cycimg.me$coverPath"
        assertEquals(posterDownloadUrl(canonical, 720), guestPosterUrl(raw, 720, 21))
        assertEquals(posterDownloadUrl(canonical, 420), guestPosterUrl(raw, 420, 25))
        assertEquals(canonical, guestPosterUrl(raw, 420, 26))
        assertEquals(canonical, guestPosterUrl(raw, 420, 36))
        for (url in listOf("http://lain.bgm.tv$coverPath", "https://example.com$coverPath", "file:///local.jpg")) {
            assertEquals(url, guestPosterUrl(url, 420, 21))
        }
    }

    @Test fun guestCoverNeverGuessesAnotherPathOrRewritesUnreviewedOrigins() {
        for (url in listOf(
            "https://img1.cycapp.org.evil.example$coverPath",
            "https://img1.cycapp.org/other/568244_e64dA.jpg",
            "https://img1.cycapp.org/pic/cover/l/55/e2/other-title.jpg",
            "https://user:password@img1.cycapp.org$coverPath",
            "https://img1.cycapp.org:8443$coverPath",
            "http://img1.cycapp.org$coverPath",
            "https://gimg1.baidu.com/gimg/app=2001&src=127.0.0.1/private",
            "https://gimg1.baidu.com/gimg/app=2001&src=img1.cycapp.org.evil.example$coverPath",
            "https://gimg1.baidu.com/gimg/app=2001&src=https://user:password@img1.cycapp.org$coverPath",
            "https://gimg1.baidu.com/gimg/app=2001&src=https://img1.cycapp.org:8443$coverPath",
            "https://gimg1.baidu.com/gimg/app=2001&src=http://img1.cycapp.org$coverPath",
            "https://gimg1.baidu.com:8443/gimg/app=2001&src=img1.cycapp.org$coverPath",
            "https://gimg1.baidu.com/not-gimg/app=2001&src=img1.cycapp.org$coverPath",
            "https://images.example/cover.jpg",
            "https://aulama.org/anime/api/image?url=https%3A%2F%2Fimages.example%2Fcover.jpg",
            "file:///local/cover.jpg",
            ""
        )) assertEquals(url, canonicalPosterImageUrl(url))
    }
}
