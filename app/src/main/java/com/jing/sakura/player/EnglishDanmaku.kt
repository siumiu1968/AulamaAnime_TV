package com.jing.sakura.player

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jing.sakura.repo.EnglishEditions
import com.jing.sakura.repo.EnglishProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/** English-language reactions matched to the exact release and episode.
 * Never infer playback times from post dates, or fall back to another language. */
internal object EnglishDanmaku {
    private const val LIMIT = 2L * 1024 * 1024
    private val client by lazy {
        EnglishProvider.client.newBuilder().followRedirects(false).callTimeout(6, TimeUnit.SECONDS).build()
    }

    // Only public identifiers leave the device. No account, URL, username or progress is needed.
    private const val THREADS = """query(${'$'}id:Int!,${'$'}q:String!){
        Page(page:1,perPage:20){threads(mediaCategoryId:${'$'}id,categoryId:5,search:${'$'}q,sort:ID){
          id title mediaCategories{id idMal}
        }}
        Media(id:${'$'}id,type:ANIME,isAdult:false){
          id idMal isAdult episodes duration externalLinks{site url} streamingEpisodes{site title url}
        }
    }"""
    private const val COMMENTS = """query(${'$'}id:Int!,${'$'}page:Int!){
        Page(page:${'$'}page,perPage:50){
          pageInfo{hasNextPage} threadComments(threadId:${'$'}id,sort:ID){threadId comment(asHtml:false)}
        }
    }"""
    private val title = Regex("""(?:^|[-–—:]\s*)Episode\s+0*(\d{1,4})\s+Discussion(?:\s+\(Final\))?\s*$""", RegexOption.IGNORE_CASE)
    private val time = Regex("""(?<![\w:./+-])(?:(\d):([0-5]\d)|(\d{1,3})):([0-5]\d)(?![\w:])""")
    private val anyTime = Regex("""\d+:\d+""")
    private val unsafe = Regex(
        """https?://|www\.|[<>@|~]|!\[|\[/?spoiler|\b(?:spoilers?|manga|next episode|chapter|ending explained)\b|""" +
            """\d\s*(?:[ap]\.?m\.?|utc|gmt|jst|pst|pdt|est|edt)\b|[\p{Cf}\p{Cc}]""", RegexOption.IGNORE_CASE
    )
    private val clock = Regex(
        """\b(?:yesterday|tomorrow|noon|midnight|[a-z]+day|released? at|came out at|o'clock|at night|""" +
            """in the (?:morning|afternoon|evening)|ep(?:isode)?\.?\s*#?\d+)\b""", RegexOption.IGNORE_CASE
    )
    private val atTime = Regex("""(?<![\w@])@\s*(?=\d{1,3}:\d\d\b)""")
    private val navigation = Regex(
        """\b(?:skip (?:to|intro|recap|the intro|the recap)|intro ends?|start time|of a (?:huge )?recap)\b|""" +
            """^(?:starts?(?: at)?|i['’]ll be back)[.! ]*$""", RegexOption.IGNORE_CASE
    )
    private val marker = Regex("""\b(?:at|from|around|after|before|until|since|starts?|timestamp|in)\s*$""", RegexOption.IGNORE_CASE)
    private val word = Regex("[a-z]+(?:'[a-z]+)?")
    // Short, ambiguous replies are better left off the screen. Latin letters alone don't establish English.
    private val englishWords = (
        "the this that these those you your he's she's it's they their we our what where when why how who " +
        "just was were is are have had and but with from for his her she him really too very " +
        "did didn't can't believe can could would should here there look looks love loved best better " +
        "ever seen animation scene part fight voice music song moment makes made got like think " +
        "amazing awesome beautiful hilarious funny cute cool insane wow bro dude right now again time still " +
        "i'm i've don't never know only my absolutely finally perfect crying cried laugh laughed"
    ).split(' ').toSet()
    private val shortReactions = setOf("wow", "lmao", "lol", "omg", "bruh", "amazing", "awesome", "insane", "beautiful", "hilarious")
    private val taggedWords = (
        "i he it at to on does them its all even said nough died not then if be been so " +
        "out an in do see off get go which into more back eyes face reference soundtrack lines dub " +
        "playing plays watching watched much actually such than name something someone way " +
        "y'all having loves specifically cant breath self little run guy guy's lol lucky gets " +
        "everyone people talking someone other missed good great perfect ending beginning felt hear"
    ).split(' ').toSet()
    private val cheer = Regex("""aw+ ye+a+h+""")
    private val scenePrompts = setOf("look", "rewind", "pause", "watch", "listen")
    private fun JsonObject.obj(name: String) = get(name)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.field(name: String) = get(name)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.rows(name: String) = get(name)?.takeIf { it.isJsonArray }?.asJsonArray

