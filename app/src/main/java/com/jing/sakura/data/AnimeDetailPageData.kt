package com.jing.sakura.data

data class AnimeDetailPageData(
    val animeId: String,
    val animeName: String,
    val description: String,
    val imageUrl: String,
    val defaultPlayListIndex: Int = 0,
    val playLists: List<AnimePlayList>,
    val otherAnimeList: List<AnimeData> = listOf(),
    val infoList: List<String> = emptyList(),
    val lastPlayEpisodePosition: Pair<Int, Int> = Pair(0, 0),
    // Unknown for older cache entries. This is the show's airing state, independent of watch history.
    val seriesFinished: Boolean? = null,
    // A finished title can also have no available streams. Only an explicit announcement is upcoming.
    val upcoming: Boolean = false,
    // Public per-line availability only. Older cache entries have no release snapshot.
    val englishRelease: EnglishRelease? = null,
    val posterAlternates: List<String>? = null
) {
    val hasEpisodes: Boolean get() = playLists.any { it.episodeList.isNotEmpty() }
}

data class EnglishRelease(val count: Int, val preferredServer: Int, val lines: List<Line>) {
    data class Line(val size: Int, val gaps: Set<Int>) {
        operator fun contains(index: Int) = index in 0 until size && index !in gaps
    }

    companion object {
        val Pending = EnglishRelease(0, 0, List(2) { Line(0, emptySet()) })
    }
}
