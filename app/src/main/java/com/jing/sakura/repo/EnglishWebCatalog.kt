package com.jing.sakura.repo

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.EnglishRecommendationParser
import com.jing.sakura.auth.RecommendationParser
import com.jing.sakura.auth.SeriesCompletion
import com.jing.sakura.auth.TvLibraryParser
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePageData
import com.jing.sakura.data.EnglishCatalog
import com.jing.sakura.data.EnglishRelease
import com.jing.sakura.data.EnglishRelease.Line
import com.jing.sakura.data.HomePageData
import com.jing.sakura.data.NamedValue
import com.jing.sakura.history.webIndex
import com.jing.sakura.player.EnglishEpisode
import com.jing.sakura.player.EnglishStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** The site's public edition list controls availability. TV still resolves its own subtitle streams. */
internal class EnglishWebCatalog(
    private val announcements: Announcements = Announcements(),
    private val fetch: suspend (HttpUrl) -> String?
) {
    // Home, Library and Timeline read the same public schedule. Keep only display metadata,
    // never the response, a viewer's history, recommendations or playback links.
    internal class Announcements {
        private val pending = ConcurrentHashMap<String, AnimeDetailPageData>()
        fun remember(item: AnimeData, format: String) {
            pending[item.id] = EnglishSource.editionDetail(item, 0, format, false, true)
                .copy(englishRelease = EnglishRelease.Pending)
        }
        fun recordSchedule(item: AnimeData, format: String, count: Int) {
            if (count == 0) return remember(item, format)
            // A premiere has aired, but the schedule alone cannot verify episode IDs or line gaps.
            // Keep the synopsis usable during a detail outage without claiming it is still upcoming.
            val old = pending[item.id] ?: return
            if (old.upcoming) pending.replace(item.id, old, old.copy(upcoming = false))
        }
        fun released(id: String) { pending.remove(id) }
        operator fun get(id: String) = pending[id]
    }

    private val base = "${AulamaAuthRepository.API_BASE}/en".toHttpUrl()
    private val nextPages = ConcurrentHashMap<Triple<String, String, String>, Pair<Int, Int>>()
    @Volatile private var homeYears: List<String> = emptyList()
    private val limits = ConcurrentHashMap<String, EnglishRelease>()
    private val verified = object : LinkedHashMap<String, Set<String>>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Set<String>>?) = size > 32
    }

    // Check even before the detail refresh finishes. A cached preview may still have two lines.
    fun allows(episode: EnglishEpisode): Boolean {
        if (episode.dub || episode.server !in 1..2 || episode.number <= 0 || announcements[episode.showId] != null)
            return false
        val index = if (episode.hasBackupPrologue && episode.server == 1) episode.number else episode.number - 1
        val line = limits[episode.showId]?.lines?.get(episode.server - 1)
        if (line != null && index !in line) return false
        return synchronized(verified) { verified[episode.showId]?.contains(episode.id) != false }
    }

    private fun url(path: String) = base.newBuilder().addPathSegment(path)
    private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.rows(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { it.takeIf { node -> node.isJsonObject }?.asJsonObject }.orEmpty()

    private suspend fun read(request: HttpUrl): JsonObject? {
        val body = try {
            withTimeoutOrNull(6_000L) { fetch(request) }
        } catch (_: IOException) { null } ?: return null
        return runCatching { JsonParser.parseString(body).asJsonObject.takeIf { it.text("ok") == "true" } }.getOrNull()
    }

    private fun JsonObject.count(): Int? = if (text("catalogOnly") == "true") 0
        else text("catalogEpisodeCount").toIntOrNull()?.takeIf { it in 0..9999 }

    fun knownRelease(id: String): EnglishRelease? = announcements[id]?.englishRelease ?: limits[id]

    suspend fun synopsis(id: String): String? {
        EnglishSource.pair(id) ?: return null
        val row = read(url("synopsis").addPathSegment(id).build()) ?: return null
        if (row.text("summaryLanguage") != "en" || row.text("summaryStatus") != "ready" ||
            (row.has("id") && row.text("id") != id)) return null
        return EnglishCatalog.usableSynopsis(row.text("summary"))
    }

    // Use the same lightweight status request even when the episode badge has not changed.
    suspend fun refreshRelease(id: String): SeriesCompletion? {
        if (EnglishSource.pair(id) == null) return null
        val row = read(url("preview").addPathSegment(id).build())?.obj("item")
            ?.takeIf { it.text("id") == id } ?: return null
        val count = row.count() ?: return null
        // A partial status response without provider counts cannot withdraw a verified menu.
        val item = if (count == 0) card(row) else EnglishRecommendationParser.card(row)?.also {
            limits[id] = row.release(count)
            announcements.released(id)
        }
        if (item == null) return null
        return TvLibraryParser.seriesCompletion(row, item.currentEpisode)
    }

    private fun JsonObject.release(count: Int): EnglishRelease {
        if (count == 0) return EnglishRelease.Pending
        val preferred = when (text("defaultPlaybackProvider")) {
            "en1" -> 1
            "en2" -> 2
            else -> 0
        }
        return EnglishRelease(count, preferred, lines(count))
    }

    private fun JsonObject.lines(count: Int): List<Line> {
        val providers = when {
            has("playbackProviders") -> rows("playbackProviders")
            has("providers") -> rows("providers")
            else -> null
        }
        return (1..2).map { server ->
            val key = "en$server"
            val size = obj("providerEpisodeCounts")?.text(key)?.toIntOrNull()?.takeIf { it in 1..count }
                ?: return@map Line(0, emptySet())
            if (providers != null) {
                val provider = providers.singleOrNull { it.text("id") == key }
                if (provider == null || provider.text("available") != "true" || provider.text("pending") == "true" ||
                    provider.text("episodeCount").toIntOrNull() != size) return@map Line(0, emptySet())
            }
            val gaps = obj("unavailableSlots")?.get(key)?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { it.takeIf { value -> value.isJsonPrimitive }?.asString?.toIntOrNull() }.orEmpty().toSet()
            Line(size, gaps)
        }
    }

    private fun card(row: JsonObject): AnimeData? = runCatching {
        val id = row.text("id")
        val (ani, mal) = EnglishSource.pair(id) ?: return null
        if (row.text("hidden") == "true" || row.text("isAdult") == "true" ||
            row.text("anilistId") != ani.toString() || row.text("malId") != mal.toString()) return null
        val count = row.count() ?: return null
        val item = if (count == 0) RecommendationParser.mapItem(row)?.takeUnless(::isSuppressedAnime)
            else EnglishRecommendationParser.card(row)
        if (item == null) return null
        limits[id] = row.release(count)
        val format = row.text("format")
        val badge = when {
            count == 0 -> EnglishRecommendationParser.nextAiringLabel(row, row.text("status").ifBlank { "Coming soon" })
            format == "MOVIE" && count == 1 -> "Movie"
            row.obj("completion")?.text("finished") == "true" && count > 1 -> "$count eps"
            else -> "Ep $count"
        }
        val data = item.copy(currentEpisode = badge, tags = item.tags.replace("、", ", "))
        // A temporary detail outage must not expose a forecast episode total as playable.
        if (count == 0) announcements.remember(data, format) else announcements.released(id)
        data
    }.getOrNull()

    private fun JsonObject.catalogYears(): List<String> = rows("categories")
        .flatMap { it.rows("years") }
        .map { it.text("value") }
        .filter { it.length == 4 && it.toIntOrNull() in 1900..2999 }
        .distinct().sortedDescending()

    suspend fun years(): List<String> = homeYears.ifEmpty {
        // Reuse the home response when available. A missing filter must not block browsing.
        withTimeoutOrNull(2_500L) { read(url("categories").build())?.catalogYears() }.orEmpty()
    }

    suspend fun home(onPartial: suspend (HomePageData) -> Unit): HomePageData? = coroutineScope {
        val front = async { read(url("home").build()) }
        val rows = mutableListOf<NamedValue<List<AnimeData>>>()
        fun add(name: String, data: List<AnimeData>) {
            if (data.isNotEmpty()) rows.add(NamedValue(name, data.distinctBy { it.id }))
        }
        add("Latest", page(1, 36)?.animeList.orEmpty())
        if (rows.isNotEmpty()) onPartial(HomePageData(EnglishSource.ID, rows.toList()))
        // The shared home cache must never contain the account's recommendations.
        front.await()?.let { root ->
            homeYears = root.catalogYears()
            val items = root.rows("items")
            val trending = items.mapNotNull(::card).take(16)
            val featured = trending.mapTo(mutableSetOf()) { it.id }
            add("Trending", trending)
            add("Popular", items.filterNot { it.text("id") in featured }
                .sortedByDescending { it.text("hits").toLongOrNull() ?: 0L }.mapNotNull(::card).take(16))
            add("Movies", root.rows("theaterItems").filter { it.text("format") == "MOVIE" }.mapNotNull(::card))
        }
        if (rows.isEmpty()) null else HomePageData(EnglishSource.ID, rows)
    }

    suspend fun page(
        page: Int, size: Int, search: String = "", genre: String = "", format: String = "", year: String = ""
    ): AnimePageData? {
        val kind = format.uppercase()
        val type = when (kind) {
            "TV" -> "20"
            "TV_SHORT" -> "20"
            "MOVIE" -> "21"
            "OVA", "SPECIAL" -> "22"
            "ONA" -> "23"
            "" -> null
            else -> return null
        }
        val key = Triple(kind, genre, year)
        val first = if (page > 1 && type != null) nextPages[key]?.takeIf { it.first == page }?.second ?: page else page
        var offset = first
        while (true) {
            val request = url(if (search.isBlank()) "list" else "search")
                .addQueryParameter("page", offset.toString()).addQueryParameter("limit", size.toString())
            if (search.isNotBlank()) request.addQueryParameter("q", search)
            if (genre.isNotBlank()) request.addQueryParameter("class", genre)
            if (year.isNotBlank()) request.addQueryParameter("year", year)
            if (type != null) request.addQueryParameter("type_id", type).addQueryParameter("format", kind)
            val root = read(request.build()) ?: return null
            if (root["items"]?.isJsonArray != true || root.text("page").toIntOrNull() != offset) return null
            val rows = root.rows("items")
            val matching = rows.filter { (type == null || it.text("format") == kind) &&
                (year.isBlank() || it.text("year") == year) }
            val hits = matching.mapNotNull(::card).distinctBy { it.id }
            val more = root.text("hasMore") == "true" && rows.isNotEmpty() && offset < 5000
            // Older lists group OVAs and specials together. Discover stops at the first empty page.
            if (matching.isNotEmpty() || !more || type == null) {
                if (type != null) nextPages[key] = (page + 1) to (offset + 1)
                return AnimePageData(page, more, hits)
            }
            // A server ignoring the format must not make one scroll scan the entire catalogue.
            if (offset - first >= 2) return null
            offset++
        }
    }

    suspend fun previews(matches: Set<Pair<Int, Int>>): List<AnimeData> = withTimeoutOrNull(3_500L) {
        matches.chunked(4).flatMap { subset ->
            subset.map { (ani, mal) -> async {
                val id = "en:$ani:$mal"
                read(url("preview").addPathSegment(id).build())?.obj("item")
                    ?.takeIf { it.text("id") == id }?.let(::card)
            } }.awaitAll().filterNotNull()
        }
    }.orEmpty()

    // Core has the authoritative menu. Only start a second request when it is slow or fails.
    // Never let a fast preview hide a mismatched season or a broken core response.
    private suspend fun detailRecord(id: String): Pair<JsonObject, Boolean>? = coroutineScope {
        val failed = CompletableDeferred<Unit>()
        val preview = async {
            withTimeoutOrNull(1_250L) { failed.await() }
            read(url("preview").addPathSegment(id).build())
        }
        val core = read(url("detail").addPathSegment(id).addQueryParameter("stage", "core").build())
        if (core != null) {
            preview.cancel()
            core to false
        } else {
            failed.complete(Unit)
            preview.await()?.let { it to true }
        }
    }

    suspend fun detail(id: String): AnimeDetailPageData? {
        val (record, preview) = detailRecord(id) ?: return announcements[id]
        val row = record.obj("item")?.takeIf { it.text("id") == id } ?: throw IOException("English title mismatch")
        val item = card(row) ?: throw IOException("Invalid English title")
        val count = row.count() ?: throw IOException("Unknown release count")
        val release = row.release(count)
        if (count == 0) return EnglishSource.editionDetail(item, 0, row.text("format"), false, true)
            .copy(englishRelease = release)
        val ids = episodeIds(row, id, release, preview)
        synchronized(verified) { verified[id] = ids }
        val preferred = release.preferredServer.takeIf { it != 0 } ?: run {
            if (ids.count { it.startsWith("en2:") } > ids.count { it.startsWith("en1:") }) 2 else 1
        }
        return EnglishSource.editionDetail(item, count, row.text("format"),
            finished = row.obj("completion")?.text("finished") == "true", upcoming = false,
            available = { it.id in ids }, preferredServer = preferred).copy(englishRelease = release)
    }

    private fun episodeIds(row: JsonObject, id: String, release: EnglishRelease, preview: Boolean): Set<String> {
        val count = release.count
        val (ani, mal) = requireNotNull(EnglishSource.pair(id))
        val episodes = row.rows("episodes")
        val rawSize = row.get("episodes")?.takeIf { it.isJsonArray }?.asJsonArray?.size()
        if (!preview && (rawSize != count || episodes.size != count)) throw IOException("Incomplete English episode list")
        if (preview && rawSize != 0) throw IOException("Invalid English preview")
        // The public API redacts all episode IDs, including for an active TV trial.
        // A placeholder describes a menu position only. It never grants playback access.
        val guest = episodes.any { it.text("id").startsWith("guest:") }
        if (guest) {
            val zeroFirst = EnglishEditions.episodeZeroFirst(EnglishEpisode(ani, mal, 1, server = 2))
            episodes.forEachIndexed { index, entry ->
                val number = if (zeroFirst) index else index + 1
                val expected = when {
                    row.text("format") != "MOVIE" -> "Episode " + number.toString().padStart(2, '0')
                    count == 1 -> "Movie"
                    else -> "Part $number"
                }
                if (entry.size() != 3 || entry.text("id") != "guest:$index" ||
                    entry.text("title") != expected || entry.text("label") != expected)
                    throw IOException("Invalid English guest menu")
            }
        }
        val allowed = mutableSetOf<String>()
        for ((offset, line) in release.lines.withIndex()) {
            val server = offset + 1
            for (index in 0 until line.size) {
                if (index !in line) continue
                val episode = if (preview || guest) {
                    val first = EnglishEpisode(ani, mal, index + 1, server = server)
                    if (first.hasBackupPrologue && server == 1) first.copy(number = index) else first
                } else {
                    val entry = episodes[index]
                    if (entry.text("episodeIndex").toIntOrNull() != index) throw IOException("Invalid English episode order")
                    listOf(entry.text("id"), entry.text("alternateId")).mapNotNull(EnglishStream::decode)
                        .singleOrNull { it.server == server && it.showId == id && !it.dub && it.webIndex() == index }
                        ?: continue
                }
                if (episode.number > 0 && EnglishEditions.playback(episode) != null) allowed.add(episode.id)
            }
        }
        return allowed
    }
}
