package com.jing.sakura.auth

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.data.AnimeData
import com.jing.sakura.detail.isUpcomingStatus
import com.jing.sakura.repo.isSuppressedAnime

private val chineseCatalogId = Regex("""(?:(?:cw|xf):|gg:GV)?[0-9]{1,12}""")
private val chineseProviders = setOf("cycani", "girigiri_cht", "girigiri_chs", "xifan", "sakura", "age")

internal fun isChineseCatalogId(id: String) = chineseCatalogId.matches(id)

// A primary provider can still report "coming soon" after another line has released episodes.
// Counts alone include planned slots. Require numbered episodes, excluding previews and specials.
private val regularEpisode = Regex("""(?:第)?0*([1-9][0-9]{0,3})(?:集|話|话)?""")
internal fun JsonObject.releasedStatus(id: String, status: String): String {
    if (!isUpcomingStatus(status) || !isChineseCatalogId(id)) return status
    val completion = get("completion")?.takeIf { it.isJsonObject }?.asJsonObject
    if (completion?.get("finished")?.let { it.isJsonPrimitive && it.asString == "true" } == true) return "已完結"
    if (get("catalogOnly")?.let { it.isJsonPrimitive && it.asString == "true" } == true) return status
    val byLine = get("providerEpisodeLabels")?.takeIf { it.isJsonObject }?.asJsonObject
    val counts = get("providerEpisodeCounts")?.takeIf { it.isJsonObject }?.asJsonObject
    fun number(label: String) = regularEpisode.matchEntire(label.trim())?.groupValues?.get(1)?.toInt()
    val last = chineseProviders.mapNotNull { line ->
        val labels = byLine?.get(line)?.takeIf { it.isJsonArray }?.asJsonArray ?: return@mapNotNull null
        if (counts?.get(line)?.let { !it.isJsonPrimitive || it.asString.toIntOrNull() != labels.size() } == true)
            return@mapNotNull null
        labels.mapNotNull { if (it.isJsonPrimitive) number(it.asString) else null }.maxOrNull()
    }.maxOrNull() ?: get("episodes")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
        val episode = it.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        val label = episode.get("label") ?: episode.get("title")
        if (label?.isJsonPrimitive == true && episode.has("id")) number(label.asString) else null
    }?.maxOrNull() ?: return status
    return "第${last}集"
}

private fun chineseCard(row: JsonObject, subject: Boolean = false): AnimeData? = runCatching {
    val catalogOnly = row["catalogOnly"]?.asBoolean == true
    if (row["hidden"]?.asBoolean == true || (!subject && catalogOnly)) return null
    // Compact related cards omit counts. When present, require a supported Chinese line.
    val counts = row.getAsJsonObject("providerEpisodeCounts")
    if (!catalogOnly && counts != null && chineseProviders.none { (counts[it]?.asString?.toIntOrNull() ?: 0) in 1..9999 }) return null
    RecommendationParser.mapItem(row)?.takeIf { isChineseCatalogId(it.id) && !isSuppressedAnime(it) }
}.getOrNull()

internal fun JsonObject.chineseDetailCards(key: String, exclude: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray
    ?.mapNotNull { if (it.isJsonObject) chineseCard(it.asJsonObject) else null }.orEmpty()
    .filterNot { it.id == exclude }.distinctBy(AnimeData::id)

internal fun chineseDetailPicks(body: String, exclude: String): List<AnimeData> = runCatching {
    val root = JsonParser.parseString(body).asJsonObject
    if (root["ok"]?.asBoolean != true) return emptyList()
    root.chineseDetailCards("recommendations", exclude)
}.getOrDefault(emptyList())

internal fun chineseDetailRelated(body: String, animeId: String): TvAnimeDetailPayload? = runCatching {
    val root = JsonParser.parseString(body).asJsonObject
    if (root["ok"]?.asBoolean != true) return null
    val item = root.getAsJsonObject("item") ?: return null
    val current = chineseCard(item, subject = true)?.takeIf { it.id == animeId ||
        (item["requestedAlias"]?.asString == animeId && item["canonicalId"]?.asString == it.id)
    } ?: return null
    if (item["relatedReady"]?.asBoolean != true || item["related"]?.isJsonArray != true) return null
    TvAnimeDetailPayload(
        catalogItem = current, related = item.chineseDetailCards("related", current.id).filterNot { it.id == animeId },
        completion = TvLibraryParser.seriesCompletion(item, current.currentEpisode)
    )
}.getOrNull()
