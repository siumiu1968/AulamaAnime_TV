package com.jing.sakura.home

import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.Resource
import com.jing.sakura.http.preferredPosterUrl
import com.jing.sakura.player.NavigateToPlayerArg
import com.jing.sakura.repo.WebPageRepository

data class HeroPreviewSpec(
    val key: String,
    val url: String,
    val headers: Map<String, String>,
    val startPositionMs: Long,
    val posterUrl: String,
    val navigateToPlayerArg: NavigateToPlayerArg
)

data class HeroPreviewHistory(
    val animeId: String,
    val sourceId: String,
    val episodeId: String,
    val episodeIndex: Int,
    val positionMs: Long,
    val updatedAtMs: Long,
    val episodeLabel: String = "",
    val completed: Boolean = false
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
    generation: Long
): HeroPreviewSpec {
    val response = fetchVideoUrl(
        episodeId = selection.episode.episodeId,
        sourceId = anime.sourceId,
        animeId = anime.id
    )
    val video = when (response) {
        is Resource.Success -> response.data
        is Resource.Error -> error(response.message)
        is Resource.Loading -> error("預覽影片尚未準備好")
    }
    val playerArg = NavigateToPlayerArg(
        animeName = detail.animeName.ifBlank { anime.title },
        animeId = anime.id,
        coverUrl = preferredPosterUrl(detail.imageUrl, anime.imageUrl),
        playIndex = selection.playIndex,
        playlist = selection.playlist,
        sourceId = anime.sourceId,
        resumePositionMs = selection.startPositionMs,
        playlists = detail.playLists,
        playlistIndex = selection.playlistIndex
    )
    return HeroPreviewSpec(
        key = "$requestKey:${selection.episode.episodeId}:$generation",
        url = video.url,
        headers = video.headers,
        startPositionMs = selection.startPositionMs,
        posterUrl = playerArg.coverUrl,
        navigateToPlayerArg = playerArg
    )
}
