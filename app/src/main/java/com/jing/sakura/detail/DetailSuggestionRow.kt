package com.jing.sakura.detail

import com.jing.sakura.data.AnimeData

internal data class DetailSuggestionRow(
    val items: List<AnimeData>,
    val forYou: Boolean,
    val selected: AnimeData? = null
)

internal fun detailSuggestionRow(
    related: List<AnimeData>,
    picks: List<AnimeData>,
    browsing: DetailSuggestionRow?
): DetailSuggestionRow = when {
    // Keep the current rail under the remote until the viewer leaves it, unless its owner changed.
    browsing != null && (!browsing.forYou || browsing.items == picks) -> browsing
    related.isNotEmpty() -> DetailSuggestionRow(related, forYou = false)
    else -> DetailSuggestionRow(picks, forYou = true)
}
