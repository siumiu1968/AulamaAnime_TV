package com.jing.sakura.repo

import com.google.gson.JsonParser
import com.jing.sakura.data.EnglishCatalog
import com.jing.sakura.auth.AulamaAuthRepository
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.Locale

/** The public feed contains only season IDs, release years and approved cover URLs. */
internal class EnglishArtwork(
    private val url: String = AulamaAuthRepository.ENGLISH_ARTWORK_URL,
    private val client: OkHttpClient = EnglishProvider.client.newBuilder()
        .followRedirects(false).callTimeout(3, TimeUnit.SECONDS).build()
) {
    private data class Poster(val year: Int?, val url: String)
    private data class Index(val posters: Map<Pair<Int, Int>, Poster>, val aliases: List<Pair<String, String>>)
    @Volatile private var index: Index? = null
    private var checked = 0L
    private var interval = 0L
    private var etag: String? = null
    private var authorized = false

    fun cover(ani: Int, mal: Int, year: String, bundled: String?): String? {
        val latest = index ?: return bundled
        val row = latest.posters[ani to mal] ?: return null
        val expected = year.toIntOrNull()
        return row.url.takeIf { expected == null || row.year == null || row.year == expected }
    }

    private fun key(value: String) = value.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)

    fun searchTitles(query: String): List<String> {
        val term = key(query)
        if (term.length < 2) return emptyList()
        return index?.aliases.orEmpty().asSequence()
            .filter { (alias, _) -> alias == term || term.length >= 4 && alias.startsWith(term) }
            .sortedBy { it.first.length }
            .map { it.second }.distinct().take(3).toList()
    }

    private fun parse(data: String): Index {
        val root = JsonParser.parseString(data).asJsonObject
        require(root["version"].asInt == 1)
        val posters = root.getAsJsonArray("posters")
        require(posters.size() in 1..30000)
        val result = mutableMapOf<Pair<Int, Int>, Poster>()
        for (record in posters) {
            val values = record.asJsonArray
            require(values.size() == 4)
            val key = values[0].asInt to values[1].asInt
            val year = values[2].takeUnless { it.isJsonNull }?.asInt
            val image = values[3].asString
            require(key.first > 0 && key.second > 0 && key !in result)
            require(EnglishCatalog.isAllowedCover(image))
            result[key] = Poster(year, image)
        }
        val aliases = root.getAsJsonArray("aliases")?.map { item ->
            val row = item.asJsonArray
            require(row.size() == 2)
            val name = row[0].asString
            val local = row[1].asString
            require(name.length in 1..500 && local.length in 1..300 && "://" !in local)
            key(name) to local
        }.orEmpty()
        return Index(result, aliases)
    }

    // Called on Dispatchers.IO alongside AniList. Concurrent home and login requests share one check.
    @Synchronized
    fun refresh(dir: File, now: Long = System.currentTimeMillis(), auth: AulamaAuthRepository? = null) {
        val base = auth?.englishArtworkRequest() ?: Request.Builder().url(url).build()
        val approved = base.header("Authorization") != null
        if (authorized == approved && now - checked in 0 until interval) return
        authorized = approved
        checked = now
        interval = TimeUnit.MINUTES.toMillis(2)
        val saved = File(dir, "english-artwork-v1.json")
        if (index == null && saved.length() in 1L..MAX_BYTES) {
            index = runCatching { parse(saved.readText()) }.getOrNull()
        }
        try {
            val request = base.newBuilder().apply {
                etag?.let { header("If-None-Match", it) }
            }.build()
            client.newCall(request).execute().use { response ->
                if (response.code == 304 && index != null) {
                    interval = FRESH
                    return
                }
                if (response.code != 200) return
                val source = response.body?.source() ?: return
                if (source.request(MAX_BYTES + 1)) return
                val data = source.readUtf8()
                val next = parse(data)
                if (next.posters.size * 10 < (index?.posters?.size ?: 0) * 9) return
                if (next != index) {
                    val temp = File.createTempFile("artwork-", ".tmp", dir)
                    try {
                        temp.writeText(data)
                        if (!temp.renameTo(saved)) return
                    } finally {
                        temp.delete()
                    }
                    index = next
                }
                etag = response.header("ETag")
                interval = FRESH
            }
        } catch (_: IOException) {
            // A connection failure must not affect English playback or the last good copy.
        } catch (_: RuntimeException) {
            // A malformed or incomplete response is not a new catalogue.
        }
    }

    private companion object {
        const val MAX_BYTES = 4L * 1024 * 1024
        val FRESH = TimeUnit.MINUTES.toMillis(15)
    }
}
