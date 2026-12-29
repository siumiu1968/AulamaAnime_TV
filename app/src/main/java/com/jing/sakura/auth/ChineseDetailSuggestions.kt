package com.jing.sakura.auth

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.data.AnimeData
import com.jing.sakura.repo.isSuppressedAnime

private val chineseCatalogId = Regex("""(?:(?:cw|xf):|gg:GV)?[0-9]{1,12}""")
private val chineseProviders = setOf("cycani", "girigiri_cht", "girigiri_chs", "xifan", "sakura", "age")

internal fun isChineseCatalogId(id: String) = chineseCatalogId.matches(id)

private fun chineseCard(row: JsonObject): AnimeData? = runCatching {
    if (row["hidden"]?.asBoolean == true || row["catalogOnly"]?.asBoolean == true) return null
    // Compact related cards omit counts. When present, require a supported Chinese line.
    val counts = row.getAsJsonObject("providerEpisodeCounts")
    if (counts != null && chineseProviders.none { (counts[it]?.asString?.toIntOrNull() ?: 0) in 1..9999 }) return null
    RecommendationParser.mapItem(row)?.takeIf { isChineseCatalogId(it.id) && !isSuppressedAnime(it) }
}.getOrNull()

private fun JsonObject.cards(key: String, exclude: String) = getAsJsonArray(key)
    ?.mapNotNull { if (it.isJsonObject) chineseCard(it.asJsonObject) else null }.orEmpty()
    .filterNot { it.id == exclude }.distinctBy(AnimeData::id)

internal fun chineseDetailPicks(body: String, exclude: String): List<AnimeData> = runCatching {
    val root = JsonParser.parseString(body).asJsonObject
    if (root["ok"]?.asBoolean != true) return emptyList()
    root.cards("recommendations", exclude)
}.getOrDefault(emptyList())

internal fun chineseDetailRelated(body: String, animeId: String): TvAnimeDetailPayload? = runCatching {
    val root = JsonParser.parseString(body).asJsonObject
    if (root["ok"]?.asBoolean != true) return null
    val item = root.getAsJsonObject("item") ?: return null
    val current = chineseCard(item)?.takeIf { it.id == animeId } ?: return null
    if (item["relatedReady"]?.asBoolean != true || item["related"]?.isJsonArray != true) return null
    TvAnimeDetailPayload(
        catalogItem = current, related = item.cards("related", animeId),
        completion = TvLibraryParser.seriesCompletion(item, current.currentEpisode)
    )
}.getOrNull()
