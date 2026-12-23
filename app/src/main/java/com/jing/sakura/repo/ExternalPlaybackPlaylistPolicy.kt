package com.jing.sakura.repo

import com.jing.sakura.auth.AulamaPlaybackProvider

internal data class ExternalPlaybackEpisodeSpec(
    val catalogAnimeId: String,
    val index: Int,
    val label: String
)

internal data class ExternalPlaybackPlaylistSpec(
    val providerId: String,
    val displayName: String,
    val episodes: List<ExternalPlaybackEpisodeSpec>
)

internal object ExternalPlaybackPlaylistPolicy {
    private val episodeNumber = Regex("""[0-9]{1,4}(?:\.[0-9]+)?""")
    private val orderedProviders = listOf(
        "girigiri_cht" to "gg線路（繁中）",
        "girigiri_chs" to "gg線路（簡中）",
        "xifan" to "xf線路",
        "sakura" to "後備 A",
        "age" to "後備 B"
    )

    fun playlists(
        catalogAnimeId: String,
        providers: List<AulamaPlaybackProvider>,
        canonicalEpisodeLabels: List<String>,
        providerEpisodeLabels: Map<String, List<String>> = emptyMap()
    ): List<ExternalPlaybackPlaylistSpec> {
        if (catalogAnimeId.isBlank()) return emptyList()
        val providersById = providers.associateBy { it.id }
        return orderedProviders.mapNotNull { (providerId, displayName) ->
            val provider = providersById[providerId]?.takeIf { it.available }
                ?: return@mapNotNull null
            val episodeCount = provider.episodeCount.takeIf { it > 0 } ?: when {
                providerId.startsWith("girigiri_") || providerId == "xifan" -> return@mapNotNull null
                else -> canonicalEpisodeLabels.size
            }
            val labels = providerEpisodeLabels[providerId]?.takeIf { it.size == episodeCount }
            ExternalPlaybackPlaylistSpec(
                providerId = providerId,
                displayName = displayName,
                episodes = (0 until episodeCount).map { episodeIndex ->
                    ExternalPlaybackEpisodeSpec(
                        catalogAnimeId = catalogAnimeId,
                        index = episodeIndex,
                        label = labels?.get(episodeIndex)?.takeIf { it.isNotBlank() }?.let { label ->
                            if (label.matches(episodeNumber)) "第${label}集" else label
                        } ?: canonicalEpisodeLabels.getOrNull(episodeIndex)
                            ?: "第${episodeIndex + 1}集"
                    )
                }
            )
        }
    }
}