    internal fun thread(page: JsonObject, episode: EnglishEpisode): Int? =
        page.rows("threads")?.mapNotNull { item ->
            val row = item.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val media = row.rows("mediaCategories")?.singleOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
                ?: return@mapNotNull null
            if (media.field("id")?.toIntOrNull() != episode.aniId) return@mapNotNull null
            if (media.field("idMal")?.toIntOrNull() != episode.malId &&
                !(EnglishEditions.shared(episode) && media.get("idMal")?.isJsonNull == true)) return@mapNotNull null
            val n = title.find(row.field("title").orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            row.field("id")?.toIntOrNull()?.takeIf { it > 0 && n == episode.number }
        }?.singleOrNull()

    internal fun timedLine(
        line: String, durationMs: Long?, taggedEnglish: Boolean = false, atSeconds: Long? = null
    ): Cue? {
        if (line.length > 512) return null
        val s = if (taggedEnglish) line.trim().replace(atTime, "at ") else line.trim()
        if (s.length !in 2..256 || unsafe.containsMatchIn(s) || clock.containsMatchIn(s)) return null
        val text: String
        val ms: Long
        if (atSeconds != null && !anyTime.containsMatchIn(s)) {
            if (atSeconds !in 0..86400) return null
            ms = atSeconds * 1000
            text = s
        } else {
            if (anyTime.findAll(s).count() != 1) return null
            val match = time.findAll(s).singleOrNull() ?: return null
            val (h, m, min, sec) = match.destructured
            val seconds = (h.toLongOrNull() ?: 0) * 3600 + (m + min).toLong() * 60 + sec.toLong()
            if (atSeconds != null && atSeconds != seconds) return null
            ms = seconds * 1000
            val before = s.substring(0, match.range.first).trimEnd(' ', '[', '(')
            val after = s.substring(match.range.last + 1).trimStart(' ', ']', ')', '-', '–', '—', '.', ',')
            if (before.isNotEmpty() && after.isNotEmpty() && !marker.containsMatchIn(before)) return null
            text = when {
                before.isEmpty() || before.equals("at", ignoreCase = true) -> after
                after.isEmpty() -> before.replace(marker, "").trimEnd()
                else -> s // Preserve the wording of timestamps embedded in a sentence.
            }
        }
        if (ms >= (durationMs?.takeIf { it > 0 } ?: 24 * 60_000L)) return null
        if (text.length !in 2..160 || text.any { it.isLetter() && it !in 'a'..'z' && it !in 'A'..'Z' }) return null
        if (navigation.containsMatchIn(text)) return null
        val words = word.findAll(text.lowercase(Locale.ROOT).replace('’', '\'')).map { it.value }.toList()
        val signals = words.filter { it in englishWords || (taggedEnglish && it in taggedWords) }.distinct().size
        val shortPhrase = taggedEnglish &&
            (words.singleOrNull() in scenePrompts || (words.size in 3..4 && "the" in words) ||
                (words.size == 2 && cheer.matches(words.joinToString(" "))))
        if (words.singleOrNull() !in shortReactions && !shortPhrase && signals < maxOf(2, words.size / 4)) return null
        return Cue(ms, text, "scroll", 0xffffff)
    }

    internal fun parse(page: JsonObject, thread: Int, durationMs: Long?): List<Cue>? =
        page.rows("threadComments")?.asSequence()?.take(50)?.mapNotNull { item ->
            val row = item.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            if (row.field("threadId")?.toIntOrNull() != thread) return@mapNotNull null
            val text = row.field("comment")?.takeIf { it.length <= 4096 } ?: return@mapNotNull null
            if ("~!" in text || "!~" in text || ">!" in text || "[spoiler" in text.lowercase(Locale.ROOT)) return@mapNotNull null
            text
        }?.flatMap { it.lineSequence().take(40) }?.mapNotNull { timedLine(it, durationMs) }
            ?.distinctBy { it.ms to it.text.lowercase(Locale.ROOT) }?.sortedBy { it.ms }?.toList()

    private fun query(document: String, id: Int, page: Int = 1, search: String? = null): JsonObject? {
        val body = JsonObject().apply {
            addProperty("query", document)
            add("variables", JsonObject().apply {
                addProperty("id", id)
                if (search != null) addProperty("q", search) else addProperty("page", page)
            })
        }
        val request = Request.Builder().url("https://graphql.anilist.co")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        return requestJson(request)?.takeIf { it.isJsonObject }?.asJsonObject?.obj("data")
    }

    internal fun requestJson(builder: Request.Builder): JsonElement? {
        val request = builder.header("User-Agent", "AulamaAnime-TV/1.0 (https://aulama.org/anime/)")
            .header("Accept", "application/json").build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val payload = response.body ?: return null
                if (payload.contentLength() > LIMIT || payload.source().request(LIMIT + 1)) return null
                JsonParser.parseReader(payload.charStream())
            }
        } catch (_: IOException) { null }
          catch (_: com.google.gson.JsonParseException) { null }
          catch (_: IllegalStateException) { null }
    }

    // Public episode threads. Ignore original post dates and unattributed imports.
    internal fun taizen(data: JsonObject, episode: EnglishEpisode, durationMs: Long?): List<Cue>? {
        if (data.field("ok") != "true") return null
        val series = data.get("series")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        if (series.field("id")?.toIntOrNull() != episode.aniId || series.field("isAdult") != "false" ||
            data.field("episode")?.toIntOrNull() != episode.number) return null
        return data.rows("comments")?.asSequence()?.take(80)?.mapNotNull { item ->
            val row = item.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            if (row.field("source") != "taizen" || row.field("parent_id") != null ||
                row.field("spoiler") == "true" || row.field("is_spoiler") == "true" ||
                row.field("deleted") == "true") return@mapNotNull null
            timedLine(row.field("body") ?: return@mapNotNull null, durationMs)?.copy(source = CommentSource.Taizen)
        }?.distinctBy { it.ms to it.text.lowercase(Locale.ROOT) }?.sortedBy { it.ms }?.toList()
    }

    private suspend fun discussion(page: JsonObject?, episode: EnglishEpisode, duration: Long?): List<Cue>? {
        if (page?.rows("threads") == null) return null
        val id = thread(page, episode) ?: return emptyList()
        currentCoroutineContext().ensureActive()
        val first = query(COMMENTS, id, 1)?.obj("Page") ?: return null
        val cues = parse(first, id, duration) ?: return null
        if (first.get("pageInfo")?.takeIf { it.isJsonObject }?.asJsonObject?.field("hasNextPage") != "true")
            return cues
        currentCoroutineContext().ensureActive()
        val more = query(COMMENTS, id, 2)?.obj("Page")?.let { parse(it, id, duration) }
        return (cues + more.orEmpty()).distinctBy { it.ms to it.text.lowercase(Locale.ROOT) }.sortedBy { it.ms }
    }

    internal fun merge(primary: List<Cue>?, extra: List<Cue>?): List<Cue>? {
        val cues = (primary.orEmpty() + extra.orEmpty())
            .distinctBy { it.ms to it.text.lowercase(Locale.ROOT) }.sortedBy { it.ms }
        return if (cues.isEmpty() && (primary == null || extra == null)) null else cues
    }

    suspend fun load(episode: EnglishEpisode): List<Cue>? = withContext(Dispatchers.IO) {
        if (!EnglishEditions.sharesTimeline(episode)) return@withContext emptyList()
        val data = query(THREADS, episode.aniId, search = "Episode ${episode.number} Discussion")
        currentCoroutineContext().ensureActive()
        val media = data?.obj("Media")
        val duration = EnglishPlaybackTiming.cached(episode.id)?.episodeLengthMs?.takeIf { it > 0 }
            ?: media?.field("duration")?.toLongOrNull()?.takeIf { it in 1..1440 }?.times(60_000)
        val match = media?.let { CrunchyrollEpisodes.match(it, episode) }
        val archive = async {
            if (!BoarChat.enabled) return@async emptyList()
            for (id in match?.threadIds.orEmpty()) {
                currentCoroutineContext().ensureActive()
                val cues = BoarChat.read(id, duration) ?: return@async null
                if (cues.isNotEmpty()) return@async cues
            }
            emptyList()
        }
        val primary = merge(discussion(data?.obj("Page"), episode, duration), archive.await())
        if (!primary.isNullOrEmpty()) return@withContext primary
        currentCoroutineContext().ensureActive()
        val url = "https://taizen.moe/api/v1/comments?anilist=${episode.aniId}&episode=${episode.number}&sort=top&limit=80"
        val backup = requestJson(Request.Builder().url(url))?.takeIf { it.isJsonObject }
            ?.let { taizen(it.asJsonObject, episode, duration) }
        if (!backup.isNullOrEmpty()) return@withContext backup
        currentCoroutineContext().ensureActive()
        val fallback = match?.let { DanMage.read(it.watchKey, duration) }
        if (!fallback.isNullOrEmpty()) fallback else if (primary == null) null else backup ?: primary
    }
}
