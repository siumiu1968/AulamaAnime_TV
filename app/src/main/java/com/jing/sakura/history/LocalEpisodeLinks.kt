package com.jing.sakura.history

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.PlaybackProviderParser
import com.jing.sakura.auth.RecommendationParser
import com.jing.sakura.auth.SharedEpisodeRoute
import com.jing.sakura.auth.favoriteEpisodeNumber
import com.jing.sakura.auth.historyRoute
import com.jing.sakura.auth.isChineseCatalogId
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.home.animeIdentity
import com.jing.sakura.player.EnglishEpisode
import com.jing.sakura.player.EnglishStream
import com.jing.sakura.player.PlaybackSourceFallbackPolicy
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishEditions
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.isSuppressedAnime
import com.jing.sakura.room.VideoHistoryEntity
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString.Companion.encodeUtf8

internal data class LinkedWatch(val original: VideoHistoryEntity, val displayed: VideoHistoryEntity)
internal const val LOCAL_PAIR_PREFIX = "local-pair:"

// Room comparisons are case-insensitive. The public catalogue and the GG payload use an uppercase GV.
internal fun localCatalogId(raw: String): String = animeIdentity(raw).let {
    if (it.startsWith("gg:gv")) "gg:GV" + it.removePrefix("gg:gv") else it
}

// The web menu includes Life 0 on both lines. TV's first line starts directly at Life 1.
internal fun EnglishEpisode.webIndex(): Int? =
    if (hasBackupPrologue) subtitleOn(2)?.number?.minus(1) else number - 1

private fun EnglishEpisode.regularNumber(): Int? = when {
    dub || EnglishEditions.playback(this) == null || EnglishEditions.fullSpecial(this) ||
        EnglishEditions.splitMovie(this) || server == 2 && backupDoubleBills > 0 ||
        aniId == 9055 && malId == 9055 || aniId == 21126 && number == 1 -> null
    EnglishEditions.episodeZeroFirst(this) -> (number - 1).takeIf { it > 0 }
    aniId == 170068 && malId == 56885 && number >= 5 -> (number - 1).takeIf { number > 5 }
    else -> number
}

/** A local pair must be resolved by its verified identity before any language or line preference. */
internal fun VideoHistoryEntity.localPairRoute(detail: AnimeDetailPageData): SharedEpisodeRoute? {
    if (animeId != detail.animeId || episodeIndex !in 0..9999 || !episodeId.startsWith(LOCAL_PAIR_PREFIX)) return null
    val number = PlaybackSourceFallbackPolicy.episodeKey(lastEpisodeName).toIntOrNull() ?: return null
    if (number !in 1..9999) return null
    val key = episodeId.removePrefix(LOCAL_PAIR_PREFIX)
    if (sourceId == EnglishSource.ID) {
        val saved = EnglishStream.decode(key) ?: return null
        if (saved.showId != animeId || saved.webIndex() != episodeIndex || saved.regularNumber() != number) return null
        // TV may separate a prologue or full feature into a different playlist from the web menu.
        val exact = detail.playLists.asSequence().flatMap { it.episodeList.asSequence().withIndex() }
            .singleOrNull { it.value.episodeId == key } ?: return null
        if (PlaybackSourceFallbackPolicy.episodeKey(exact.value.episode) != number.toString()) return null
        return SharedEpisodeRoute("en${saved.server}", exact.index, lastEpisodeName)
    }
    val provider = key.substringBefore(':')
    if (sourceId != CycaniSource.SOURCE_ID || !isChineseCatalogId(animeId) || key != "$provider:$episodeIndex") return null
    return SharedEpisodeRoute(provider, episodeIndex, lastEpisodeName)
}

/**
 * Only public catalogue identities leave the TV. Room remains the single source of watch times.
 * Never write a projected checkpoint, or it could be uploaded or outlive deletion of its original.
 * Callers run these lookups on IO, outside the playback and initial page load paths.
 */
