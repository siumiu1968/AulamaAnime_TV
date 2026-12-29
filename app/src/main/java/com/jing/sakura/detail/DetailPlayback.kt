package com.jing.sakura.detail

import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.home.HeroPreviewHistory
import com.jing.sakura.home.PreviewEpisodeSelection
import com.jing.sakura.home.previewEpisode
import com.jing.sakura.player.NavigateToPlayerArg
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.room.VideoHistoryEntity

internal data class DetailWatchState(
    val local: VideoHistoryEntity? = null,
    val remote: HeroPreviewHistory? = null,
    val progress: Map<Int, Float> = emptyMap()
) {
    fun selection(
        detail: AnimeDetailPageData,
        preference: PlaybackLinePreference,
        chosen: Int = -1,
        initialEpisode: String = ""
    ): PreviewEpisodeSelection? {
        val manual = detail.playLists.getOrNull(chosen)?.takeIf { it.episodeList.isNotEmpty() }
        val hint = if (remote == null && local == null && initialEpisode.isNotBlank())
            HeroPreviewHistory(detail.animeId, "", "", -1, 0L, 0L, initialEpisode) else null
        val target = previewEpisode(detail, remote ?: hint, local, preference, manual?.let { chosen })
            ?: previewEpisode(detail, null, null, preference) ?: return null
        if (manual == null || chosen == target.playlistIndex) return target

        // Explicit line changes are allowed, but a projected slot belongs to its verified line.
        return PreviewEpisodeSelection(chosen, manual.episodeList, 0, 0L)
    }
}

/** Both the focused warmup and OK consume this exact episode and timeline. */
internal fun PreviewEpisodeSelection.detailPlayerArg(
    detail: AnimeDetailPageData, sourceId: String, poster: String, index: Int
): NavigateToPlayerArg = NavigateToPlayerArg(
    detail.animeName, detail.animeId, detail.imageUrl.ifBlank { poster }, index, playlist, sourceId,
    // Explicit zero starts a successor from the beginning even if it has older local progress.
    resumePositionMs = if (index == playIndex) startPositionMs else NavigateToPlayerArg.NO_REMOTE_RESUME_POSITION,
    playlists = detail.playLists, playlistIndex = playlistIndex,
    resumeSourceEpisodeId = resumeSourceEpisodeId?.takeIf { index == playIndex && startPositionMs > 0 },
    pinResumeLine = pinned && index == playIndex
)
