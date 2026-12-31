package com.jing.sakura.home

import com.jing.sakura.TvOptions
import com.jing.sakura.data.AnimeData
import com.jing.sakura.auth.SharedEpisodeRoute
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.Resource
import com.jing.sakura.http.preferredPosterUrl
import com.jing.sakura.player.EnglishPlaybackTiming
import com.jing.sakura.player.NavigateToPlayerArg
import com.jing.sakura.repo.WebPageRepository
import kotlinx.coroutines.CancellationException

data class HeroPreviewSpec(
    val key: String,
    val url: String,
    val headers: Map<String, String>,
    val startPositionMs: Long,
    val posterUrl: String,
    val navigateToPlayerArg: NavigateToPlayerArg,
    val fallbackUrls: List<String> = emptyList(),
    val englishCaptions: String? = null,
    val englishSegments: com.jing.sakura.auth.PlaybackSegments? = null,
    val subtitleTracks: List<com.jing.sakura.player.ExternalSubtitleTrack> = emptyList(),
    val danmakuTrack: String? = null,
    val fallbackResolver: (suspend () -> HeroPreviewSpec?)? = null
)

data class HeroPreviewHistory(
    val animeId: String,
    val sourceId: String,
    val episodeId: String,
    val episodeIndex: Int,
    val positionMs: Long,
    val updatedAtMs: Long,
    val episodeLabel: String = "",
    val completed: Boolean = false,
    val route: SharedEpisodeRoute? = null,
    val pairedNext: SharedEpisodeRoute? = null,
    val guardedNext: Boolean = false,
    val playbackProvider: String? = null
)

sealed interface HeroPreviewState {
    object Idle : HeroPreviewState

    data class Loading(val requestKey: String) : HeroPreviewState

    data class Ready(val spec: HeroPreviewSpec) : HeroPreviewState

    data class Error(
        val requestKey: String,
        val message: String
    ) : HeroPreviewState
}

internal suspend fun WebPageRepository.previewSpec(
    anime: AnimeData,
    detail: AnimeDetailPageData,
    selection: PreviewEpisodeSelection,
    requestKey: String,
    generation: Long,
    sourceId: String = anime.sourceId
): HeroPreviewSpec {
    val candidates = previewCandidates(detail, selection, TvOptions.playbackLineFor(sourceId))
    return resolvePreviewCandidate(
        candidates = candidates,
        startIndex = 0,
        anime = anime,
        detail = detail,
        requestKey = requestKey,
        generation = generation,
        sourceId = sourceId
    )
}

private suspend fun WebPageRepository.resolvePreviewCandidate(
    candidates: List<PreviewEpisodeSelection>,
    startIndex: Int,
    anime: AnimeData,
    detail: AnimeDetailPageData,
    requestKey: String,
    generation: Long,
    sourceId: String
): HeroPreviewSpec {
    var lastError: String? = null
    for (index in startIndex until candidates.size) {
        val candidate = candidates[index]
        val video = try {
            when (val response = fetchVideoUrl(
                episodeId = candidate.episode.episodeId,
                sourceId = sourceId,
                animeId = anime.id
            )) {
                is Resource.Success -> response.data
                is Resource.Error -> {
                    lastError = response.message
                    null
                }
                is Resource.Loading -> {
                    lastError = "預覽影片尚未準備好"
                    null
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            lastError = error.message ?: "預覽影片載入失敗"
            null
        } ?: continue
        // A preview and its handoff both start in the resolved server's media time.
        val startPosition = EnglishPlaybackTiming.adjustedPosition(
            candidate.startPositionMs, candidate.resumeSourceEpisodeId, candidate.episode.episodeId, video.englishSegments
        )
        val playerArg = NavigateToPlayerArg(
            animeName = detail.animeName.ifBlank { anime.title },
            animeId = anime.id,
            coverUrl = preferredPosterUrl(detail.imageUrl, anime.imageUrl),
            playIndex = candidate.playIndex,
            playlist = candidate.playlist,
            sourceId = sourceId,
            resumePositionMs = startPosition,
            playlists = detail.playLists,
            playlistIndex = candidate.playlistIndex,
            pinResumeLine = candidate.pinned
        )
        val nextResolver: (suspend () -> HeroPreviewSpec?)? = if (index + 1 < candidates.size) {
            {
                try {
                    resolvePreviewCandidate(
                        candidates = candidates,
                        startIndex = index + 1,
                        anime = anime,
                        detail = detail,
                        requestKey = requestKey,
                        generation = generation,
                        sourceId = sourceId
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            }
        } else null
        return HeroPreviewSpec(
            key = "$requestKey:${candidate.episode.episodeId}:$generation",
            url = video.url,
            headers = video.headers,
            startPositionMs = startPosition,
            posterUrl = playerArg.coverUrl,
            navigateToPlayerArg = playerArg,
            fallbackUrls = video.fallbackUrls,
            englishCaptions = video.englishCaptions,
            englishSegments = video.englishSegments,
            subtitleTracks = video.subtitleTracks,
            danmakuTrack = video.danmakuTrack,
            fallbackResolver = nextResolver
        )
    }
    error(lastError ?: "預覽影片載入失敗")
}
