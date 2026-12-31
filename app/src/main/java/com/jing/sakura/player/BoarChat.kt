package com.jing.sakura.player

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.jing.sakura.SakuraApplication
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.IOException
import java.util.Locale

/** Read a single public episode as a guest. No profiles, account cookies or stored posts. */
internal object BoarChat {
    private const val LIMIT = 200
    private val host = Regex("""https://[a-z0-9]{20}\.supabase\.co""")
    private val guest = Regex("""sb_publishable_[a-zA-Z0-9_-]{16,200}""")
    private fun JsonObject.field(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private class Settings(val base: String, val publishable: String)
    private val settings: Settings? by lazy {
        try {
            SakuraApplication.context.assets.open("boarchat-public.json").bufferedReader().use { reader ->
                val config = JsonParser.parseReader(reader).takeIf { it.isJsonObject }?.asJsonObject
                val base = config?.field("url") ?: return@use null
                val key = config.field("publishable") ?: return@use null
                if (host.matches(base) && guest.matches(key)) Settings(base, key) else null
            }
        } catch (_: IOException) { null }
          catch (_: JsonParseException) { null }
    }
    val enabled get() = settings != null

    private val whitespace = Regex("""[ \t\r\n]+""")
    private fun JsonObject.hidden() = field("is_spoiler") != "false" || field("reports_count")?.toIntOrNull() !in 0..4

    internal fun parse(rows: JsonArray, id: String, durationMs: Long?): List<Cue> {
        val candidates = rows.asSequence().take(LIMIT).mapNotNull { item ->
            val row = item.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            if (row.field("episode_id") != id || row.field("platform") != "crunchyroll" ||
                row.field("language") != "en" || row.field("is_deleted") != "false") return@mapNotNull null
            val raw = row.field("content")?.takeIf { it.length <= 512 } ?: return@mapNotNull null
            row to raw.trim().replace(whitespace, " ")
        }.toList()
        // An archived comment can have a second, unmarked copy. Honour the stricter flag on either.
        val hidden = candidates.mapNotNull { (row, text) -> if (row.hidden()) text.lowercase(Locale.ROOT) else null }.toSet()
        return candidates.asSequence().mapNotNull { (row, text) ->
            if (text.lowercase(Locale.ROOT) in hidden) return@mapNotNull null
            val field = row.get("timecode_seconds")?.takeUnless { it.isJsonNull }
            val seconds = field?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asString?.toLongOrNull()?.takeIf { it in 0..86400 }
            if (field != null && seconds == null) return@mapNotNull null
            EnglishDanmaku.timedLine(text, durationMs, taggedEnglish = true, atSeconds = seconds)
                ?.copy(source = CommentSource.BoarChat)
        }.distinctBy { it.ms to it.text.lowercase(Locale.ROOT) }.sortedBy { it.ms }.toList()
    }

    internal fun read(id: String, durationMs: Long?): List<Cue>? {
        val config = settings ?: return emptyList()
        val url = (config.base + "/rest/v1/comments").toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("select", "episode_id,platform,content,is_spoiler,language,timecode_seconds,is_deleted,reports_count")
            ?.addQueryParameter("episode_id", "eq." + id)
            ?.addQueryParameter("platform", "eq.crunchyroll")
            ?.addQueryParameter("language", "eq.en")
            ?.addQueryParameter("is_deleted", "eq.false")
            ?.addQueryParameter("or", "(timecode_seconds.not.is.null,content.match.[0-9]:[0-9])")
            ?.addQueryParameter("order", "created_at.desc,id.desc")
            ?.addQueryParameter("limit", LIMIT.toString())?.build() ?: return null
        val request = Request.Builder().url(url).header("apikey", config.publishable)
        val rows = EnglishDanmaku.requestJson(request)?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        return parse(rows, id, durationMs)
    }
}
