package com.jing.sakura.auth

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.UpdateTimeLine
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.isSuppressedAnime
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Only the English catalogue knows which editions have a playable subtitle line. */
internal object EnglishRecommendationParser {
    private fun root(body: String): JsonObject? = runCatching {
        JsonParser.parseString(body).asJsonObject.takeIf { it["ok"]?.asBoolean == true }
    }.getOrNull()

    fun card(row: JsonObject): AnimeData? = parseCard(row, requirePlayback = true)

    private val fixedOffset = Regex("""[+-](?:[01]\d|2[0-3]):[0-5]\d""")
    private val hktTime = Regex("""\b(?:(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun) )?(?:[01]\d|2[0-3]):[0-5]\d HKT$""")

    private fun JsonObject.localTime(key: String, zone: TimeZone): String? {
        val raw = get(key)?.takeIf { it.isJsonPrimitive }?.asString ?: return null
        val instant = CloudTimestamp.parseEpochMs(raw).takeIf { it > 0 } ?: return null
        return SimpleDateFormat("EEE HH:mm", Locale.US).apply { timeZone = zone }.format(Date(instant))
    }

    internal fun nextAiringLabel(row: JsonObject, label: String): String {
        if (!label.endsWith(" HKT")) return label
        val finished = row["completion"]?.takeIf { it.isJsonObject }?.asJsonObject?.get("finished")
            ?.takeIf { it.isJsonPrimitive }?.asString?.trim()
        if (finished == "1" || finished.equals("true", ignoreCase = true)) return label
        val local = row.localTime("nextAiringAt", TimeZone.getDefault()) ?: return label
        return label.replace(hktTime, local)
    }

    private fun parseCard(row: JsonObject, requirePlayback: Boolean, scheduleCount: Int? = null): AnimeData? = runCatching {
        val id = row["id"].asString
        val (ani, mal) = EnglishSource.pair(id) ?: return null
        if (row["anilistId"].asString != ani.toString() || row["malId"].asString != mal.toString() ||
            row["hidden"]?.asBoolean == true || row["isAdult"]?.asBoolean == true) return null
        if (requirePlayback) {
            if (row["catalogOnly"]?.asBoolean == true) return null
            val counts = row.getAsJsonObject("providerEpisodeCounts") ?: return null
            if (listOf("en1", "en2").none { (counts[it]?.asString?.toIntOrNull() ?: 0) in 1..(scheduleCount ?: 9999) }) return null
        }
        // The shared schedule carries its release time in status. currentEpisode is only a count.
        val item = RecommendationParser.mapItem(row, episodeKeys = listOf("status", "currentEpisode", "episodeLabel", "subtitle"))
            ?.takeUnless(::isSuppressedAnime) ?: return null
        val label = item.currentEpisode.replaceFirst("Ep. ", "Ep ")
        // Recommendations describe the next airing. A schedule slot may be a different episode.
        item.copy(currentEpisode = if (scheduleCount == null) nextAiringLabel(row, label) else label)
    }.getOrNull()

    private val localReleaseTime = Regex("""(?:^| · )(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun) (?:[01]\d|2[0-3]):[0-5]\d$""")

