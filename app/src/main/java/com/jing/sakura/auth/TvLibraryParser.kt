package com.jing.sakura.auth

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.UpdateTimeLine
import com.jing.sakura.player.EnglishStream
import com.jing.sakura.repo.EnglishSource

object TvLibraryParser {
    fun parseTheaterItems(body: String): List<AnimeData> {
        val root = JsonParser.parseString(body).asJsonObject
        return RecommendationParser.parseItems(root.array("theaterItems"))
    }

    fun parseHome(body: String, weekday: Int): TvHomePayload {
        val root = JsonParser.parseString(body).asJsonObject
        val recommendations = RecommendationParser.parseItems(root.array("recommendations"))
        val theaterItems = RecommendationParser.parseItems(root.array("theaterItems"))
        val todayItems = root.array("days")
            .mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .firstOrNull { it.get("day")?.asInt == weekday }
            ?.let { RecommendationParser.parseItems(it.array("items")) }
            .orEmpty()
        return TvHomePayload(
            recommendations = recommendations,
            todayUpdates = todayItems,
            theaterItems = theaterItems,
            schedule = parseSchedule(body, (weekday - 1).coerceIn(0, 6))
        )
    }

    fun parseSchedule(body: String, currentDayIndex: Int): UpdateTimeLine {
        val root = JsonParser.parseString(body).asJsonObject
        val itemsByDay = root.array("days")
            .mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .associateBy { it.primitiveString("day").toIntOrNull() ?: -1 }
        val labels = listOf("週一", "週二", "週三", "週四", "週五", "週六", "週日")
        return UpdateTimeLine(
            current = currentDayIndex.coerceIn(labels.indices),
            timeline = labels.mapIndexed { index, label ->
                label to RecommendationParser.parseItems(
                    itemsByDay[index + 1]?.array("items") ?: JsonArray()
                )
            }
        )
    }

    fun parseFavorites(body: String): List<AnimeData> {
        val root = JsonParser.parseString(body).asJsonObject
        return RecommendationParser.parseItems(root.array("items"))
    }

    fun parseHistory(body: String): List<AnimeData> {
        return parseHistoryItems(body).map(TvHistoryItem::anime)
    }

    fun parseHistoryItems(body: String): List<TvHistoryItem> {
        val root = runCatching { JsonParser.parseString(body) }
            .getOrNull()
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?: return emptyList()
        return root.array("items").mapNotNull { element ->
            val item = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            val anime = runCatching {
                RecommendationParser.mapItem(
                    item = item,
                    idKeys = listOf("animeId", "id"),
                    titleKeys = listOf("title", "animeTitle"),
                    episodeKeys = listOf("episodeLabel", "currentEpisode", "subtitle")
                )
            }.getOrNull() ?: return@mapNotNull null
            val episodeId = item.primitiveString("episodeId")
            // A legacy dub record may have no label or index. Keep its original key for history matching.
            val episodeIndex = EnglishStream.decode(episodeId)?.takeIf { it.showId == anime.id }
                ?.number?.minus(1) ?: item.nonNegativeInt("episodeIndex")
            TvHistoryItem(
                animeId = item.primitiveString("animeId").ifBlank { anime.id },
                anime = anime,
                episodeId = episodeId,
                episodeLabel = item.primitiveString("episodeLabel").ifBlank {
                    if (anime.sourceId == EnglishSource.ID) "Ep ${episodeIndex + 1}" else ""
                },
                episodeIndex = episodeIndex,
                episodeCount = item.nonNegativeInt("availableEpisodeCount").takeIf { it > 0 }
                    ?: item.nonNegativeInt("episodeCount"),
                currentTimeSeconds = item.nonNegativeDouble("currentTime"),
                durationSeconds = item.nonNegativeDouble("duration"),
                completed = item.boolean("completed"),
                sourceTypeId = item.primitiveString("sourceTypeId"),
                updatedAt = item.primitiveString("updatedAt"),
                updatedAtEpochMs = CloudTimestamp.parseEpochMs(item.primitiveString("updatedAt")),
                viewedEpisodeIndexes = item.episodeProgressIndexes(),
                episodeProgress = item.episodeProgressRatios()
            )
        }
            .sortedByDescending(TvHistoryItem::updatedAtEpochMs)
            .distinctBy { it.anime.id }
    }

