package com.jing.sakura.home

import com.jing.sakura.auth.favoriteEpisodeNumber
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.room.VideoHistoryEntity
import com.jing.sakura.player.EnglishStream
import com.jing.sakura.player.PlaybackSourceFallbackPolicy
import com.jing.sakura.player.PlaybackCompletionPolicy
import com.jing.sakura.player.PlaybackLinePreference

internal data class PreviewEpisodeSelection(
    val playlistIndex: Int,
    val playlist: List<AnimePlayListEpisode>,
    val playIndex: Int,
    val startPositionMs: Long,
    val resumeSourceEpisodeId: String? = null
) {
    val episode get() = playlist[playIndex]
}

/** A stale cloud snapshot must not undo a more recent local pause. */
internal fun previewEpisode(
    detail: AnimeDetailPageData,
    remote: HeroPreviewHistory?,
    local: VideoHistoryEntity?,
    preference: PlaybackLinePreference = PlaybackLinePreference.AUTO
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
        val completed = current?.completed == true
        val target = if (completed && index < episodes.lastIndex) index + 1 else index
        val start = if (completed) 0L else position
        val pick = preference.pick(lines, current?.let { episodes[target] })
        return if (pick == null || pick.playlistIndex == line) PreviewEpisodeSelection(line, episodes, target, start)
        else PreviewEpisodeSelection(pick.playlistIndex, lines[pick.playlistIndex].episodeList, pick.episodeIndex, start)
    }
    if (current == null) return selected(default, 0)
    if (current.episodeId.isNotBlank()) {
        EnglishStream.decode(current.episodeId)?.let { saved ->
            if (saved.showId != detail.animeId) return null
            val match = PlaybackSourceFallbackPolicy.subtitleSelection(lines, saved) ?: return null
            return selected(match.playlistIndex, match.episodeIndex).copy(
                resumeSourceEpisodeId = current.episodeId.takeUnless { current.completed }
            )
        }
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

/**
 * Returns the primary selection followed by matching episodes from alternative playlists
 * (by exact label, then episode number, then index) so previews can switch lines if the
 * primary line fails without jumping to a different episode.
 */
internal fun previewCandidates(
    detail: AnimeDetailPageData,
    primary: PreviewEpisodeSelection
): List<PreviewEpisodeSelection> {
    val lines = detail.playLists
    EnglishStream.decode(primary.episode.episodeId)?.let { saved ->
        if (saved.showId != detail.animeId) return emptyList()
        val start = PlaybackSourceFallbackPolicy.subtitleSelection(lines, saved) ?: return emptyList()
        val episode = lines[start.playlistIndex].episodeList[start.episodeIndex]
        val backups = PlaybackSourceFallbackPolicy.candidates(lines, start.playlistIndex, episode)
        return (listOf(start) + backups).map {
            PreviewEpisodeSelection(it.playlistIndex, lines[it.playlistIndex].episodeList, it.episodeIndex,
                primary.startPositionMs, primary.resumeSourceEpisodeId ?: primary.episode.episodeId)
        }
    }
    if (lines.size <= 1) return listOf(primary)
    val result = ArrayList<PreviewEpisodeSelection>(lines.size)
    result.add(primary)
    val targetLabel = primary.episode.episode.trim()
    val targetNumber = if (targetLabel.isNotBlank()) favoriteEpisodeNumber(targetLabel) else 0
    for (i in lines.indices) {
        if (i == primary.playlistIndex) continue
        val episodes = lines[i].episodeList
        if (episodes.isEmpty()) continue
        val indexFallback = primary.playIndex.takeIf { idx ->
            if (idx !in episodes.indices) return@takeIf false
            if (targetNumber <= 0) return@takeIf true
            val candidateNum = favoriteEpisodeNumber(episodes[idx].episode)
            candidateNum <= 0 || candidateNum == targetNumber
        }
        val matchIndex = when {
            targetLabel.isNotBlank() -> episodes.indexOfFirst { it.episode.trim() == targetLabel }
                .takeIf { it >= 0 }
                ?: targetNumber.takeIf { it > 0 }?.let { num ->
                    episodes.indexOfFirst { favoriteEpisodeNumber(it.episode) == num }.takeIf { it >= 0 }
                }
                ?: indexFallback
            else -> indexFallback
        }
        if (matchIndex != null) {
            result.add(PreviewEpisodeSelection(i, episodes, matchIndex, primary.startPositionMs))
        }
    }
    return result
}
