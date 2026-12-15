package com.jing.sakura.home

import com.jing.sakura.auth.favoriteEpisodeNumber
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.room.VideoHistoryEntity
import com.jing.sakura.player.PlaybackCompletionPolicy

internal data class PreviewEpisodeSelection(
    val playlistIndex: Int,
    val playlist: List<AnimePlayListEpisode>,
    val playIndex: Int,
    val startPositionMs: Long
) {
    val episode get() = playlist[playIndex]
}

/** A stale cloud snapshot must not undo a more recent local pause. */
internal fun previewEpisode(
    detail: AnimeDetailPageData,
    remote: HeroPreviewHistory?,
    local: VideoHistoryEntity?
): PreviewEpisodeSelection? {
    val lines = detail.playLists
    val default = detail.defaultPlayListIndex.takeIf { lines.getOrNull(it)?.episodeList?.isNotEmpty() == true }
        ?: lines.indexOfFirst { it.defaultPlayList && it.episodeList.isNotEmpty() }.takeIf { it >= 0 }
        ?: lines.indexOfFirst { it.episodeList.isNotEmpty() }.takeIf { it >= 0 } ?: return null
    val current = if (local != null && (remote == null || local.updateTime > remote.updatedAtMs)) {
        HeroPreviewHistory(local.animeId, local.sourceId, local.episodeId,
            if (local.episodeId.startsWith("cloud:")) local.episodeId.substringAfter(':').toIntOrNull() ?: -1 else -1,
            local.lastPlayTime,
            local.updateTime, local.lastEpisodeName,
            PlaybackCompletionPolicy.isComplete(local.lastPlayTime, local.videoDuration))
    } else remote
    val position = current?.positionMs?.coerceAtLeast(0) ?: 0L
    fun selected(line: Int, index: Int): PreviewEpisodeSelection {
        val episodes = lines[line].episodeList
        if (current?.completed == true) {
            val next = if (index < episodes.lastIndex) index + 1 else index
            return PreviewEpisodeSelection(line, episodes, next, 0L)
        }
        return PreviewEpisodeSelection(line, episodes, index, position)
    }
    if (current == null) return selected(default, 0)
    if (current.episodeId.isNotBlank()) {
        lines.forEachIndexed { i, line ->
            val index = line.episodeList.indexOfFirst { it.episodeId == current.episodeId }
            if (index >= 0) return selected(i, index)
        }
    }
    // Providers can reissue episode identifiers. Prefer labels over list positions
    // so a newly inserted special does not shift the saved episode.
    val order = listOf(default) + lines.indices.filter { it != default }
    if (current.episodeLabel.isNotBlank()) {
        val number = favoriteEpisodeNumber(current.episodeLabel)
        for (i in order) {
            val index = lines[i].episodeList.indexOfFirst { it.episode == current.episodeLabel }
            if (index >= 0) return selected(i, index)
        }
        if (number > 0) for (i in order) {
            val index = lines[i].episodeList.indexOfFirst { favoriteEpisodeNumber(it.episode) == number }
            if (index >= 0) return selected(i, index)
        }
    }
    return current.episodeIndex.takeIf { it in lines[default].episodeList.indices }?.let { selected(default, it) }
}