    fun parseAnimeDetail(body: String): TvAnimeDetailPayload {
        val root = runCatching { JsonParser.parseString(body) }
            .getOrNull()
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?: return TvAnimeDetailPayload()
        val item = root.get("item")
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?: root
        val catalogItem = runCatching { RecommendationParser.mapItem(item) }.getOrNull()
        val episodeLabels = item.array("episodes")
            .mapNotNull { element ->
                val episode = element.takeIf(JsonElement::isJsonObject)?.asJsonObject
                    ?: return@mapNotNull null
                episode.primitiveString("label")
                    .ifBlank { episode.primitiveString("title") }
                    .takeIf(String::isNotBlank)
            }
            .distinct()
            .take(5_000)
        val providerEpisodeCounts = linkedMapOf<String, Int>()
        item.objectOrNull("providerEpisodeCounts")
            ?.entrySet()
            .orEmpty()
            .forEach { (providerId, count) ->
                if (providerId in DETAIL_PROVIDER_IDS && count.isJsonPrimitive) {
                    providerEpisodeCounts[providerId] =
                        count.asString.toIntOrNull().orZeroEpisodeCount()
                }
            }
        item.array("playLists")
            .mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .forEach { playList ->
                val providerId = playList.primitiveString("code").trim().lowercase()
                if (providerId in DETAIL_PROVIDER_IDS) {
                    val count = playList.primitiveString("count")
                        .toIntOrNull()
                        .orZeroEpisodeCount()
                    providerEpisodeCounts[providerId] = maxOf(
                        providerEpisodeCounts[providerId] ?: 0,
                        count
                    )
                }
            }
        // The detail response lists the primary streams in playLists. The snapshot
        // carries independent counts for the backup streams, including shorter runs.
        item.array("playbackProviders").forEach { element ->
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@forEach
            val id = row.primitiveString("id").trim().lowercase()
            if (id != "sakura" && id != "age") return@forEach
            val count = row.primitiveString("episodeCount").toIntOrNull().orZeroEpisodeCount()
            if (row.boolean("available") && !row.boolean("pending") && count > 0) {
                providerEpisodeCounts[id] = count
            } else {
                providerEpisodeCounts.remove(id)
            }
        }
        val labelsByProvider = item.objectOrNull("providerEpisodeLabels")
        val providerEpisodeLabels = providerEpisodeCounts.mapNotNull { (id, count) ->
            val labels = labelsByProvider?.array(id) ?: return@mapNotNull null
            if (labels.size() != count || count == 0) return@mapNotNull null
            id to labels.map { it.takeIf(JsonElement::isJsonPrimitive)?.asString?.trim().orEmpty() }
        }.toMap()
        val info = item.objectOrNull("info")
        val completion = item.objectOrNull("completion")
        return TvAnimeDetailPayload(
            catalogItem = catalogItem,
            episodeLabels = episodeLabels,
            cycaniPlayLists = parseCycaniPlayLists(item),
            providerEpisodeCounts = providerEpisodeCounts,
            providerEpisodeLabels = providerEpisodeLabels,
            infoList = buildList {
                addInfo("地區", info?.primitiveString("area").orEmpty())
                addInfo("演員", info?.primitiveString("actor").orEmpty())
                addInfo("導演", info?.primitiveString("director").orEmpty())
                addInfo("編劇", info?.primitiveString("writer").orEmpty())
            },
            related = RecommendationParser.parseItems(item.array("related")),
            recommendations = RecommendationParser.parseItems(item.array("recommendations")),
            personalizedRecommendations = item.boolean("personalizedRecommendations"),
            completion = SeriesCompletion(
                sourceStatus = completion?.primitiveString("sourceStatus").orEmpty()
                    .ifBlank { item.primitiveString("status") }
                    .ifBlank { catalogItem?.currentEpisode.orEmpty() }
                    .trim(),
                finished = completion?.boolean("finished") == true,
                sourceUpdatedAtEpochMs = CloudTimestamp.parseEpochMs(
                    completion?.primitiveString("sourceUpdatedAt").orEmpty()
                ),
                expectedEpisodes = completion?.primitiveString("expectedEpisodes")
                    ?.toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it > 0.0 }
                    ?.toInt()
                    ?: 0
            )
        )
    }

    private fun parseCycaniPlayLists(item: JsonObject): List<TvCycaniPlayList> {
        val episodesBySource = item.array("episodes")
            .mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .filter { it.primitiveString("webSectionId").matches(CYCANI_SECTION_ID) }
            .take(5_000)
            .groupBy { it.primitiveString("webSourceCode").ifBlank { "cycani" } }
        val lines = item.array("playLists")
            .mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .associateByTo(linkedMapOf()) { it.primitiveString("code") }
        val orderedCodes = (lines.keys + episodesBySource.keys).distinct()
        return orderedCodes.mapNotNull { code ->
            val rows = episodesBySource[code].orEmpty()
            val episodes = rows.mapIndexed { index, episode ->
                TvCycaniEpisode(
                    sectionId = episode.primitiveString("webSectionId"),
                    label = episode.primitiveString("label")
                        .ifBlank { episode.primitiveString("title") }
                        .ifBlank { "第${index + 1}集" }
                )
            }.distinctBy(TvCycaniEpisode::sectionId)
            episodes.takeIf(List<TvCycaniEpisode>::isNotEmpty)?.let {
                TvCycaniPlayList(
                    sourceCode = code,
                    name = lines[code]?.primitiveString("name").orEmpty()
                        .ifBlank { rows.first().primitiveString("sourceLine") }
                        .ifBlank { code },
                    episodes = it
                )
            }
        }
    }

    /** Only an authoritative empty result means zero. A missing or malformed score is unknown. */
    fun viewerRating(body: String, animeId: String): Int? {
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
        if ((root.has("ok") && !root.boolean("ok")) || root.get("items")?.isJsonArray != true) return null
        val wanted = normalizedRatingId(animeId)
        if (wanted.isEmpty()) return null
        for (entry in root.array("items")) {
            if (!entry.isJsonObject) return null
            val item = entry.asJsonObject
            val id = normalizedRatingId(item.primitiveString("animeId"))
            if (id.isEmpty()) return null
            if (id == wanted) {
                val score = item.primitiveString("rating").toDoubleOrNull() ?: return null
                return score.toInt().takeIf { it in 1..5 && score == it.toDouble() }
            }
        }
        return 0
    }

    fun parseRating(body: String, animeId: String): Int? =
        viewerRating(body, animeId)?.takeIf { it > 0 }

    private fun normalizedRatingId(id: String): String = id.trim().lowercase().removePrefix("cycani:")

    private fun com.google.gson.JsonObject.array(key: String): JsonArray =
        get(key)?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: JsonArray()

    private fun JsonObject.objectOrNull(key: String): JsonObject? =
        get(key)?.takeIf(JsonElement::isJsonObject)?.asJsonObject

    private fun JsonObject.primitiveString(key: String): String =
        get(key)
            ?.takeIf(JsonElement::isJsonPrimitive)
            ?.asJsonPrimitive
            ?.asString
            .orEmpty()

    private fun JsonObject.nonNegativeDouble(key: String): Double =
        primitiveString(key)
            .toDoubleOrNull()
            ?.takeIf(Double::isFinite)
            ?.coerceAtLeast(0.0)
            ?: 0.0

    private fun JsonObject.nonNegativeInt(key: String): Int {
        val value = primitiveString(key).toDoubleOrNull() ?: return 0
        if (!value.isFinite() || value < 0.0 || value > Int.MAX_VALUE) return 0
        return value.toInt()
    }

    private fun JsonObject.boolean(key: String): Boolean =
        when (primitiveString(key).trim().lowercase()) {
            "true", "1" -> true
            else -> false
        }

    private fun JsonObject.episodeProgressIndexes(): Set<Int> =
        objectOrNull("episodeProgress")
            ?.entrySet()
            .orEmpty()
            .mapNotNull { (key, value) ->
                val nestedIndex = value
                    .takeIf(JsonElement::isJsonObject)
                    ?.asJsonObject
                    ?.primitiveString("episodeIndex")
                    ?.toIntOrNull()
                (key.toIntOrNull() ?: nestedIndex)?.takeIf { it >= 0 }
            }
            .toSet()

    /** Watched fraction per episode index; a completed episode counts as fully watched. */
    private fun JsonObject.episodeProgressRatios(): Map<Int, Float> =
        objectOrNull("episodeProgress")
            ?.entrySet()
            .orEmpty()
            .mapNotNull { (key, value) ->
                val episode = value.takeIf(JsonElement::isJsonObject)?.asJsonObject
                    ?: return@mapNotNull null
                val index = (key.toIntOrNull() ?: episode.primitiveString("episodeIndex").toIntOrNull())
                    ?.takeIf { it >= 0 }
                    ?: return@mapNotNull null
                val duration = episode.nonNegativeDouble("duration")
                val ratio = when {
                    episode.boolean("completed") -> 1f
                    duration > 0.0 -> (episode.nonNegativeDouble("currentTime") / duration).toFloat().coerceIn(0f, 1f)
                    else -> 0f
                }
                index to ratio
            }
            .toMap()

    private fun Int?.orZeroEpisodeCount(): Int = this?.coerceIn(0, 5_000) ?: 0

    private fun MutableList<String>.addInfo(label: String, value: String) {
        if (value.isNotBlank()) add("$label：$value")
    }

    private val DETAIL_PROVIDER_IDS = setOf(
        "cycani",
        "girigiri_cht",
        "girigiri_chs",
        "xifan",
        "sakura",
        "age"
    )
    private val CYCANI_SECTION_ID = Regex("\\d{1,12}")
}
