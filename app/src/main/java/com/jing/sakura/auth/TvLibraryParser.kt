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
        return root.array("items").mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject?.libraryCard() }
            .distinctBy(AnimeData::id)
    }

    private fun JsonObject.libraryCard(): AnimeData? {
        val card = RecommendationParser.mapItem(this) ?: return null
        if (card.sourceId != EnglishSource.ID) return card
        val label = EnglishRecommendationParser.nextAiringLabel(this, card.currentEpisode)
        return if (label == card.currentEpisode) card else card.copy(currentEpisode = label)
    }

    fun parseHistory(body: String): List<AnimeData> {
        return parseHistoryItems(body).map(TvHistoryItem::anime)
    }

    fun parseHistoryItems(
        body: String,
        includeCalendar: Boolean = false,
        includeHidden: Boolean = false,
        onlyAnimeId: String? = null,
        targetSource: String? = null
    ): List<TvHistoryItem> {
        val root = runCatching { JsonParser.parseString(body) }
            .getOrNull()
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?: return emptyList()
        return root.array("items").mapNotNull { element ->
            val original = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            if (!includeHidden && original.primitiveString("hiddenFromHistoryAt").isNotBlank()) return@mapNotNull null
            // A later unpaired extra stays in its original edition. The service supplies a
            // separate verified regular-episode checkpoint for the other edition.
            val projection = original.objectOrNull("detailProjection")
            val item = projection?.takeIf {
                val id = it.primitiveString("animeId")
                val en = EnglishSource.pair(id) != null
                val originalId = original.primitiveString("animeId").ifBlank { original.primitiveString("id") }
                (en || isChineseCatalogId(id)) && en != (EnglishSource.pair(originalId) != null) &&
                    (if (onlyAnimeId != null) id == onlyAnimeId else targetSource != null && en == (targetSource == EnglishSource.ID))
            } ?: original
            if (onlyAnimeId != null && item.primitiveString("animeId").ifBlank { item.primitiveString("id") } != onlyAnimeId)
                return@mapNotNull null
            if (!includeHidden && item.primitiveString("hiddenFromHistoryAt").isNotBlank()) return@mapNotNull null
            val anime = runCatching {
                RecommendationParser.mapItem(
                    item = item,
                    idKeys = listOf("animeId", "id"),
                    titleKeys = listOf("title", "animeTitle"),
                    episodeKeys = listOf("episodeLabel", "currentEpisode", "subtitle")
                )
            }.getOrNull() ?: return@mapNotNull null
            val latest = TvHistoryItem(
                animeId = anime.id, anime = anime,
                episodeCount = item.nonNegativeInt("availableEpisodeCount").takeIf { it > 0 }
                    ?: item.nonNegativeInt("episodeCount"),
                sourceTypeId = item.primitiveString("sourceTypeId")
            ).withCheckpoint(item)
            val ratios = mutableMapOf<Int, Float>()
            val timestamps = mutableMapOf<Int, Long>()
            val calendar = mutableListOf<TvHistoryItem>()
            val providerProgress = item.objectOrNull("providerProgress")
            val shiftedFrom = providerProgress?.primitiveString("from")?.toIntOrNull()
                ?.takeIf { it in 0..9999 } ?: Int.MAX_VALUE
            fun record(number: Int, point: JsonObject) {
                if (number !in 1..10000) return
                val watched = CloudTimestamp.parseEpochMs(point.primitiveString("clientUpdatedAt"))
                    .takeIf { it > 0L } ?: CloudTimestamp.parseEpochMs(point.primitiveString("updatedAt"))
                val key = number - 1
                if ((timestamps[key] ?: 0L) > watched) return
                val duration = point.nonNegativeDouble("duration")
                if (!point.boolean("completed") && duration <= 0.0) {
                    // Legacy receipts identify a watched slot without a seek position.
                    ratios.putIfAbsent(key, 0f)
                    return
                }
                timestamps[key] = watched
                ratios[key] = if (point.boolean("completed")) 1f
                    else (point.nonNegativeDouble("currentTime") / duration).toFloat().coerceIn(0f, 1f)
            }
            for ((key, value) in item.objectOrNull("episodeProgress")?.entrySet().orEmpty()) {
                if (!value.isJsonObject) continue
                val point = value.asJsonObject
                val slot = (key.toIntOrNull() ?: point.primitiveString("episodeIndex").toIntOrNull())
                    ?.takeIf { it in 0..9999 } ?: continue
                if (point.has("episodeIndex") && point.primitiveString("episodeIndex").toIntOrNull() != slot) continue
                val label = point.primitiveString("pairedNumber").ifBlank { point.primitiveString("episodeLabel") }
                if (label.isNotBlank() || slot < shiftedFrom)
                    record(if (label.isBlank()) slot + 1 else favoriteEpisodeNumber(label), point)
                if (!includeCalendar || slot == latest.episodeIndex || point.primitiveString("diaryOwner").isNotBlank()) continue
                val entry = latest.withCheckpoint(point, slot)
                if (entry.episodeId.isNotBlank() && entry.updatedAtEpochMs > 0L &&
                    (entry.completed || entry.currentTimeSeconds > 0.0 || entry.durationSeconds > 0.0)) calendar.add(entry)
            }
            // After an inserted recap the same playlist slot can refer to two different episodes.
            // The verified name travels with the checkpoint and is independent of that slot.
            for ((_, line) in providerProgress?.objectOrNull("lines")?.entrySet().orEmpty()) {
                if (!line.isJsonObject) continue
                for ((key, value) in line.asJsonObject.entrySet()) {
                    if (!value.isJsonObject || (key.toIntOrNull() ?: -1) !in shiftedFrom..9999) continue
                    val point = value.asJsonObject
                    record(favoriteEpisodeNumber(point.primitiveString("episodeLabel")), point)
                }
            }
            latest.copy(viewedEpisodeIndexes = ratios.keys, episodeProgress = ratios,
                calendarEpisodes = calendar, episodeWatchedAt = timestamps)
        }.sortedWith(compareByDescending<TvHistoryItem> { it.updatedAtEpochMs }
            .thenByDescending { CloudTimestamp.parseEpochMs(it.updatedAt) })
            .distinctBy { it.anime.id }
    }

    private fun TvHistoryItem.withCheckpoint(point: JsonObject, fallback: Int? = null): TvHistoryItem {
        val id = point.primitiveString("episodeId")
        val saved = EnglishStream.decode(id)?.takeIf { it.showId == animeId }
        val provider = point.primitiveString("provider")
        // Menu IDs can name A while the saved position belongs to B. Use the same
        // verified subtitle mapping as playback, including a B-only prologue.
        val episodeId = if (saved != null && (provider == "en1" || provider == "en2") && provider != "en${saved.server}") {
            saved.subtitleOn(provider.last().digitToInt())?.id.orEmpty()
        } else id
        val slot = point.primitiveString("episodeIndex").toIntOrNull()?.takeIf { it in 0..9999 }
            ?: fallback ?: saved?.number?.minus(1) ?: 0
        val label = point.primitiveString("episodeLabel").ifBlank {
            if (anime.sourceId == EnglishSource.ID) "Ep ${slot + 1}" else ""
        }
        val receipt = point.primitiveString("updatedAt")
        // Reconnecting after a day offline must not move yesterday's play into today's diary.
        val watched = CloudTimestamp.parseEpochMs(point.primitiveString("clientUpdatedAt"))
            .takeIf { it > 0L } ?: CloudTimestamp.parseEpochMs(receipt)
        val pinned = point.has("pairedNumber") || point.has("pairedSection")
        val section = id.takeIf { provider == "cycani" && it.matches(CYCANI_SECTION_ID) }
        val paired = id.startsWith("paired:") || pinned || point.has("pairedNext")
        return copy(
            episodeId = episodeId, episodeIndex = slot, episodeLabel = label,
            currentTimeSeconds = point.nonNegativeDouble("currentTime"),
            durationSeconds = point.nonNegativeDouble("duration"), completed = point.boolean("completed"),
            updatedAt = receipt, updatedAtEpochMs = watched,
            route = when {
                paired -> point.route(label, id)
                section != null -> SharedEpisodeRoute(provider, slot, label, section)
                else -> null
            },
            playbackProvider = provider.takeIf { it in PlaybackProviderParser.EXTERNAL_PROVIDERS },
            guardedNext = pinned || point.has("pairedNext"),
            pairedNext = point.objectOrNull("pairedNext")?.route()
        )
    }

    private fun JsonObject.route(label: String = "", id: String = ""): SharedEpisodeRoute {
        val index = primitiveString("episodeIndex").toIntOrNull() ?: -1
        val section = objectOrNull("pairedSection")?.primitiveString("section")
        val valid = (!id.startsWith("paired:") || id == "paired:$index") &&
            (!has("pairedNumber") || primitiveString("pairedNumber").isNotBlank()) &&
            (!has("pairedSection") || section != null && section == id && section.matches(CYCANI_SECTION_ID))
        return SharedEpisodeRoute(
            provider = primitiveString("provider"), index = if (valid) index else -1,
            label = primitiveString("pairedNumber").ifBlank { label }, section = section
        )
    }

    fun parseAnimeDetail(body: String, requestedId: String? = null): TvAnimeDetailPayload {
        val root = runCatching { JsonParser.parseString(body) }
            .getOrNull()
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?: return TvAnimeDetailPayload()
        val item = root.get("item")
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?: root
        if ((root.has("ok") && !root.boolean("ok")) || item.boolean("hidden")) return TvAnimeDetailPayload()
        val catalogItem = runCatching { item.libraryCard() }.getOrNull()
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
        // Empty episodes are valid catalogue data. A missing or malformed response is not.
        val catalogOnly = item.boolean("catalogOnly") ||
            (item["episodes"]?.let { it.isJsonArray && it.asJsonArray.size() == 0 } == true &&
                providerEpisodeCounts.values.none { it > 0 })
        if (catalogOnly && requestedId != null && catalogItem?.id != requestedId &&
            (item.primitiveString("requestedAlias") != requestedId || item.primitiveString("canonicalId") != catalogItem?.id)
        ) return TvAnimeDetailPayload()
        val info = item.objectOrNull("info")
        return TvAnimeDetailPayload(
            catalogItem = catalogItem,
            catalogOnly = catalogOnly,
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
            related = if (catalogOnly) item.chineseDetailCards("related", catalogItem?.id.orEmpty())
                .filterNot { it.id == requestedId } else RecommendationParser.parseItems(item.array("related")),
            recommendations = RecommendationParser.parseItems(item.array("recommendations")),
            personalizedRecommendations = item.boolean("personalizedRecommendations"),
            completion = seriesCompletion(item, catalogItem?.currentEpisode.orEmpty())
        )
    }

    internal fun seriesCompletion(item: JsonObject, fallback: String): SeriesCompletion {
        val completion = item.objectOrNull("completion")
        val status = completion?.primitiveString("sourceStatus").orEmpty()
            .ifBlank { item.primitiveString("status") }.ifBlank { fallback }.trim()
        val id = item.primitiveString("id").ifBlank { item.primitiveString("animeId") }
            .ifBlank { item.primitiveString("vod_id") }
        return SeriesCompletion(
            sourceStatus = if (EnglishSource.pair(id) != null)
                EnglishRecommendationParser.nextAiringLabel(item, status) else item.releasedStatus(id, status),
            finished = completion?.boolean("finished") == true,
            sourceUpdatedAtEpochMs = CloudTimestamp.parseEpochMs(completion?.primitiveString("sourceUpdatedAt").orEmpty()),
            expectedEpisodes = completion?.primitiveString("expectedEpisodes")?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it > 0.0 }?.toInt() ?: 0
        )
    }

    internal fun previewCompletion(body: String, animeId: String): SeriesCompletion? = runCatching {
        val root = JsonParser.parseString(body).asJsonObject
        if (!root.boolean("ok")) return null
        val item = root.objectOrNull("item") ?: return null
        val id = item.primitiveString("id")
        if (EnglishSource.pair(animeId) != null) {
            if (EnglishRecommendationParser.card(item)?.id != animeId) return null
        } else if (id != animeId && (id.isBlank() || item.primitiveString("requestedAlias") != animeId ||
                item.primitiveString("canonicalId") != id)) return null
        seriesCompletion(item, item.primitiveString("currentEpisode"))
    }.getOrNull()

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
