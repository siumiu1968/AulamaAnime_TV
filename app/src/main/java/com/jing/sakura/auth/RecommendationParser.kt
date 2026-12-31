package com.jing.sakura.auth

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimePageData
import com.jing.sakura.http.isEnglishCover
import com.jing.sakura.http.posterBackups
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import java.net.URLDecoder

object RecommendationParser {
    fun parse(body: String): List<AnimeData> {
        val root = JsonParser.parseString(body).asJsonObject
        val recommendations = root.getAsJsonArray("recommendations") ?: return emptyList()
        return parseItems(recommendations)
    }

    /**
     * Parses only the website search result list. Related titles and personal
     * recommendations are deliberately ignored because the TV search screen
     * has a compact, result-only layout.
     */
    fun parseSearchPage(body: String, requestedPage: Int): AnimePageData {
        val root = JsonParser.parseString(body).asJsonObject
        val items = parseItems(root.getAsJsonArray("items") ?: emptyList())
        return AnimePageData(
            page = requestedPage.coerceAtLeast(1),
            hasNextPage = root.get("hasNextPage")
                ?.takeUnless(JsonElement::isJsonNull)
                ?.asBoolean
                ?: false,
            animeList = items
        )
    }

    internal fun parseItems(items: Iterable<JsonElement>): List<AnimeData> =
        items.mapNotNull { element ->
            val item = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            mapItem(item)
        }.distinctBy(AnimeData::id)

    internal fun mapItem(
        item: JsonObject,
        idKeys: List<String> = listOf("id", "animeId", "vod_id"),
        titleKeys: List<String> = listOf("title", "animeTitle", "name", "vod_name"),
        episodeKeys: List<String> = listOf(
            "currentEpisode", "episodeLabel", "subtitle", "status", "remarks", "vod_remarks"
        )
    ): AnimeData? {
        val id = idKeys.firstNotNullOfOrNull { item.string(it).takeIf(String::isNotBlank) }.orEmpty()
        val title = titleKeys.firstNotNullOfOrNull { item.string(it).takeIf(String::isNotBlank) }.orEmpty()
        if (id.isBlank() || title.isBlank()) return null
        // The web API can return a category in sourceTypeId. Only a full AniList/MAL pair identifies an English title.
        val pair = EnglishSource.pair(id)
        val english = pair != null
        val currentEpisode = episodeKeys
            .firstNotNullOfOrNull { item.string(it).takeIf(String::isNotBlank) }
            .orEmpty()
        val poster = normalizePoster(
            listOf("poster", "pic", "vod_pic")
                .firstNotNullOfOrNull { item.string(it).takeIf(String::isNotBlank) }
                .orEmpty()
        )
        // The catalogue's verified pair owns the artwork order, including cross-year premieres.
        // A partial history record can still keep its own image, never another season's alternatives.
        val shared = pair != null && item.get("anilistId")?.takeIf { it.isJsonPrimitive }?.asString == pair.first.toString() &&
            item.get("malId")?.takeIf { it.isJsonPrimitive }?.asString == pair.second.toString()
        val alternatives = if (shared) {
            val candidates = buildList {
                item.get("originalPoster")?.takeIf { it.isJsonPrimitive }?.let { add(normalizePoster(it.asString)) }
                item.get("posterAlternates")?.takeIf { it.isJsonArray }?.asJsonArray?.take(12)
                    ?.filter { it.isJsonPrimitive }?.forEach { add(normalizePoster(it.asString)) }
            }
            posterBackups(poster, candidates).orEmpty()
        } else emptyList()
        val imageUrl = when {
            poster.isBlank() -> alternatives.firstOrNull().orEmpty()
            isEnglishCover(poster) -> alternatives.firstOrNull { !isEnglishCover(it) } ?: poster
            else -> poster
        }
        val description = listOf(
            "summary", "description", "synopsis", "blurb", "vod_blurb", "vod_content", "content"
        )
            .firstNotNullOfOrNull { item.string(it).takeIf(String::isNotBlank) }
            .orEmpty()
        return AnimeData(
            id = id,
            url = if (english) "" else "$CYCANI_API_BASE/video/info/$id",
            title = title,
            currentEpisode = item.releasedStatus(id, currentEpisode),
            imageUrl = imageUrl,
            posterAlternates = if (imageUrl == poster) alternatives.ifEmpty { null }
                else posterBackups(imageUrl, listOf(poster) + alternatives),
            description = description,
            tags = item.tags(),
            sourceId = if (english) EnglishSource.ID else CycaniSource.SOURCE_ID,
            year = listOf("year", "releaseYear", "release_year", "vod_year")
                .firstNotNullOfOrNull { item.string(it).takeIf(String::isNotBlank) }
                .orEmpty(),
            rating = listOf("bangumiRating", "anilistRating", "rating", "providerRating")
                .firstNotNullOfOrNull { key -> item.string(key).toDoubleOrNull()?.takeIf { it > 0 && it <= 10 } }
                ?.let { String.format(java.util.Locale.ROOT, "%.1f", it) }.orEmpty(),
            favoriteAddedAtEpochMs = CloudTimestamp.parseEpochMs(
                item.string("addedAt").ifBlank { item.string("updatedAt") }
            )
        )
    }

    internal fun JsonObject.tags(): String {
        val tags = get("tags") ?: get("class") ?: get("vod_class") ?: return ""
        return if (tags.isJsonArray) {
            tags.asJsonArray.mapNotNull { it.takeUnless(JsonElement::isJsonNull)?.asString }.joinToString("、")
        } else {
            tags.asString
        }
    }

    internal fun JsonObject.string(key: String): String =
        get(key)?.takeUnless(JsonElement::isJsonNull)?.asString.orEmpty()

    internal fun normalizePoster(value: String): String {
        val proxyMarker = "/anime/api/image?url="
        val markerIndex = value.indexOf(proxyMarker)
        if (markerIndex < 0) return value
        val encoded = value.substring(markerIndex + proxyMarker.length).substringBefore('&')
        return runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(value)
    }

    private const val CYCANI_API_BASE = "https://pc.cycback.org"
}