internal class LocalEpisodeLinks(cacheDirectory: File?, private val fetch: suspend (HttpUrl) -> String?) {
    private val directory = cacheDirectory?.resolve("edition-links-v2")
    private val locks = Array(32) { Mutex() }
    private val requests = Semaphore(3)
    private val memory = object : LinkedHashMap<String, Pair<Long, JsonObject>>(256, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, JsonObject>>?) = size > 512
    }
    private val api = AulamaAuthRepository.API_BASE
    private val regular = Regex("""(?:第\s*|(?:ep(?:isode)?\.?)?\s*)\d{1,4}\s*(?:集|話|话)?""", RegexOption.IGNORE_CASE)
    private val wrappedNumber = Regex("""第([0-9]{1,4})集""")

    private suspend fun lookup(url: HttpUrl, card: Boolean = false): JsonObject? {
        val key = url.toString().encodeUtf8().sha256().hex()
        return locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            val now = System.currentTimeMillis()
            synchronized(memory) { memory[key] }?.let { (expires, value) -> if (expires > now) return@withLock value }
            val file = directory?.resolve(key)
            val stored = runCatching {
                if (file != null && file.isFile && file.length() in 1L..8192L)
                    JsonParser.parseString(file.readText()).asJsonObject else null
            }.getOrNull()
            val ttl = 24 * 60 * 60 * 1000L
            if (stored != null && now - file!!.lastModified() in 0L until ttl) {
                synchronized(memory) { memory[key] = file.lastModified() + ttl to stored }
                return@withLock stored
            }
            val body = try {
                requests.withPermit { fetch(url) }
            } catch (_: java.io.IOException) { null }
            val cleaned = runCatching {
                val root = JsonParser.parseString(body ?: return@runCatching null).asJsonObject
                if (root["ok"]?.asBoolean != true) return@runCatching null
                val source = if (card) root.getAsJsonObject("item") else root
                val fields = if (card) listOf("id", "title", "poster", "canonicalId", "requestedAlias", "hidden")
                    else listOf("animeId", "episodeIndex", "episodeId", "provider", "pairedNumber", "transferTime", "providerLocked")
                if (!card && (source.has("pairedSection") ||
                    source.has("transferTime") && source["transferTime"]?.asString != "true"))
                    return@runCatching JsonObject()
                JsonObject().apply { fields.forEach { k -> source[k]?.takeIf { it.isJsonPrimitive }?.let { add(k, it) } } }
            }.getOrNull() ?: return@withLock (stored ?: JsonObject()).also {
                // A brief outage mustn't cause each row or recomposition to retry the same URL.
                synchronized(memory) { memory[key] = now + 15_000L to it }
            }
            val verified = cleaned.has(if (card) "id" else "episodeIndex")
            synchronized(memory) { memory[key] = now + (if (verified) ttl else 60_000L) to cleaned }
            if (file != null) runCatching {
                if (verified) {
                    directory?.mkdirs()
                    val tmp = File(file.path + ".tmp")
                    tmp.writeText(cleaned.toString())
                    if (!tmp.renameTo(file)) tmp.delete()
                    Unit
                } else file.delete()
            }
            cleaned
        }
    }

    private suspend fun card(id: String): JsonObject? {
        val path = if (EnglishSource.pair(id) != null) "en/preview" else if (isChineseCatalogId(id)) "preview" else return null
        val item = lookup("$api/$path".toHttpUrl().newBuilder().addPathSegment(id).build(), true) ?: return null
        val actual = item["id"]?.asString ?: return null
        return item.takeIf { actual == id || isChineseCatalogId(id) && isChineseCatalogId(actual) &&
            item["requestedAlias"]?.asString == id && item["canonicalId"]?.asString == actual }
    }

    suspend fun canonical(raw: String): String {
        val id = localCatalogId(raw)
        return if (isChineseCatalogId(id) && ':' in id) card(id)?.get("id")?.asString ?: id else id
    }

    // Resolve the title once, not once per played episode. Only a confirmed redirect
    // may unify a legacy numeric ID with a newer catalogue ID.
    suspend fun aliasesFor(records: List<VideoHistoryEntity>, owner: String, source: String, detailId: String): List<VideoHistoryEntity> {
        if (source != CycaniSource.SOURCE_ID) return emptyList()
        val id = localCatalogId(detailId)
        val groups = records.filter { it.accountKey == owner && it.sourceId == source }
            .groupBy { localCatalogId(it.animeId) }.filterKeys { it != id }
        if (groups.isEmpty()) return emptyList()
        val target = canonical(id)
        if (target.toLongOrNull() == null) return emptyList()
        val result = groups[target].orEmpty().toMutableList()
        for (batch in groups.keys.filter { ':' in it }.chunked(4)) coroutineScope {
            batch.map { key -> async { if (canonical(key) == target) groups[key].orEmpty() else emptyList() } }
                .awaitAll().forEach { result.addAll(it) }
        }
        return result.map { it.copy(animeId = detailId) }
    }

    // Warm public links once per episode during playback. The time and viewer stay in Room.
    suspend fun rememberEpisode(row: VideoHistoryEntity) {
        query(row)?.let { lookup(it) }
    }

    private fun query(row: VideoHistoryEntity): HttpUrl? {
        val id = localCatalogId(row.animeId)
        val en = row.sourceId == EnglishSource.ID && EnglishSource.pair(id) != null
        if (!en && (row.sourceId != CycaniSource.SOURCE_ID || !isChineseCatalogId(id))) return null
        val label = row.lastEpisodeName.trim()
        val number = favoriteEpisodeNumber(label)
        if (!regular.matches(label) || number == 0) return null
        val stream = if (en) EnglishStream.decode(row.episodeId)?.takeIf {
            it.showId == id && it.regularNumber() == number
        } ?: return null else null
        val index = if (stream != null) stream.webIndex() ?: return null else row.episodeIndex
        if (index !in 0..9999) return null
        val route = historyRoute(id, row.episodeId, index) ?: return null
        return "$api/en/counterpart".toHttpUrl().newBuilder().addQueryParameter("animeId", id)
            .addQueryParameter("provider", route.provider).addQueryParameter("episodeIndex", index.toString())
            .apply {
                if (stream != null) addQueryParameter("episodeId", stream.id)
                // GG expects its original "01" while AGE expects the displayed "第01集".
                else if (route.provider.startsWith("girigiri_"))
                    addQueryParameter("label", wrappedNumber.matchEntire(label)?.groupValues?.get(1) ?: label)
                else addQueryParameter("label", label)
            }.build()
    }

    suspend fun project(row: VideoHistoryEntity, detailId: String? = null): LinkedWatch? {
        val link = lookup(query(row) ?: return null) ?: return null
        if (link.has("transferTime") && link["transferTime"]?.asString != "true") return null
        val id = link["animeId"]?.asString ?: return null
        val slot = link["episodeIndex"]?.asString?.toIntOrNull()?.takeIf { it in 0..9999 } ?: return null
        val provider = link["provider"]?.asString ?: return null
        val english = row.sourceId == CycaniSource.SOURCE_ID
        val episodeId: String
        val label: String
        if (english) {
            if (provider != "en1" && provider != "en2") return null
            val ep = link["episodeId"]?.asString?.let(EnglishStream::decode) ?: return null
            if (ep.showId != id || ep.dub || ep.webIndex() != slot) return null
            val target = ep.subtitleOn(provider.last().digitToInt()) ?: return null
            val number = target.regularNumber() ?: return null
            if (target.webIndex() != slot || ep.regularNumber() != number) return null
            // Some reviewed cuts only exist on one English line. Its proof is not an episode label.
            val pinned = link.has("pairedNumber") || (link["providerLocked"]?.asBoolean ?: (target.server == 2))
            episodeId = if (pinned) LOCAL_PAIR_PREFIX + target.id else target.id
            label = "Ep $number"
        } else {
            if (!isChineseCatalogId(id) || provider != CycaniSource.SOURCE_ID &&
                provider !in PlaybackProviderParser.EXTERNAL_PROVIDERS) return null
            // A missing number from an older server cannot vouch for a shifted playlist.
            val name = link["pairedNumber"]?.asString ?: favoriteEpisodeNumber(row.lastEpisodeName)
                .takeIf { it == slot + 1 }?.toString() ?: return null
            if (!regular.matches(name) || favoriteEpisodeNumber(name) <= 0) return null
            label = "第${favoriteEpisodeNumber(name)}集"
            episodeId = "$LOCAL_PAIR_PREFIX$provider:$slot"
        }
        val targetId = detailId?.let(::localCatalogId)
        if (targetId != null && id != targetId && canonical(targetId) != id) return null
        val poster = if (detailId == null) card(id)?.let { item ->
            if (item["hidden"]?.asBoolean == true) return null
            RecommendationParser.mapItem(item)?.also { if (isSuppressedAnime(it)) return null }
        } else null
        val shown = row.copy(animeId = targetId ?: id, sourceId = if (english) EnglishSource.ID else CycaniSource.SOURCE_ID,
            animeName = poster?.title ?: row.animeName, coverUrl = poster?.imageUrl?.ifBlank { row.coverUrl } ?: row.coverUrl,
            episodeId = episodeId, lastEpisodeName = label, episodeIndex = slot, episodeCount = 0)
        return LinkedWatch(row, shown)
    }

    suspend fun resolve(
        records: List<VideoHistoryEntity>, owner: String, target: String, detailId: String? = null,
        latestOnly: Boolean = false, publish: suspend (List<LinkedWatch>) -> Unit
    ) {
        val other = if (target == EnglishSource.ID) CycaniSource.SOURCE_ID else EnglishSource.ID
        val rows = records.filter { it.accountKey == owner && it.sourceId == other }
            .sortedByDescending { it.updateTime }
        val found = mutableListOf<LinkedWatch>()
        val resolved = mutableSetOf<String>()
        for (batch in rows.chunked(6)) {
            val hits = coroutineScope {
                batch.filterNot { latestOnly && it.animeId in resolved }.map { async { project(it, detailId) } }
                    .awaitAll().filterNotNull()
            }
            if (hits.isEmpty()) continue
            found.addAll(hits)
            resolved.addAll(hits.map { it.original.animeId })
            publish(found.toList())
        }
    }
}
