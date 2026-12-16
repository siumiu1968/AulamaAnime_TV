package com.jing.sakura.home

import com.google.gson.Gson
import com.jing.sakura.http.isPublicPosterUrl
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.HomePageData
import com.jing.sakura.data.UpdateTimeLine
import java.io.File
import java.util.Calendar

/** Only the public provider catalogue. Account shelves and playback progress are loaded separately. */
internal class HomeCatalogCache(private val directory: File) {
    private val file = File(directory, "tv-public-home-v1.json")
    private val welcome = File(directory, "tv-public-welcome-v1.json")
    private val gson = Gson()

    // A disk-cached image is only useful before the schedule arrives if we know its URL.
    fun readWelcome(now: Long = System.currentTimeMillis()): List<AnimeData> = runCatching {
        if (now - welcome.lastModified() !in 0L until WELCOME_CONTENT_REFRESH_INTERVAL_MS ||
            welcome.length() !in 1L..MAX_SIZE) return emptyList()
        gson.fromJson(welcome.readText(), Array<AnimeData>::class.java).filter {
            it.title.isNotBlank() && isPublicPosterUrl(it.imageUrl)
        }
    }.getOrDefault(emptyList())

    fun saveWelcome(items: List<AnimeData>) {
        val publicItems = items.filter { isPublicPosterUrl(it.imageUrl) }.map {
            AnimeData(it.id, "", it.title, imageUrl = it.imageUrl, sourceId = it.sourceId)
        }
        if (publicItems.isNotEmpty()) saveFile(welcome, publicItems)
    }

    fun read(source: String, now: Long = System.currentTimeMillis()): HomePageData? = runCatching {
        if (now - file.lastModified() !in 0L until MAX_AGE || file.length() !in 1L..MAX_SIZE) return null
        gson.fromJson(file.readText(), HomePageData::class.java)?.takeIf { page ->
            page.sourceId == source && page.seriesList.any { it.value.isNotEmpty() } &&
                page.seriesList.all { row ->
                    row.name.isNotBlank() && row.value.all { it.sourceId == source && it.id.isNotBlank() && it.title.isNotBlank() }
                }
        }
    }.getOrNull()

    // The public home response already contains the seven day groups. Keep the
    // weekday index stable even on days without any releases or across midnight.
    fun readTimeline(source: String, now: Long = System.currentTimeMillis()): UpdateTimeLine? {
        val rows = read(source, now)?.seriesList?.associate { it.name to it.value } ?: return null
        val days = WEEKDAYS.map { label -> label to rows[label].orEmpty() }
        if (days.none { it.second.isNotEmpty() }) return null
        val day = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.DAY_OF_WEEK)
        return UpdateTimeLine((day + 5) % 7, days, fromCache = true)
    }

    fun save(page: HomePageData) {
        if (page.seriesList.none { it.value.isNotEmpty() }) return
        val compact = page.copy(seriesList = page.seriesList.take(12).map { row ->
            val limit = if (row.name in WEEKDAYS) 48 else 24
            row.copy(value = row.value.take(limit).map { item ->
                item.copy(url = "", description = item.description.take(300), favoriteAddedAtEpochMs = 0L, newEpisodeBadge = "")
            })
        })
        saveFile(file, compact)
    }

    private fun saveFile(target: File, data: Any) {
        runCatching {
            val bytes = gson.toJson(data).toByteArray()
            if (bytes.size > MAX_SIZE) return
            val tmp = File.createTempFile("tv-home", ".tmp", directory)
            try {
                tmp.writeBytes(bytes)
                tmp.renameTo(target)
            } finally {
                tmp.delete()
            }
        }
    }

    private companion object {
        val WEEKDAYS = "一二三四五六日".map { "週$it" }
        const val MAX_AGE = 6 * 60 * 60 * 1_000L
        const val MAX_SIZE = 512 * 1024L
    }
}
