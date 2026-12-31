package com.jing.sakura.auth

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil

data class AulamaAccount(
    val name: String,
    val role: String,
    val email: String = "",
    val photoUrl: String = "",
    val plan: String? = null
) {
    // Older encrypted sessions only contain a role. This is a display hint, never an entitlement.
    val avatarTier: AvatarTier?
        get() {
            val roleId = role.trim().lowercase()
            if (roleId == "super_admin") return AvatarTier.SUPER_ADMIN
            val tier = plan?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: roleId
            return when (tier) {
                "pro_x1", "pro", "premium" -> AvatarTier.PRO
                "pro_x2" -> AvatarTier.PRO_X2
                "pro_x5" -> AvatarTier.PRO_X5
                "max", "admin", "管理員" -> AvatarTier.MAX
                "super_admin" -> AvatarTier.SUPER_ADMIN
                else -> null
            }
        }
}

enum class AvatarTier { PRO, PRO_X2, PRO_X5, MAX, SUPER_ADMIN }

data class TvHomePayload(
    val recommendations: List<com.jing.sakura.data.AnimeData> = emptyList(),
    val todayUpdates: List<com.jing.sakura.data.AnimeData> = emptyList(),
    val theaterItems: List<com.jing.sakura.data.AnimeData> = emptyList(),
    val schedule: com.jing.sakura.data.UpdateTimeLine? = null
)

data class TvLibraryPayload(
    val continueWatching: List<com.jing.sakura.data.AnimeData> = emptyList(),
    val favorites: List<com.jing.sakura.data.AnimeData> = emptyList(),
    val historyItems: List<TvHistoryItem> = emptyList(),
    val completedWatching: List<com.jing.sakura.data.AnimeData> = emptyList()
)

data class TvHistoryItem(
    val animeId: String,
    val anime: com.jing.sakura.data.AnimeData,
    val episodeId: String = "",
    val episodeLabel: String = "",
    val episodeIndex: Int = 0,
    val episodeCount: Int = 0,
    val currentTimeSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val completed: Boolean = false,
    val sourceTypeId: String = "",
    val updatedAt: String = "",
    val updatedAtEpochMs: Long = 0L,
    val viewedEpisodeIndexes: Set<Int> = emptySet(),
    val episodeProgress: Map<Int, Float> = emptyMap(),
    val route: SharedEpisodeRoute? = null,
    val pairedNext: SharedEpisodeRoute? = null,
    val guardedNext: Boolean = false,
    val calendarEpisodes: List<TvHistoryItem> = emptyList(),
    val episodeWatchedAt: Map<Int, Long> = emptyMap(),
    val playbackProvider: String? = null
) {
    // Web sourceTypeId is a catalogue category (e.g. 20), not an Android playback provider.
    val playbackSourceId: String get() = anime.sourceId
}

/** A position verified by the website. A provider slot can include recaps or specials. */
data class SharedEpisodeRoute(
    val provider: String,
    val index: Int,
    val label: String,
    val section: String? = null
)

data class TvAnimeDetailPayload(
    val catalogItem: com.jing.sakura.data.AnimeData? = null,
    val episodeLabels: List<String> = emptyList(),
    val cycaniPlayLists: List<TvCycaniPlayList> = emptyList(),
    val providerEpisodeCounts: Map<String, Int> = emptyMap(),
    val providerEpisodeLabels: Map<String, List<String>> = emptyMap(),
    val infoList: List<String> = emptyList(),
    val related: List<com.jing.sakura.data.AnimeData> = emptyList(),
    val recommendations: List<com.jing.sakura.data.AnimeData> = emptyList(),
    val personalizedRecommendations: Boolean = false,
    val completion: SeriesCompletion = SeriesCompletion(),
    val catalogOnly: Boolean = false
)

data class TvCycaniEpisode(
    val sectionId: String,
    val label: String
)

data class TvCycaniPlayList(
    val sourceCode: String,
    val name: String,
    val episodes: List<TvCycaniEpisode>
)

/** Upstream airing state of a title, as the web uses it to decide when a season has ended. */
data class SeriesCompletion(
    val sourceStatus: String = "",
    val finished: Boolean = false,
    val sourceUpdatedAtEpochMs: Long = 0L,
    val expectedEpisodes: Int = 0
)

/** A viewer's own 1–5 star rating, shared with the web through the same Aulama ID. */
data class AnimeRatingPayload(
    val animeId: String,
    val animeTitle: String,
    val poster: String,
    val rating: Int,
    val tags: List<String> = emptyList(),
    val year: String = "",
    val sourceRating: Double = 0.0,
    val sourceTypeId: String = "",
    val summary: String = ""
)

data class PlaybackHistoryPayload(
    val animeId: String,
    val animeTitle: String,
    val poster: String,
    val episodeId: String,
    val episodeLabel: String,
    val episodeIndex: Int,
    val episodeCount: Int,
    val currentTimeSeconds: Double,
    val durationSeconds: Double,
    val completed: Boolean,
    val sourceTypeId: String,
    val playSessionId: String,
    val updatedAt: String
)

