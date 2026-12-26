package com.jing.sakura.repo

import com.google.gson.JsonObject
import com.jing.sakura.SakuraApplication
import com.jing.sakura.auth.AulamaAuthRepository
import com.google.gson.JsonParser
import com.jing.sakura.data.*
import com.jing.sakura.player.EnglishEpisode
import com.jing.sakura.player.EnglishPlaybackTiming
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import com.jing.sakura.player.EnglishStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import java.io.IOException
import java.util.Calendar

/** English metadata, episode numbering and streams share a verified AniList/MAL pair. */
internal class EnglishSource(private val auth: AulamaAuthRepository? = null) : AnimationSource {
    override val sourceId = ID
    override val name = "English"
    override val pageSize = 24
    override fun supportSearch() = true
    override fun supportSearchByCategory() = true
    override fun supportTimeline() = true

    private suspend fun query(document: String, variables: JsonObject = JsonObject()) = withContext(Dispatchers.IO) {
        // The first home request can finish before the UI has loaded the shared poster index.
        try {
            EnglishCatalog.load(SakuraApplication.context)
        } catch (_: IOException) {
            // The provider also has full-size covers.
        } catch (_: com.google.gson.JsonParseException) {
            // An invalid optional index should not interrupt browsing.
        }
        // The enclosing scope joins this lookup before converting media to cards.
        launch { artwork.refresh(SakuraApplication.context.cacheDir, auth = auth) }
        val body = JsonObject().apply { addProperty("query", document); add("variables", variables) }
        val request = Request.Builder().url("https://graphql.anilist.co")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        EnglishProvider.client.newCall(request).execute().use { result ->
            if (!result.isSuccessful) throw IOException("English catalog unavailable (${result.code})")
            val json = result.body?.charStream()?.let { JsonParser.parseReader(it) }
            json?.asJsonObject?.obj("data") ?: throw IOException("English catalog unavailable")
        }
    }

    override suspend fun fetchHomePageData(): HomePageData {
        val data = query("""{
            hot:Page(perPage:16){media($FILTER,sort:TRENDING_DESC){$FIELDS}}
            popular:Page(perPage:16){media($FILTER,sort:POPULARITY_DESC){$FIELDS}}
            films:Page(perPage:16){media($FILTER,format:MOVIE,sort:TRENDING_DESC){$FIELDS}}
        }""")
        val rows = listOf("hot" to "Trending", "popular" to "Popular", "films" to "Movies").mapNotNull { (key, title) ->
            val items = data.obj(key)?.objects("media").orEmpty().mapNotNull(::card)
            if (items.isEmpty()) null else NamedValue(title, items)
        }
        if (rows.isEmpty()) throw IOException("No titles available")
        return HomePageData(ID, rows)
    }

    override suspend fun fetchDetailPage(animeId: String): AnimeDetailPageData {
        val id = pair(animeId)?.first ?: throw IOException("Unknown English title")
        val media = query("""query(${'$'}id:Int!){Media(id:${'$'}id,type:ANIME,isAdult:false){
            $FIELDS airingSchedule(notYetAired:false,perPage:1){pageInfo{total}} relations{nodes{type isAdult $FIELDS}}
        }}""", JsonObject().apply { addProperty("id", id) }).obj("Media") ?: throw IOException("Title unavailable")
        return detail(media, animeId)
    }

