package com.jing.sakura.auth

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.UpdateTimeLine
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.isSuppressedAnime

/** Only the English catalogue knows which editions have a playable subtitle line. */
internal object EnglishRecommendationParser {
    private fun root(body: String): JsonObject? = runCatching {
        JsonParser.parseString(body).asJsonObject.takeIf { it["ok"]?.asBoolean == true }
    }.getOrNull()

    fun card(row: JsonObject): AnimeData? = parseCard(row, requirePlayback = true)

    private fun parseCard(row: JsonObject, requirePlayback: Boolean): AnimeData? = runCatching {
        val id = row["id"].asString
        val (ani, mal) = EnglishSource.pair(id) ?: return null
        if (row["anilistId"].asString != ani.toString() || row["malId"].asString != mal.toString() ||
            row["hidden"]?.asBoolean == true || row["isAdult"]?.asBoolean == true) return null
        if (requirePlayback) {
            if (row["catalogOnly"]?.asBoolean == true) return null
            val counts = row.getAsJsonObject("providerEpisodeCounts") ?: return null
            if (listOf("en1", "en2").none { (counts[it]?.asString?.toIntOrNull() ?: 0) in 1..9999 }) return null
        }
        // The shared schedule carries its release time in status. currentEpisode is only a count.
        val item = RecommendationParser.mapItem(row, episodeKeys = listOf("status", "currentEpisode", "episodeLabel", "subtitle"))
            ?.takeUnless(::isSuppressedAnime) ?: return null
        item.copy(currentEpisode = item.currentEpisode.replaceFirst("Ep. ", "Ep "))
    }.getOrNull()

    private fun JsonObject.cards(
        key: String, seen: MutableSet<String>, onAnnouncement: ((AnimeData, String) -> Unit)? = null
    ): List<AnimeData> {
        val rows = get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return rows.mapNotNull { node ->
            val row = node.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val announcement = onAnnouncement != null && runCatching {
                row["catalogOnly"]?.asBoolean == true && row["catalogEpisodeCount"]?.asString == "0" &&
                    row.getAsJsonObject("providerEpisodeCounts")?.size() == 0 &&
                    row["status"]?.asString?.endsWith("HKT") == true
            }.getOrDefault(false)
            val item = parseCard(row, requirePlayback = !announcement)?.takeIf { seen.add(it.id) }
                ?: return@mapNotNull null
            if (announcement) onAnnouncement?.invoke(item, row["format"]?.takeIf { it.isJsonPrimitive }?.asString.orEmpty())
            item
        }
    }

    fun schedule(body: String, current: Int, onAnnouncement: (AnimeData, String) -> Unit = { _, _ -> }): UpdateTimeLine? = runCatching {
        val days = root(body)?.getAsJsonArray("days") ?: return null
        val byDay = days.associate { it.asJsonObject["day"].asInt to it.asJsonObject }
        if (days.size() != 7 || byDay.keys != (1..7).toSet()) return null
        val seen = mutableSetOf<String>()
        val labels = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        val week = labels.mapIndexed { i, label ->
            label to byDay.getValue(i + 1).cards("items", seen, onAnnouncement)
        }
        if (seen.isEmpty()) return null
        UpdateTimeLine(current, week, hongKongSchedule = true)
    }.getOrNull()

    fun home(body: String): List<AnimeData>? {
        val data = root(body)?.takeIf { it["recommendations"]?.isJsonArray == true } ?: return null
        return data.cards("recommendations", mutableSetOf())
    }

    fun detail(body: String, animeId: String, finalEpisodeId: String?): TvAnimeDetailPayload? = runCatching {
        val item = root(body)?.getAsJsonObject("item") ?: return null
        // The subject can be an announcement. Suggestions and finale playback still require a stream.
        val announcement = finalEpisodeId == null && item["catalogOnly"]?.asBoolean == true
        val current = parseCard(item, requirePlayback = !announcement)?.takeIf { it.id == animeId } ?: return null
        if (item["relatedReady"]?.asBoolean != true || item["related"]?.isJsonArray != true) return null
        val seen = mutableSetOf(animeId)
        val related = item.cards("related", seen)
        // This response may enter the shared detail cache. Never attach a viewer's picks.
        val shared = TvAnimeDetailPayload(catalogItem = current, related = related,
            completion = TvLibraryParser.seriesCompletion(item, current.currentEpisode))
        if (finalEpisodeId == null) return shared
        val completion = item.getAsJsonObject("completion") ?: return null
        val count = completion["expectedEpisodes"].asString.toIntOrNull() ?: return null
        val episodes = item.getAsJsonArray("episodes") ?: return null
        if (completion["finished"]?.asBoolean != true || count !in 1..9999 || episodes.size() != count) return null
        // A shorter backup line can end before the season. Match the actual last cut,
        // including a provider whose prologue uses a different episode number.
        val last = episodes[count - 1].asJsonObject
        if (last["id"]?.asString != finalEpisodeId && last["alternateId"]?.asString != finalEpisodeId) return null
        shared.copy(
            completion = SeriesCompletion(item["status"]?.asString.orEmpty(), finished = true, expectedEpisodes = count),
            recommendations = item.cards("recommendations", seen),
            personalizedRecommendations = item["personalizedRecommendations"]?.asBoolean == true
        )
    }.getOrNull()
}
