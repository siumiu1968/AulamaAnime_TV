package com.jing.sakura.detail

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.EnglishCatalog
import com.jing.sakura.data.EnglishRelease
import com.jing.sakura.http.isEditorialPosterUrl
import com.jing.sakura.http.isEnglishCover
import com.jing.sakura.http.posterBackups
import com.jing.sakura.http.preferredPosterUrl
import com.jing.sakura.repo.EnglishSource
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Reusable catalogue data only. Watch progress and favourites remain in their own stores. */
class DetailPageCache(
    private val directory: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val usableSpace: () -> Long = { directory.usableSpace.takeIf { it > 0 } ?: directory.parentFile?.usableSpace ?: 0L }
) {
    data class Entry(
        val detail: AnimeDetailPageData,
        val savedAt: Long,
        val enrichedAt: Long,
        val revision: String? = null
    ) {
        fun needsEnrichment(nowMs: Long): Boolean =
            detail.otherAnimeList.isEmpty() || enrichedAt <= 0 || nowMs < enrichedAt ||
                nowMs - enrichedAt >= ENRICHMENT_AGE_MS

        fun isBehind(expectedEpisodes: Int, release: EnglishRelease? = null): Boolean {
            if (expectedEpisodes == ANNOUNCED || detail.releaseChanged(release)) return true
            // A missing slot or a deliberately shorter default line need not mean a stale menu.
            val published = detail.englishRelease?.count
                ?: detail.playLists.getOrNull(detail.defaultPlayListIndex)?.episodeList?.size ?: 0
            return expectedEpisodes > published
        }

        fun isStaleRevision(remoteRevision: String?): Boolean =
            !remoteRevision.isNullOrBlank() && remoteRevision != revision

        fun mergeCore(fresh: AnimeDetailPageData, sourceId: String): AnimeDetailPageData =
            fresh.copy(otherAnimeList = mergeRelatedAnime(detail.otherAnimeList, fresh.otherAnimeList, sourceId))
    }

    private data class Rating(val score: Int, val savedAt: Long)
    private val gson = Gson()
    private val memory = ConcurrentHashMap<String, Entry>()

    fun peek(sourceId: String, animeId: String): Entry? =
        memory[detailKey(sourceId, animeId)]?.takeIf { validAge(it.savedAt, DETAIL_AGE_MS) }

    @Synchronized
    fun get(sourceId: String, animeId: String): Entry? {
        trim()
        peek(sourceId, animeId)?.let { return it }
        val key = detailKey(sourceId, animeId)
        val entry = runCatching {
            read(key, Entry::class.java)?.takeIf {
                validAge(it.savedAt, DETAIL_AGE_MS) && it.detail.animeId == animeId &&
                    it.detail.animeName.isNotBlank() && it.detail.hasEpisodes
            }
        }.getOrNull() ?: return null
        remember(key, entry)
        return entry
    }

    @Synchronized
    fun put(
        sourceId: String,
        detail: AnimeDetailPageData,
        enrichedAt: Long = 0L,
        checkedAt: Long = now(),
        revision: String? = null
    ) {
        if (detail.animeId.isBlank()) return
        val key = detailKey(sourceId, detail.animeId)
        if (!detail.hasEpisodes) {
            // A catalogue announcement is valid now but cannot stand in for tomorrow's release.
            memory.remove(key)
            runCatching { File(directory, "$key.json").delete() }
            return
        }
        val entry = Entry(detail.copy(otherAnimeList = detail.otherAnimeList.take(24),
            lastPlayEpisodePosition = 0 to 0), checkedAt, enrichedAt, revision)
        remember(key, entry)
        persistentDetail(entry.detail)?.let { write(key, entry.copy(detail = it)) }
    }

    @Synchronized
    internal fun updateSeriesFinished(sourceId: String, animeId: String, finished: Boolean) {
        val entry = get(sourceId, animeId) ?: return
        if (entry.detail.seriesFinished == finished) return
        // A preview only verifies the status. Keep the original episode and related-title expiry.
        put(sourceId, entry.detail.copy(seriesFinished = finished), entry.enrichedAt, entry.savedAt, entry.revision)
    }

    @Synchronized
    fun rating(accountEmail: String, animeId: String): Int? {
        if (accountEmail.isBlank()) return null
        trim()
        val entry = read(key("rating", accountEmail.trim().lowercase(Locale.ROOT), animeId), Rating::class.java)
        return entry?.takeIf { validAge(it.savedAt, RATING_AGE_MS) && it.score in 0..5 }?.score
    }

    @Synchronized
    fun putRating(accountEmail: String, animeId: String, score: Int) {
        if (accountEmail.isBlank() || score !in 0..5) return
        write(key("rating", accountEmail.trim().lowercase(Locale.ROOT), animeId), Rating(score, now()))
    }

    private fun validAge(savedAt: Long, maxAge: Long): Boolean =
        savedAt > 0 && now() >= savedAt && now() - savedAt < maxAge

    private fun persistentDetail(detail: AnimeDetailPageData): AnimeDetailPageData? = runCatching {
        detail.copy(playLists = detail.playLists.map { line ->
            line.copy(episodeList = line.episodeList.map episode@{ episode ->
                val id = episode.episodeId
                if (id.startsWith("http", ignoreCase = true)) return null
                if (!id.startsWith("cycapi:")) return@episode episode
                val json = JsonParser.parseString(checkNotNull(id.removePrefix("cycapi:").decodeBase64()).utf8()).asJsonObject
                if (!json.get("u")?.asString.isNullOrBlank()) {
                    // Persist stable section/title/provider references, never a signed media URL.
                    val resolvable = listOf("ws", "wt", "xp").any { !json.get(it)?.asString.isNullOrBlank() }
                    if (!resolvable) return null
                    json.addProperty("u", "")
                }
                episode.copy(episodeId = "cycapi:" + json.toString().encodeUtf8().base64())
            })
        })
    }.getOrNull()

    private fun remember(key: String, entry: Entry) {
        memory[key] = entry
        if (memory.size > MAX_MEMORY_ENTRIES) {
            memory.entries.minByOrNull { it.value.savedAt }?.let { memory.remove(it.key, it.value) }
        }
    }

    private fun <T> read(key: String, type: Class<T>): T? = runCatching {
        val file = File(directory, "$key.json")
        if (!file.isFile || file.length() > MAX_FILE_BYTES) return null
        gson.fromJson(file.readText(), type)
    }.getOrNull()

    private fun write(key: String, value: Any) {
        // A full disk or corrupt disposable cache must never prevent opening a title.
        runCatching {
            directory.mkdirs()
            trim()
            if (usableSpace() < MIN_FREE_BYTES) return
            val json = gson.toJson(value)
            if (json.toByteArray().size > MAX_FILE_BYTES) return
            val target = File(directory, "$key.json")
            val temporary = File.createTempFile("detail-", ".tmp", directory)
            try {
                temporary.writeText(json)
                check(temporary.renameTo(target))
                target.setLastModified(now())
            } finally {
                temporary.delete()
            }
            trim()
        }
    }

    /** Only this disposable cache directory is touched; no account/history data is removed. */
    private fun trim() {
        runCatching {
            val files = directory.listFiles { file -> file.extension == "json" }.orEmpty()
            if (usableSpace() < MIN_FREE_BYTES) {
                files.forEach(File::delete)
                return
            }
            val retained = files.filter { file ->
                val age = now() - file.lastModified()
                if (age < 0 || age >= DETAIL_AGE_MS || file.length() > MAX_FILE_BYTES) {
                    file.delete()
                    false
                } else true
            }.sortedByDescending(File::lastModified)
            var total = 0L
            retained.forEachIndexed { index, file ->
                total += file.length()
                if (index >= MAX_ENTRIES || total > MAX_DISK_BYTES) file.delete()
            }
        }
    }

    // Previous English cards did not retain alternate covers. Keep other catalogues and history.
    private fun detailKey(sourceId: String, animeId: String) =
        key(if (sourceId == EnglishSource.ID) "detail-v7" else "detail-v4", sourceId, animeId)

    private fun key(kind: String, scope: String, animeId: String): String =
        MessageDigest.getInstance("SHA-256").digest("$kind\u0000$scope\u0000$animeId".toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        private const val MAX_ENTRIES = 120
        private const val MAX_MEMORY_ENTRIES = 16
        private const val MAX_FILE_BYTES = 220_000L
        private const val MAX_DISK_BYTES = 8L * 1024L * 1024L
        private const val MIN_FREE_BYTES = 64L * 1024L * 1024L
        private const val DETAIL_AGE_MS = 7L * 24L * 60L * 60L * 1_000L
        private const val ENRICHMENT_AGE_MS = 6L * 60L * 60L * 1_000L
        private const val RATING_AGE_MS = 15L * 60L * 1_000L
    }
}

