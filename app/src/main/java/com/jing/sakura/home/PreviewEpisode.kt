package com.jing.sakura.home

import com.jing.sakura.auth.PlaybackProviderParser
import com.jing.sakura.auth.SharedEpisodeRoute
import com.jing.sakura.auth.historyRoute
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.history.LOCAL_PAIR_PREFIX
import com.jing.sakura.history.localPairRoute
import com.jing.sakura.room.VideoHistoryEntity
import com.jing.sakura.player.EnglishStream
import com.jing.sakura.player.PlaybackSourceFallbackPolicy
import com.jing.sakura.player.PlaybackCompletionPolicy
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.repo.EnglishEditions
import com.jing.sakura.repo.EnglishSource

internal data class PreviewEpisodeSelection(
    val playlistIndex: Int,
    val playlist: List<AnimePlayListEpisode>,
    val playIndex: Int,
    val startPositionMs: Long,
    val resumeSourceEpisodeId: String? = null,
    val pinned: Boolean = false
) {
    val episode get() = playlist[playIndex]
}

/** Look for the next released regular episode, not the next slot (which can be a recap or OVA). */
private fun List<AnimePlayListEpisode>.successor(index: Int): Int? {
    val current = this[index]
    val stream = EnglishStream.decode(current.episodeId)
    val number = PlaybackSourceFallbackPolicy.episodeKey(current.episode).toIntOrNull()
    if (number == null) {
        // Only these known cuts use consecutive media files instead of regular episode numbers.
        if (stream == null || !(EnglishEditions.splitMovie(stream) ||
            stream.backupDoubleBills > 0 && stream.server == 2 || stream.aniId == 9055 && stream.malId == 9055)) return null
        return (index + 1).takeIf { getOrNull(it)?.episodeId == stream.copy(number = stream.number + 1).id }
    }
    if (number !in 0..9999) return null
    for (i in index + 1..lastIndex) {
        val episode = this[i]
        val candidate = PlaybackSourceFallbackPolicy.episodeKey(episode.episode).toIntOrNull() ?: continue
        if (candidate != number + 1 || episode.episodeId.isBlank()) return null
        if (stream != null) {
            val next = EnglishStream.decode(episode.episodeId) ?: return null
            if (next.showId != stream.showId || next.server != stream.server || next.dub ||
                next.number <= stream.number) return null
        }
        return i
    }
    return null
}

// Only a confirmed pair of ordinary, adjacent episodes can extend an exhausted English line.
private fun AnimePlayList.nextAfter(watched: AnimePlayListEpisode): Int? {
    fun regular(episode: AnimePlayListEpisode) = EnglishStream.decode(episode.episodeId)?.takeIf {
        !it.dub && !EnglishEditions.requiresEditionKey(it) &&
            PlaybackSourceFallbackPolicy.episodeKey(episode.episode) == it.number.toString()
    }
    val source = regular(watched) ?: return null
    val match = PlaybackSourceFallbackPolicy.matchingEpisode(this, watched) ?: return null
    val anchor = regular(episodeList[match])?.takeIf { it.server != source.server } ?: return null
    val next = episodeList.successor(match)?.takeIf { it == match + 1 } ?: return null
    val candidate = regular(episodeList[next]) ?: return null
    if (candidate != anchor.copy(number = anchor.number + 1)) return null
    return next.takeIf { PlaybackSourceFallbackPolicy.matchingEpisode(this, episodeList[next]) == next }
}

