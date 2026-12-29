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
    val upcoming: Boolean = false
) {
    val hasEpisodes: Boolean get() = playLists.any { it.episodeList.isNotEmpty() }
}