data class SearchHistorySyncItem(
    val keyword: String,
    val updatedAt: String,
    val updatedAtEpochMs: Long
)

internal object SearchHistorySyncParser {
    fun parse(payload: String): List<SearchHistorySyncItem> {
        val root = runCatching {
            com.google.gson.JsonParser.parseString(payload).asJsonObject
        }.getOrNull() ?: return emptyList()
        return root.getAsJsonArray("items")?.mapNotNull { element ->
            val item = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val keyword = item.get("keyword")?.asString?.trim().orEmpty()
            val updatedAt = item.get("updatedAt")?.asString?.trim().orEmpty()
            if (keyword.isBlank()) return@mapNotNull null
            SearchHistorySyncItem(
                keyword = keyword,
                updatedAt = updatedAt,
                updatedAtEpochMs = CloudTimestamp.parseEpochMs(updatedAt)
            )
        }?.sortedByDescending(SearchHistorySyncItem::updatedAtEpochMs)?.take(5).orEmpty()
    }
}

internal object CloudTimestamp {
    private val timestampPattern = Regex(
        """^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d{1,9}))?(Z|[+-]\d{2}:?\d{2})$"""
    )

    fun parseEpochMs(value: String): Long {
        val match = timestampPattern.matchEntire(value.trim()) ?: return 0L
        val fraction = match.groupValues[2].padEnd(3, '0').take(3)
        val timezone = match.groupValues[3].let {
            if (it == "Z") "+0000" else it.replace(":", "")
        }
        val normalized = "${match.groupValues[1]}.$fraction$timezone"
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).apply {
                isLenient = false
            }.parse(normalized)?.time ?: 0L
        }.getOrDefault(0L)
    }

    fun formatEpochMs(value: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(value.coerceAtLeast(0L)))
}

data class FavoritePayload(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val poster: String = "",
    val tags: List<String> = emptyList(),
    val year: String = "",
    val summary: String = "",
    val sourceTypeId: String = "",
    val hits: Long = 0L,
    val providerRating: Double = 0.0,
    val addedAt: String = "",
    val updatedAt: String = ""
)

data class AuthSession(
    val accessToken: String,
    val tokenType: String,
    val expiresAtEpochMs: Long,
    val account: AulamaAccount
) {
    fun isExpired(nowEpochMs: Long = System.currentTimeMillis()): Boolean =
        expiresAtEpochMs <= nowEpochMs
}

internal val AuthSession?.historyKey: String
    get() = when {
        this == null -> com.jing.sakura.room.GUEST_HISTORY
        account.email.isNotBlank() -> searchHistoryCacheKey(account.email)
        else -> "session-" + searchHistoryCacheKey(accessToken)
    }

data class DeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresAtEpochMs: Long,
    val intervalSeconds: Long
) {
    // The web app reads the code from the route after #device-approve.
    val approvalUrl: String get() {
        val route = verificationUri.substringAfter('#')
        val separator = if ('?' in route) '&' else '?'
        return verificationUri + separator + "code=" + java.net.URLEncoder.encode(userCode, "UTF-8")
    }

    fun remainingSeconds(nowEpochMs: Long = System.currentTimeMillis()): Long =
        ceil((expiresAtEpochMs - nowEpochMs).coerceAtLeast(0L) / 1000.0).toLong()

    fun isExpired(nowEpochMs: Long = System.currentTimeMillis()): Boolean =
        remainingSeconds(nowEpochMs) == 0L
}

sealed interface DeviceCodeRequestResult {
    data class Ready(val code: DeviceCode) : DeviceCodeRequestResult
    data class RateLimited(val retryAfterSeconds: Long) : DeviceCodeRequestResult
    data class Failed(val message: String) : DeviceCodeRequestResult
}

sealed interface DeviceTokenPollResult {
    data object Pending : DeviceTokenPollResult
    data object Expired : DeviceTokenPollResult
    data class RateLimited(val retryAfterSeconds: Long) : DeviceTokenPollResult
    data class Authorized(
        val accessToken: String,
        val tokenType: String,
        val expiresInSeconds: Long,
        val account: AulamaAccount
    ) : DeviceTokenPollResult
    data class Failed(val message: String) : DeviceTokenPollResult
}

sealed interface AccountValidationResult {
    data class Valid(val account: AulamaAccount) : AccountValidationResult
    data object Unauthorized : AccountValidationResult
    data object RegionBlocked : AccountValidationResult
    data object Unavailable : AccountValidationResult
}

sealed interface AuthUiState {
    data object Checking : AuthUiState
    data object Welcome : AuthUiState
    data object Guest : AuthUiState
    data object RequestingCode : AuthUiState
    data class Waiting(
        val code: DeviceCode,
        val remainingSeconds: Long,
        val pending: Boolean = false
    ) : AuthUiState
    data class RateLimited(
        val code: DeviceCode?,
        val remainingSeconds: Long,
        val retryAfterSeconds: Long
    ) : AuthUiState
    data class Expired(val code: DeviceCode) : AuthUiState
    data class Error(val message: String) : AuthUiState
    data class Authenticated(val account: AulamaAccount) : AuthUiState
}