internal fun AnimeDetailPageData.releaseChanged(release: EnglishRelease?): Boolean =
    release != null && release != englishRelease

// A newly loaded card can replace or remove an edit before the detail cache expires.
internal fun AnimeDetailPageData.withCardPoster(cardUrl: String): AnimeDetailPageData {
    if (cardUrl.isBlank() || cardUrl == imageUrl) return this
    if (EnglishSource.pair(animeId) != null) {
        if (EnglishCatalog.isAllowedCover(cardUrl)) {
            return copy(imageUrl = cardUrl, posterAlternates = posterBackups(cardUrl,
                posterAlternates.orEmpty().filter(::isEnglishCover) + listOf(imageUrl).filter(::isEnglishCover)))
        }
        if (isEnglishCover(cardUrl) && !isEditorialPosterUrl(imageUrl) && imageUrl.isNotBlank()) {
            return copy(posterAlternates = posterBackups(imageUrl, posterAlternates.orEmpty() + cardUrl))
        }
    }
    return if (isEditorialPosterUrl(cardUrl) || isEditorialPosterUrl(imageUrl) || imageUrl.isBlank())
        copy(imageUrl = cardUrl) else this
}

internal fun AnimeDetailPageData.withCatalogPoster(item: AnimeData?): AnimeDetailPageData {
    if (item == null || item.imageUrl.isBlank()) return this
    if (EnglishSource.pair(animeId) == null) return copy(imageUrl = preferredPosterUrl(imageUrl, item.imageUrl))
    if (item.id != animeId || item.sourceId != EnglishSource.ID) return this
    if (!EnglishCatalog.isAllowedCover(item.imageUrl) && !isEnglishCover(item.imageUrl)) return this
    val previousEnglish = (listOf(imageUrl) + posterAlternates.orEmpty()).filter(::isEnglishCover)
    return copy(imageUrl = item.imageUrl, posterAlternates = posterBackups(item.imageUrl,
        item.posterAlternates.orEmpty() + previousEnglish))
}

// Older builds cached some forthcoming titles with a single placeholder from a backup source.
private const val ANNOUNCED = -1
private val releasedEpisode = Regex(
    """^\s*(?:更新至\s*第?|全|第|ep(?:isode)?\.?)?\s*(\d{1,4})(?:集|\s|[·・•|]|$)""",
    RegexOption.IGNORE_CASE
)

internal fun detailExpectedEpisodeCount(episodeInfo: String): Int {
    // The English schedule appends the broadcast day and time to the public release status.
    val status = episodeInfo.substringBefore('·').trim()
    if (isUpcomingStatus(status) || status.equals("Awaiting English release", ignoreCase = true)) return ANNOUNCED
    return releasedEpisode.find(episodeInfo)?.groupValues?.get(1)?.toIntOrNull() ?: 0
}