/** A stale cloud snapshot must not undo a more recent local pause. */
internal fun previewEpisode(
    detail: AnimeDetailPageData,
    remote: HeroPreviewHistory?,
    local: VideoHistoryEntity?,
    preference: PlaybackLinePreference = PlaybackLinePreference.AUTO,
    chosenLine: Int? = null
): PreviewEpisodeSelection? {
    val lines = detail.playLists
    val default = detail.defaultPlayListIndex.takeIf { lines.getOrNull(it)?.episodeList?.isNotEmpty() == true }
        ?: lines.indexOfFirst { it.defaultPlayList && it.episodeList.isNotEmpty() }.takeIf { it >= 0 }
        ?: lines.indexOfFirst { it.episodeList.isNotEmpty() }.takeIf { it >= 0 } ?: return null
    val current = if (local != null && (remote == null || local.updateTime > remote.updatedAtMs)) {
        // Only the verified provider and physical slot can own this projected playhead.
        // A stale or damaged marker must never fall through to the generic label search.
        val route = if (local.episodeId.startsWith(LOCAL_PAIR_PREFIX)) {
            local.localPairRoute(detail) ?: return null
        } else null
        HeroPreviewHistory(local.animeId, local.sourceId, local.episodeId,
            if (local.episodeId.startsWith("cloud:")) local.episodeId.substringAfter(':').toIntOrNull() ?: -1 else -1,
            local.lastPlayTime,
            local.updateTime, local.lastEpisodeName,
            PlaybackCompletionPolicy.isComplete(local.lastPlayTime, local.videoDuration), route = route,
            playbackProvider = historyRoute(detail.animeId, local.episodeId, local.episodeIndex)?.provider)
    } else remote
    val position = current?.positionMs?.coerceAtLeast(0) ?: 0L
    fun selected(line: Int, index: Int, resumeLine: Boolean = false): PreviewEpisodeSelection {
        val episodes = lines[line].episodeList
        val completed = current?.completed == true
        val next = if (completed) episodes.successor(index) else null
        val target = next ?: index
        val start = if (completed) 0L else position
        val base = PreviewEpisodeSelection(line, episodes, target, start)
        if (current?.completed == true && index == episodes.lastIndex && line != default && chosenLine == null &&
            preference == PlaybackLinePreference.AUTO && !current.guardedNext && current.pairedNext == null &&
            current.episodeId == episodes[index].episodeId) {
            if (current.episodeLabel.isNotBlank() && PlaybackSourceFallbackPolicy.episodeKey(current.episodeLabel) !=
                PlaybackSourceFallbackPolicy.episodeKey(episodes[index].episode)) return base
            val other = lines[default]
            val continuation = other.nextAfter(episodes[index]) ?: return base
            return PreviewEpisodeSelection(default, other.episodeList, continuation, 0L)
        }
        val choice = if (chosenLine == null && !resumeLine) {
            preference.pick(lines, episodes[target].takeIf { current != null }, detail.animeId)
        } else null
        // Details and previews must agree when GG Traditional lacks this episode.
        if (chosenLine == null && choice == null && !resumeLine && preference == PlaybackLinePreference.GG_TRADITIONAL) {
            val fallback = previewCandidates(detail, base, preference).firstOrNull() ?: return base
            if (!completed || next != null || fallback.playlistIndex == line) return fallback
            val successor = fallback.playlist.successor(fallback.playIndex) ?: return fallback
            return fallback.copy(playIndex = successor)
        }
        val preferred = chosenLine ?: choice?.playlistIndex ?: return base
        if (preferred == line) return base
        val other = lines.getOrNull(preferred)?.takeIf { it.episodeList.isNotEmpty() } ?: return base
        val match = when {
            choice != null -> choice.episodeIndex
            current == null -> 0
            else -> PlaybackSourceFallbackPolicy.matchingEpisode(other, episodes[target])
        }
        if (match != null) {
            // One provider may already have released the successor while the saved line hasn't.
            val alternate = if (completed && next == null) other.episodeList.successor(match) ?: match else match
            return PreviewEpisodeSelection(preferred, other.episodeList, alternate, start)
        }
        // A manual change stays on that line. A missing successor replays the watched episode.
        if (chosenLine != null && next != null) {
            val replay = PlaybackSourceFallbackPolicy.matchingEpisode(other, episodes[index])
            if (replay != null) return PreviewEpisodeSelection(preferred, other.episodeList, replay, 0L)
        }
        return base
    }
    if (current == null) return selected(default, 0)
    if (animeIdentity(current.animeId) != animeIdentity(detail.animeId)) return null
    current.route?.let { route ->
        if (current.animeId != detail.animeId) return null
        val saved = verifiedSelection(detail, route) ?: return null
        if (!current.completed) return saved.copy(startPositionMs = position)
        current.pairedNext?.let { return verifiedSelection(detail, it) ?: saved }
        // A null successor explicitly rules out walking into a recap or another cut.
        if (current.guardedNext) return saved
        return saved.copy(playIndex = saved.playlist.successor(route.index) ?: route.index)
    }
    // A web checkpoint can carry an opaque ID, and a TV ID can change when the catalogue
    // is refreshed. Match the provider and episode together before consulting the default line.
    if (EnglishSource.pair(detail.animeId) == null) {
        val provider = current.playbackProvider
            ?: historyRoute(detail.animeId, current.episodeId, current.episodeIndex)?.provider
            ?: local?.takeIf {
                it.updateTime == current.updatedAtMs && it.sourceId == current.sourceId &&
                    animeIdentity(it.animeId) == animeIdentity(detail.animeId) &&
                    current.episodeLabel.isNotBlank() && PlaybackSourceFallbackPolicy.episodeKey(it.lastEpisodeName) ==
                    PlaybackSourceFallbackPolicy.episodeKey(current.episodeLabel)
            }?.let { historyRoute(detail.animeId, it.episodeId, it.episodeIndex)?.provider }
        if (provider != null && provider in PlaybackProviderParser.EXTERNAL_PROVIDERS) {
            val key = PlaybackSourceFallbackPolicy.episodeKey(current.episodeLabel)
            val matches = lines.mapIndexedNotNull { line, list ->
                val episodes = list.episodeList
                val slot = if (key.isBlank()) current.episodeIndex else {
                    episodes.indices.singleOrNull { PlaybackSourceFallbackPolicy.episodeKey(episodes[it].episode) == key }
                        ?: return@mapIndexedNotNull null
                }
                val id = episodes.getOrNull(slot)?.episodeId ?: return@mapIndexedNotNull null
                if (historyRoute(detail.animeId, id, slot)?.provider == provider) line to slot else null
            }
            matches.singleOrNull()?.let { (line, slot) -> return selected(line, slot, resumeLine = true) }
            // A slot alone cannot identify the same episode on another provider.
            if (key.isBlank()) return null
        }
    }
    if (current.episodeId.isNotBlank()) {
        EnglishStream.decode(current.episodeId)?.let { saved ->
            if (saved.showId != detail.animeId) return null
            val match = PlaybackSourceFallbackPolicy.subtitleSelection(lines, saved) ?: return null
            return selected(match.playlistIndex, match.episodeIndex).copy(
                resumeSourceEpisodeId = current.episodeId.takeUnless { current.completed }
            )
        }
        if (EnglishSource.pair(detail.animeId) != null) return null
        val savedKey = PlaybackSourceFallbackPolicy.episodeKey(current.episodeLabel)
        lines.forEachIndexed { i, line ->
            val index = line.episodeList.indexOfFirst { it.episodeId == current.episodeId }
            if (index < 0) return@forEachIndexed
            // A provider can reuse the same physical slot after inserting a recap.
            val actual = line.episodeList[index]
            if (savedKey.isBlank() || PlaybackSourceFallbackPolicy.episodeKey(actual.episode) == savedKey) {
                // Older Room records can predate the separate episodeIndex column.
                val route = historyRoute(detail.animeId, actual.episodeId, index)
                return selected(i, index, resumeLine = route?.provider in PlaybackProviderParser.EXTERNAL_PROVIDERS)
            }
            val shifted = line.episodeList.indexOfFirst {
                PlaybackSourceFallbackPolicy.episodeKey(it.episode) == savedKey
            }
            if (shifted >= 0) return selected(i, shifted)
        }
    }
    if (EnglishSource.pair(detail.animeId) != null) return null
    // Providers can reissue episode identifiers. Prefer labels over list positions
    // so a newly inserted special does not shift the saved episode.
    val order = listOf(default) + lines.indices.filter { it != default }
    if (current.episodeLabel.isNotBlank()) {
        val key = PlaybackSourceFallbackPolicy.episodeKey(current.episodeLabel)
        for (i in order) {
            val index = lines[i].episodeList.indexOfFirst { it.episode == current.episodeLabel }
            if (index >= 0) return selected(i, index)
        }
        if (key.isNotBlank()) for (i in order) {
            val index = lines[i].episodeList.indexOfFirst { PlaybackSourceFallbackPolicy.episodeKey(it.episode) == key }
            if (index >= 0) return selected(i, index)
        }
        return null
    }
    return current.episodeIndex.takeIf { it in lines[default].episodeList.indices }?.let { selected(default, it) }
}

