package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayListEpisode

/** Playback always follows the source's canonical episode sequence, never the UI display order. */
internal object EpisodePlaybackSequencePolicy {
    fun indexOfEpisode(episodes: List<AnimePlayListEpisode>, episodeId: String): Int =
        episodes.indexOfFirst { it.episodeId == episodeId }

    fun nextIndex(currentIndex: Int, size: Int): Int? =
        if (currentIndex in 0 until size && currentIndex < size - 1) currentIndex + 1 else null

    fun previousIndex(currentIndex: Int, size: Int): Int? =
        if (currentIndex in 1 until size) currentIndex - 1 else null
}
