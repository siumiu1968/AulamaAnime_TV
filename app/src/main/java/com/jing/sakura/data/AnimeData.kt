package com.jing.sakura.data

data class AnimeData(
    val id:String,
    val url: String,
    val title: String,
    val currentEpisode: String = "",
    val imageUrl: String = "",
    val description: String = "",
    val tags: String = "",
    val sourceId:String,
    val year: String = "",
    val newEpisodeBadge: String = "",
    val favoriteAddedAtEpochMs: Long = 0L,
    val rating: String = "",
    // Ordered public covers for this edition only. Old disk entries have no alternatives.
    val posterAlternates: List<String>? = null,
    // A weekly broadcast can be ahead of or behind the episodes available here.
    val scheduledLabel: String? = null
)