    private fun JsonObject.rows(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { it.takeIf { value -> value.isJsonObject }?.asJsonObject }.orEmpty()

    private fun JsonObject.cards(key: String, seen: MutableSet<String>) =
        rows(key).mapNotNull { row -> card(row)?.takeIf { seen.add(it.id) } }

    private fun JsonObject.scheduleCount(localSchedule: Boolean): Int? {
        if (has("catalogEpisodeCount")) return get("catalogEpisodeCount").takeIf { it.isJsonPrimitive }
            ?.asString?.toIntOrNull()?.takeIf { it in 0..9999 }
        // Only the old HKT feed omitted the count. Never infer playback from its display title.
        if (localSchedule || get("status")?.takeIf { it.isJsonPrimitive }?.asString?.endsWith(" HKT") != true) return null
        val counts = get("providerEpisodeCounts")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return listOf("en1", "en2").mapNotNull { key ->
            counts[key]?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()?.takeIf { it in 1..9999 }
        }.maxOrNull()
    }

    private fun List<JsonObject>.scheduleCards(
        seen: MutableSet<String>, onSchedule: (AnimeData, String, Int) -> Unit,
        localSchedule: Boolean = false
    ): List<AnimeData> {
        return mapNotNull { row ->
            val count = row.scheduleCount(localSchedule) ?: return@mapNotNull null
            val announcement = runCatching {
                row["catalogOnly"]?.asBoolean == true && row["catalogEpisodeCount"]?.asString == "0" &&
                    row.getAsJsonObject("providerEpisodeCounts")?.size() == 0 &&
                    row["status"]?.asString?.let { status ->
                        if (localSchedule) localReleaseTime.containsMatchIn(status) else status.endsWith("HKT")
                    } == true
            }.getOrDefault(false)
            val item = parseCard(row, requirePlayback = !announcement, scheduleCount = count)
                ?.takeIf { seen.add(it.id) } ?: return@mapNotNull null
            val time = item.currentEpisode.substringAfterLast(" · ")
            val localTime = localSchedule && localReleaseTime.matches(time)
            val released = if (localTime) item.copy(currentEpisode = if (count > 0) "Ep $count · $time" else time) else item
            onSchedule(released, row["format"]?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(), count)
            val number = row["scheduledEpisode"]?.takeIf { localTime && it.isJsonPrimitive }
                ?.asString?.toIntOrNull()?.takeIf { it in 1..9999 } ?: return@mapNotNull released
            val label = if (number > count) "Ep $number scheduled" else "Ep $number"
            released.copy(scheduledLabel = "$label · $time")
        }
    }

    fun schedule(
        body: String,
        nowEpochMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        onSchedule: (AnimeData, String, Int) -> Unit = { _, _, _ -> }
    ): UpdateTimeLine? = runCatching {
        val data = root(body) ?: return null
        val responseZone = data["scheduleTimeZone"]?.asString
        // Older servers always grouped days in Hong Kong. Intl may canonicalize a device's IANA alias.
        if (responseZone != null && responseZone != timeZone.id) {
            val canonical = TimeZone.getTimeZone(if (fixedOffset.matches(responseZone)) "GMT$responseZone" else responseZone)
            if ((canonical.id == "GMT" && responseZone != "GMT") || !canonical.hasSameRules(timeZone)) return null
        }
        val zone = if (responseZone == null) TimeZone.getTimeZone("Asia/Hong_Kong") else timeZone
        val weekday = Calendar.getInstance(zone).apply { timeInMillis = nowEpochMs }.get(Calendar.DAY_OF_WEEK)
        val days = data.getAsJsonArray("days") ?: return null
        val byDay = days.associate { it.asJsonObject["day"].asInt to it.asJsonObject }
        if (days.size() != 7 || byDay.keys != (1..7).toSet()) return null
        val legacySeen = if (responseZone == null) mutableSetOf<String>() else null
        val labels = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        val slots = List(7) { mutableListOf<JsonObject>() }
        for ((day, bucket) in byDay) {
            for (row in bucket.rows("items")) {
                var index = day - 1
                val status = row["status"]?.takeIf { it.isJsonPrimitive }?.asString
                if (responseZone != null && status?.trimEnd()?.endsWith("HKT") == true) {
                    // A stale HKT label under a new zone must not be shown as local time.
                    val local = row.localTime("scheduledAt", zone) ?: continue
                    index = labels.indexOfFirst { it.startsWith(local.take(3)) }
                    if (index < 0) continue
                    row.addProperty("status", local)
                }
                slots[index].add(row)
            }
        }
        val week = labels.mapIndexed { i, label ->
            // A title can have releases on multiple local dates. Only collapse duplicates within a day.
            label to slots[i].scheduleCards(legacySeen ?: mutableSetOf(), onSchedule,
                localSchedule = responseZone != null)
        }
        if (week.all { it.second.isEmpty() }) return null
        UpdateTimeLine((weekday + 5) % 7, week, hongKongSchedule = responseZone == null)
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