    override suspend fun fetchVideoUrl(animeId: String, episodeId: String): Resource<AnimationSource.VideoUrlResult> {
        val episode = EnglishStream.decode(episodeId)
        if (episode == null || episode.showId != animeId) return Resource.Error("Unknown English episode")
        val selected = episode.copy(dub = false)
        val route = EnglishEditions.playback(selected) ?: return Resource.Error("Unknown English episode")
        return coroutineScope {
            // Only the season/episode keys go to Aulama. Never pass playback URLs,
            // third-party tokens or saved account headers between services.
            val shared = async {
                if (!EnglishEditions.canRequestSegments(selected)) return@async Result.success(null)
                try {
                    withTimeoutOrNull(3_000L) {
                        Result.success(auth?.fetchPlaybackSegments(animeId, selected.id, selected.number - 1))
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            }
            val result = EnglishProvider.resolve(route)
            if (result !is Resource.Success) {
                shared.cancel()
                return@coroutineScope result
            }
            val video = result.data
            val length = video.englishSegments?.episodeLengthMs
                ?: if (selected.server == 1) EnglishSegments.duration(video) else null
            val base = withTimeoutOrNull(650L) { shared.await() }
            shared.cancel()
            val resolved = EnglishSegments.resolve(video.englishSegments, base?.getOrNull(), length)
            // Null result = transport/deadline failure. Success(null) = no safe match, do not retry.
            val timing = if (base == null && auth != null)
                (resolved ?: com.jing.sakura.auth.PlaybackSegments(episodeLengthMs = length)).copy(pendingCanonical = true)
            else resolved
            EnglishPlaybackTiming.remember(selected.id, timing)
            Resource.Success(video.copy(englishSegments = timing))
        }
    }

    override suspend fun searchAnimation(keyword: String, page: Int): AnimePageData {
        val term = keyword.trim()
        if (page != 1 || term.isEmpty()) return browse(page, term, "", "")
        val editions = withContext(Dispatchers.IO) { EnglishEditions.load(SakuraApplication.context) }
        val matches = editions.matches(term)
        if (matches.isEmpty() || matches.size > 50) return browse(page, term, "", "")
        // An alias can be a collection. Return each verified edition separately and
        // still let a normal text search find other seasons or an unrelated namesake.
        val ids = matches.map { it.first }.distinct().joinToString(",")
        val data = query("""query(${'$'}q:String!){
            exact:Page(perPage:${matches.size}){media($FILTER,id_in:[$ids]){$FIELDS}}
            ordinary:Page(perPage:$pageSize){pageInfo{hasNextPage}
                media($FILTER,search:${'$'}q,sort:POPULARITY_DESC){$FIELDS}}
        }""", JsonObject().apply { addProperty("q", term) })
        val exact = data.obj("exact")?.objects("media").orEmpty().mapNotNull(::card)
            .filter { pair(it.id) in matches }
        val ordinary = data.obj("ordinary")
        val others = ordinary?.objects("media").orEmpty().mapNotNull(::card)
        return AnimePageData(page, ordinary?.obj("pageInfo")?.text("hasNextPage") == "true",
            (exact + others).distinctBy { it.id })
    }

    override suspend fun getVideoCategories(): List<VideoCategoryGroup> {
        fun group(name: String, key: String, options: List<String>) = VideoCategoryGroup.NormalCategoryGroup(
            name, key, "", listOf(VideoCategory("All", "")) + options.map { VideoCategory(it, it) })
        return listOf(group("Format", "format", listOf("TV", "Movie", "OVA", "ONA", "Special")),
            group("Genre", "genre", listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Horror",
                "Mystery", "Romance", "Sci-Fi", "Slice of Life", "Sports", "Thriller")))
    }

    override suspend fun queryByCategory(categories: List<NamedValue<String>>, page: Int): AnimePageData {
        val choices = categories.associate { it.name to it.value }
        return browse(page, "", choices["genre"].orEmpty(), choices["format"].orEmpty())
    }

    private suspend fun browse(page: Int, search: String, genre: String, format: String): AnimePageData {
        val args = JsonObject().apply {
            addProperty("page", page)
            if (search.isNotBlank()) addProperty("q", search)
            if (genre.isNotBlank()) addProperty("genre", genre)
            if (format.isNotBlank()) addProperty("format", format.uppercase())
        }
        // AniList's SEARCH_MATCH often promotes obscure promos/CMs ahead of the main anime.
        val order = "POPULARITY_DESC"
        val list = query("""query(${'$'}page:Int!,${'$'}q:String,${'$'}genre:String,${'$'}format:MediaFormat){
          Page(page:${'$'}page,perPage:$pageSize){pageInfo{hasNextPage}
            media($FILTER,search:${'$'}q,genre:${'$'}genre,format:${'$'}format,sort:$order){$FIELDS}}
        }""", args).obj("Page") ?: throw IOException("Search unavailable")
        return AnimePageData(page, list.obj("pageInfo")?.text("hasNextPage") == "true",
            list.objects("media").mapNotNull(::card))
    }

    override suspend fun fetchUpdateTimeline(): UpdateTimeLine {
        val day = Calendar.getInstance()
        val today = (day.get(Calendar.DAY_OF_WEEK) + 5) % 7
        day.add(Calendar.DATE, -today)
        day.set(Calendar.HOUR_OF_DAY, 0)
        day.set(Calendar.MINUTE, 0)
        day.set(Calendar.SECOND, 0)
        day.set(Calendar.MILLISECOND, 0)
        val times = List(8) { (day.timeInMillis / 1000).also { day.add(Calendar.DATE, 1) } }
        val slots = List(7) { mutableListOf<AnimeData>() }
        for (page in 1..6) {
            val list = query("""{Page(page:$page,perPage:50){pageInfo{hasNextPage}
                airingSchedules(airingAt_greater:${times.first()-1},airingAt_lesser:${times.last()},sort:TIME){
                  airingAt episode media{isAdult $FIELDS}}}}""").obj("Page") ?: break
            for (entry in list.objects("airingSchedules")) {
                val time = entry.text("airingAt").toLongOrNull() ?: continue
                val slot = times.indexOfLast { it <= time }
                if (slot !in slots.indices) continue
                val anime = entry.obj("media")?.let(::card) ?: continue
                val local = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(time * 1000))
                slots[slot].add(anime.copy(currentEpisode = "Ep " + entry.text("episode") + " · " + local))
            }
            if (list.obj("pageInfo")?.text("hasNextPage") != "true") break
        }
        return UpdateTimeLine(today, listOf("Monday","Tuesday","Wednesday","Thursday","Friday","Saturday","Sunday")
            .mapIndexed { index, name -> name to slots[index].distinctBy { it.id } })
    }