/** Projected slots are specific to a provider. Never search a different playlist by number. */
private fun verifiedSelection(detail: AnimeDetailPageData, route: SharedEpisodeRoute): PreviewEpisodeSelection? {
    if (route.index !in 0..9999) return null
    val matches = detail.playLists.mapIndexedNotNull { index, line ->
        val episode = line.episodeList.getOrNull(route.index) ?: return@mapIndexedNotNull null
        val actual = historyRoute(detail.animeId, episode.episodeId, route.index) ?: return@mapIndexedNotNull null
        if (actual.provider != route.provider) return@mapIndexedNotNull null
        if (route.section != null) {
            if (actual.section != route.section) return@mapIndexedNotNull null
        } else {
            val wanted = route.label.ifBlank { (route.index + 1).toString() }
            val number = PlaybackSourceFallbackPolicy.episodeKey(wanted).toIntOrNull()
            if (number == null) {
                if (episode.episode != wanted) return@mapIndexedNotNull null
            } else if (PlaybackSourceFallbackPolicy.episodeKey(episode.episode) != number.toString()) {
                return@mapIndexedNotNull null
            }
        }
        PreviewEpisodeSelection(index, line.episodeList, route.index, 0L, pinned = true)
    }
    return matches.singleOrNull()
}

/**
 * Returns the primary selection followed by matching episodes from alternative playlists
 * by verified identity or equivalent episode label so previews can switch lines if the
 * primary line fails without jumping to a different episode.
 */
internal fun previewCandidates(
    detail: AnimeDetailPageData,
    primary: PreviewEpisodeSelection,
    preference: PlaybackLinePreference = PlaybackLinePreference.AUTO
): List<PreviewEpisodeSelection> {
    val lines = detail.playLists
    if (primary.pinned) return listOf(primary)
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
    for (i in lines.indices) {
        if (i == primary.playlistIndex) continue
        val episodes = lines[i].episodeList
        val matchIndex = PlaybackSourceFallbackPolicy.matchingEpisode(lines[i], primary.episode)
        if (matchIndex != null && episodes[matchIndex].episodeId.isNotBlank()) {
            result.add(PreviewEpisodeSelection(i, episodes, matchIndex, primary.startPositionMs))
        }
    }
    return preference.order(result, lines) { it.playlistIndex }
}
