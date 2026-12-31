package com.jing.sakura.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class PlaybackSilentReloadAttempt(
    val attemptNumber: Int,
    val maxAttempts: Int,
    val delayMs: Long
)

/**
 * Bounded, UI-silent in-place reload policy for initial load stalls and transient
 * source/IO failures. Simulates a clean exit + re-enter without moving or flashing
 * the player UI, and hands off to automatic line switching once exhausted.
 */
internal class PlaybackSilentReloadPolicy(
    private var profile: Profile = Profile.STANDARD
) {
    enum class Profile(
        val maxAttempts: Int,
        val initialStallTimeoutMs: Long,
        val initialSlowGraceMs: Long,
        val rebufferStallTimeoutMs: Long
    ) {
        GIRIGIRI(
            maxAttempts = 3,
            initialStallTimeoutMs = 7_000L,
            initialSlowGraceMs = 5_000L,
            rebufferStallTimeoutMs = 12_000L
        ),
        STANDARD(
            maxAttempts = 2,
            initialStallTimeoutMs = 10_000L,
            initialSlowGraceMs = 5_000L,
            rebufferStallTimeoutMs = 15_000L
        ),
        ENGLISH(
            maxAttempts = 1,
            initialStallTimeoutMs = 10_000L,
            initialSlowGraceMs = 5_000L,
            rebufferStallTimeoutMs = 15_000L
        )
    }

    private var attemptsUsed = 0
    private var playingSinceMs: Long? = null

    fun reset(profile: Profile = this.profile) {
        this.profile = profile
        attemptsUsed = 0
        playingSinceMs = null
    }

    fun onPlayingChanged(isPlaying: Boolean, nowMs: Long) {
        if (!isPlaying && playingSinceMs?.let { nowMs - it >= SUSTAINED_PLAYBACK_RESET_MS } == true) {
            attemptsUsed = 0
        }
        playingSinceMs = if (isPlaying) nowMs else null
    }

    fun stallTimeoutMs(initialLoad: Boolean): Long =
        if (initialLoad) profile.initialStallTimeoutMs else profile.rebufferStallTimeoutMs

    fun stallGraceMs(): Long = profile.initialSlowGraceMs

    fun takeRetry(nowMs: Long, fromStall: Boolean): PlaybackSilentReloadAttempt? {
        onPlayingChanged(isPlaying = false, nowMs = nowMs)
        if (attemptsUsed >= profile.maxAttempts) return null
        attemptsUsed += 1
        val delayMs = if (fromStall) {
            0L
        } else {
            ERROR_BACKOFF_MS.getOrElse(attemptsUsed - 1) { ERROR_BACKOFF_MS.last() }
        }
        return PlaybackSilentReloadAttempt(
            attemptNumber = attemptsUsed,
            maxAttempts = profile.maxAttempts,
            delayMs = delayMs
        )
    }

    companion object {
        internal const val SUSTAINED_PLAYBACK_RESET_MS = 20_000L
        internal const val MAX_TRANSIENT_LOOKUP_RETRIES = 1
        internal const val LOOKUP_RETRY_DELAY_MS = 500L
        private val ERROR_BACKOFF_MS = longArrayOf(300L, 700L, 1_200L)

        fun profileFor(
            provider: String?,
            videoUrl: String,
            playlistName: String,
            englishStream: Boolean
        ): Profile {
            if (englishStream) return Profile.ENGLISH
            if (isGirigiriSource(provider, videoUrl, playlistName)) return Profile.GIRIGIRI
            return Profile.STANDARD
        }

        fun isGirigiriSource(
            provider: String?,
            videoUrl: String,
            playlistName: String
        ): Boolean {
            val normalizedProvider = provider.orEmpty().trim().lowercase()
            if (normalizedProvider.startsWith("girigiri")) return true
            val host = videoUrl.trim().toHttpUrlOrNull()?.host?.lowercase().orEmpty()
            if (host.contains("girigirilove.") || host == "ukzyvod3.ukubf5.com") return true
            val normalizedName = playlistName.trim().lowercase()
            return normalizedName.startsWith("gg") || normalizedName.contains("girigiri")
        }

        @UnstableApi
        fun isRetryablePlayerError(errorCode: Int, cause: PlaybackRecovery.Failure?): Boolean {
            if (cause == PlaybackRecovery.Failure.SOURCE_IO || cause == PlaybackRecovery.Failure.EXPIRED_SOURCE) {
                return true
            }
            if (errorCode in 2000..2999) return true
            return errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
        }

        fun hasBufferedProgress(
            initialBufferedPosMs: Long,
            currentBufferedPosMs: Long,
            totalBufferedDurationMs: Long
        ): Boolean {
            val advancedMs = (currentBufferedPosMs - initialBufferedPosMs).coerceAtLeast(0L)
            return advancedMs >= 1_500L || totalBufferedDurationMs >= 2_500L
        }

        fun isRetryableLookupError(message: String): Boolean {
            val trimmed = message.trim()
            if (trimmed.isEmpty()) return true
            val lower = trimmed.lowercase()
            val terminalTokens = listOf(
                "請切換其他線路",
                "此線路暫時無法播放",
                "暫時未能提供",
                "此舊播放源已停用",
                "限流",
                "english subtitles are unavailable",
                "unavailable",
                "401",
                "403",
                "404",
                "424",
                "429"
            )
            if (terminalTokens.any { lower.contains(it.lowercase()) }) return false
            return true
        }
    }
}