    companion object {
        internal val artwork by lazy { EnglishArtwork() }
        const val ID = "english"
        private const val FILTER = "type:ANIME,isAdult:false,status_in:[FINISHED,RELEASING]"
        private const val FIELDS = """id idMal title{english romaji} coverImage{extraLarge large} description(asHtml:false)
            status format seasonYear startDate{year} averageScore episodes nextAiringEpisode{episode} genres"""
        private val idPattern = Regex("""en:([1-9][0-9]{0,8}):([1-9][0-9]{0,8})""")
        fun pair(id: String) = idPattern.matchEntire(id)?.destructured?.let { (ani, mal) -> ani.toInt() to mal.toInt() }

        private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
        private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        private fun JsonObject.objects(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { it.takeIf { node -> node.isJsonObject }?.asJsonObject }.orEmpty()

        internal fun released(media: JsonObject): Int {
            val total = media.text("episodes").toIntOrNull()?.takeIf { it in 1..9999 }
            val count = when (media.text("status")) {
                "FINISHED" -> total ?: if (media.text("format") == "MOVIE") 1 else 0
                "RELEASING" -> media.obj("nextAiringEpisode")?.text("episode")?.toIntOrNull()?.minus(1)
                    ?: media.obj("airingSchedule")?.obj("pageInfo")?.text("total")?.toIntOrNull() ?: 0
                else -> 0
            }
            val available = count.coerceIn(0, total ?: 9999)
            if (media.text("status") != "FINISHED") return available
            return EnglishEditions.streamCount(media.text("id").toIntOrNull(),
                media.text("idMal").toIntOrNull(), available)
        }

        internal fun coverUrl(media: JsonObject, poster: String?): String {
            val cover = media.obj("coverImage")
            return poster ?: cover?.text("extraLarge").orEmpty().ifBlank { cover?.text("large").orEmpty() }
        }

        internal fun card(media: JsonObject): AnimeData? {
            if (media.text("isAdult") == "true" || media.text("type") !in listOf("", "ANIME") ||
                media.text("status") !in listOf("FINISHED", "RELEASING")) return null
            val ani = media.text("id").toIntOrNull() ?: return null
            val mal = EnglishEditions.malFor(ani, media.text("idMal").toIntOrNull(),
                media.text("format"), released(media)) ?: return null
            val id = "en:$ani:$mal"
            val ids = pair(id) ?: return null
            val names = media.obj("title") ?: return null
            val year = media.text("seasonYear").ifBlank { media.obj("startDate")?.text("year").orEmpty() }
            val translated = EnglishCatalog.current.matched(ids.first, ids.second, year)
            val name = names.text("english").ifBlank { names.text("romaji") }
            if (name.isBlank()) return null
            val summary = Jsoup.parse(media.text("description")).text().ifBlank { translated?.summary.orEmpty() }
            val available = released(media)
            val format = media.text("format")
            val badge = when {
                format == "MOVIE" && available == 1 -> "Movie"
                media.text("status") == "FINISHED" && available > 1 -> "$available eps"
                available > 0 -> "Ep $available"
                else -> ""
            }
            return AnimeData(id, "", name, badge,
                imageUrl = coverUrl(media, artwork.cover(ids.first, ids.second, year, translated?.poster)),
                description = summary,
                tags = media.get("genres")?.takeIf { it.isJsonArray }?.asJsonArray?.take(3)
                    ?.joinToString(", ") { it.asString }.orEmpty(),
                sourceId = ID, year = year,
                rating = media.text("averageScore").toIntOrNull()?.let { (it / 10.0).toString() }.orEmpty())
        }

        internal fun detail(media: JsonObject, expected: String): AnimeDetailPageData {
            val item = card(media)?.takeIf { it.id == expected } ?: throw IOException("English title mismatch")
            val (ani, mal) = requireNotNull(pair(item.id))
            val count = released(media)
            val isSingleMovie = media.text("format") == "MOVIE" && count == 1
            fun line(
                label: String, server: Int, defaultLine: Boolean = false,
                range: IntRange = 1..EnglishEditions.lineCount(ani, mal, server, count)
            ) = AnimePlayList(label, range.map { n ->
                val episode = EnglishEpisode(ani, mal, n, server = server)
                val name = when {
                    server == 2 && episode.backupDoubleBills > 0 -> "Ep ${n * 2 - 1}–${n * 2}"
                    EnglishEditions.fullSpecial(episode) -> "Full special (1–5)"
                    EnglishEditions.episodeZeroFirst(episode) -> "Ep ${n - 1}"
                    ani == 170068 && mal == 56885 && count == 12 ->
                        if (n == 5) "Special 4.5" else "Ep ${if (n > 5) n - 1 else n}"
                    ani == 31 && count == 2 -> if (n == 1) "Part 1 · Death" else "Part 2 · Rebirth"
                    ani == 9055 && count == 2 -> if (n == 1) "Ep 1–2" else "Ep 3–4"
                    EnglishEditions.splitMovie(episode) -> "Part $n"
                    ani == 21126 && n == 1 -> "Ep 0–1"
                    isSingleMovie -> "Movie"
                    else -> "Ep $n"
                }
                AnimePlayListEpisode(name, episode.id)
            }, defaultPlayList = defaultLine)
            val lines = if (count == 0) emptyList() else if (count == 5 && EnglishEditions.fullSpecial(EnglishEpisode(ani, mal, 1))) {
                // Completing the whole film must not autoplay part two.
                listOf(
                    line("Full special", 1, defaultLine = true, range = 1..1),
                    line("Full special (Backup)", 2, range = 1..1),
                    line("Parts 2–5", 1, range = 2..5),
                    line("Parts 2–5 (Backup)", 2, range = 2..5)
                )
            } else listOf(
                line("English Sub", server = 1, defaultLine = true),
                line("English Sub (Backup)", server = 2)
            )
            return AnimeDetailPageData(item.id, item.title, item.description, item.imageUrl, playLists = lines,
                infoList = listOf(item.year, media.text("format"), item.tags).filter { it.isNotBlank() },
                otherAnimeList = media.obj("relations")?.objects("nodes").orEmpty().mapNotNull(::card)
                    .filterNot { it.id == item.id }.distinctBy { it.id })
        }
    }
}
