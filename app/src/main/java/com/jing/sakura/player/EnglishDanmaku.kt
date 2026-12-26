package com.jing.sakura.player

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.repo.EnglishProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** These are the same two public pools used by the Chinese catalogue.
 * Only the verified Bangumi episode ID leaves the device, never a session or a media URL. */
internal object EnglishDanmaku {
    private const val LIMIT = 8L * 1024 * 1024
    private val client by lazy {
        EnglishProvider.client.newBuilder().followRedirects(false).callTimeout(6, TimeUnit.SECONDS).build()
    }

    suspend fun load(id: Int): List<Cue>? = coroutineScope {
        val original = async(Dispatchers.IO) { pool(id, "ani") }
        val backup = async(Dispatchers.IO) { pool(id, "dandanplay") }
        val first = original.await()
        val second = backup.await()
        if (first == null && second == null) null else merge(first.orEmpty(), second.orEmpty())
    }

    private fun pool(id: Int, name: String): List<Cue>? {
        val request = Request.Builder().url("https://api.animeko.org/v2/danmaku/episodes/$id/$name")
            .header("User-Agent", "siumiu1968/Aulama-Anime/1.0 (https://aulama.org/anime/)").build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body ?: return null
                if (body.contentLength() > LIMIT || body.source().request(LIMIT + 1)) return null
                parse(JsonParser.parseReader(body.charStream()).asJsonObject)
            }
        } catch (_: IOException) { null }
          catch (_: com.google.gson.JsonParseException) { null }
          catch (_: IllegalStateException) { null }
    }

    private fun JsonObject.value(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString

    internal fun parse(data: JsonObject): List<Cue>? {
        if (data.value("status") == "UNMATCHED") return emptyList()
        if (data.value("status") != "READY") return null
        val rows = data.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        return rows.asSequence().take(30000).mapNotNull {
            val row = it.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val ms = row.value("playTime")?.toLongOrNull()?.takeIf { t -> t in 0..43_200_000L }
                ?: return@mapNotNull null
            val type = when (row.value("location")) {
                "NORMAL" -> "scroll"
                "TOP" -> "top"
                "BOTTOM" -> "bottom"
                else -> return@mapNotNull null
            }
            val text = row.value("text")?.take(512)?.replace(tags, "")?.replace(controls, " ")
                ?.trim()?.take(80)?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            Cue(ms, text, type, row.value("color")?.toIntOrNull()?.takeIf { c -> c in 0..0xffffff } ?: 0xffffff)
        }.toList()
    }

    private val tags = Regex("<[^>]*>")
    private val controls = Regex("[\\x00-\\x1f]")

    internal fun merge(first: List<Cue>, second: List<Cue>): List<Cue> {
        val times = first.groupBy({ it.text }, { it.ms }).mapValues { it.value.sorted() }
        val all = (first + second.filter { cue ->
            val seen = times[cue.text] ?: return@filter true
            val pos = seen.binarySearch(cue.ms - 500)
            pos < 0 && (seen.getOrNull(-pos - 1) ?: Long.MAX_VALUE) > cue.ms + 500
        }).sortedBy { it.ms }
        if (all.size <= 12000) return all
        return List(12000) { all[(it.toLong() * (all.size - 1) / 11999).toInt()] }
    }
}
