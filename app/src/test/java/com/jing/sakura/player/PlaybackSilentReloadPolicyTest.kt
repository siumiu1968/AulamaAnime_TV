package com.jing.sakura.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import com.jing.sakura.player.PlaybackSilentReloadPolicy.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@UnstableApi
class PlaybackSilentReloadPolicyTest {

    @Test
    fun identifiesGirigiriByProviderHostOrPlaylistName() {
        assertEquals(
            Profile.GIRIGIRI,
            PlaybackSilentReloadPolicy.profileFor("girigiri_cht", "https://example.com/a.m3u8", "線路", false)
        )
        assertEquals(
            Profile.GIRIGIRI,
            PlaybackSilentReloadPolicy.profileFor(null, "https://giri.girigirilove.com/video/index.m3u8", "主線路", false)
        )
        assertEquals(
            Profile.GIRIGIRI,
            PlaybackSilentReloadPolicy.profileFor(null, "https://ana.girigirilove.top/ep1.mp4", "主線路", false)
        )
        assertEquals(
            Profile.GIRIGIRI,
            PlaybackSilentReloadPolicy.profileFor(null, "https://cdn.example.com/ep1.m3u8", "gg線路（繁中）", false)
        )
        assertEquals(
            Profile.STANDARD,
            PlaybackSilentReloadPolicy.profileFor("cycani", "https://cdn.example.com/ep1.m3u8", "cyc線路", false)
        )
        assertEquals(
            Profile.ENGLISH,
            PlaybackSilentReloadPolicy.profileFor("en1", "https://cdn.example.com/ep1.m3u8", "English Sub", true)
        )
    }

    @Test
    fun girigiriAllowsThreeSilentAttemptsThenExhaustsForLineFallback() {
        val policy = PlaybackSilentReloadPolicy(Profile.GIRIGIRI)

        val first = policy.takeRetry(nowMs = 1_000L, fromStall = true)
        val second = policy.takeRetry(nowMs = 8_000L, fromStall = false)
        val third = policy.takeRetry(nowMs = 12_000L, fromStall = false)
        val fourth = policy.takeRetry(nowMs = 16_000L, fromStall = true)

        assertEquals(PlaybackSilentReloadAttempt(1, 3, 0L), first)
        assertEquals(PlaybackSilentReloadAttempt(2, 3, 700L), second)
        assertEquals(PlaybackSilentReloadAttempt(3, 3, 1_200L), third)
        assertNull(fourth)
    }

    @Test
    fun sustainedPlaybackRearmsBudgetWhileBriefPlaybackDoesNot() {
        val policy = PlaybackSilentReloadPolicy(Profile.STANDARD)
        assertNotNull(policy.takeRetry(0L, fromStall = true))
        assertNotNull(policy.takeRetry(10_000L, fromStall = true))
        assertNull(policy.takeRetry(20_000L, fromStall = true))

        // Brief 5s playback must not create an infinite retry loop.
        policy.onPlayingChanged(true, 21_000L)
        policy.onPlayingChanged(false, 26_000L)
        assertNull(policy.takeRetry(27_000L, fromStall = true))

        // 20s+ sustained playback rearms cleanly.
        policy.onPlayingChanged(true, 30_000L)
        val rearmed = policy.takeRetry(55_000L, fromStall = false)
        assertEquals(PlaybackSilentReloadAttempt(1, 2, 300L), rearmed)
    }

    @Test
    fun classifiesRetryableMediaErrorsWithoutHijackingDecoderErrors() {
        assertTrue(
            PlaybackSilentReloadPolicy.isRetryablePlayerError(
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                PlaybackRecovery.Failure.SOURCE_IO
            )
        )
        assertTrue(
            PlaybackSilentReloadPolicy.isRetryablePlayerError(
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                PlaybackRecovery.Failure.SOURCE_IO
            )
        )
        assertTrue(
            PlaybackSilentReloadPolicy.isRetryablePlayerError(
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
                null
            )
        )
        assertFalse(
            PlaybackSilentReloadPolicy.isRetryablePlayerError(
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                null
            )
        )
        assertFalse(
            PlaybackSilentReloadPolicy.isRetryablePlayerError(
                PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED,
                null
            )
        )
    }

    @Test
    fun distinguishesStalledBufferFromSlowlyProgressingBuffer() {
        assertFalse(PlaybackSilentReloadPolicy.hasBufferedProgress(0L, 0L, 0L))
        assertFalse(PlaybackSilentReloadPolicy.hasBufferedProgress(10_000L, 11_000L, 1_000L))
        assertTrue(PlaybackSilentReloadPolicy.hasBufferedProgress(0L, 1_800L, 1_800L))
        assertTrue(PlaybackSilentReloadPolicy.hasBufferedProgress(10_000L, 10_000L, 3_000L))
    }

    @Test
    fun retriesTransientLookupErrorsButSkipsDeterministicUnavailableRoutes() {
        assertTrue(PlaybackSilentReloadPolicy.isRetryableLookupError(""))
        assertTrue(PlaybackSilentReloadPolicy.isRetryableLookupError("同步請求失敗（502）"))
        assertTrue(PlaybackSilentReloadPolicy.isRetryableLookupError("timeout"))
        assertFalse(PlaybackSilentReloadPolicy.isRetryableLookupError("此線路暫時無法播放，請切換其他線路"))
        assertFalse(PlaybackSilentReloadPolicy.isRetryableLookupError("此線路暫時未能提供本集"))
        assertFalse(PlaybackSilentReloadPolicy.isRetryableLookupError("xf線路 上游暫時限流，請約 5 分鐘後再試"))
        assertFalse(PlaybackSilentReloadPolicy.isRetryableLookupError("English subtitles are unavailable for this title."))
    }
}
