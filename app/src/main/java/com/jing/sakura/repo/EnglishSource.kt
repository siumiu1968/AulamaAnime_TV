package com.jing.sakura.repo

import com.google.gson.JsonObject
import com.jing.sakura.SakuraApplication
import com.jing.sakura.auth.AulamaAuthRepository
import com.google.gson.JsonParser
import com.jing.sakura.data.*
import com.jing.sakura.http.posterBackups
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
internal class EnglishSource(
    private val auth: AulamaAuthRepository? = null,
    private val catalog: EnglishWebCatalog? = auth?.let { EnglishWebCatalog(it.englishAnnouncements, it::catalogBody) }
) : AnimationSource, ProgressiveHomePageSource {
    override val sourceId = ID
    override val name = "English"
    override val pageSize = 24
    override fun supportSearch() = true
    override fun supportSearchByCategory() = true
    override fun supportTimeline() = true

    fun knownRelease(id: String) = catalog?.knownRelease(id)
    internal suspend fun fetchSynopsis(id: String) = catalog?.synopsis(id).orEmpty()
    suspend fun refreshRelease(id: String) = catalog?.refreshRelease(id)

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

    override suspend fun fetchHomePageData(): HomePageData = fetchHomePageDataProgressively { }

    override suspend fun fetchHomePageDataProgressively(onPartial: suspend (HomePageData) -> Unit): HomePageData {
        catalog?.home(onPartial)?.let { return it }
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
        catalog?.detail(animeId)?.let { return it }
        val media = query("""query(${'$'}id:Int!){Media(id:${'$'}id,type:ANIME,isAdult:false){
            $FIELDS airingSchedule(notYetAired:false,perPage:1){pageInfo{total}}
        }}""", JsonObject().apply { addProperty("id", id) }).obj("Media") ?: throw IOException("Title unavailable")
        return detail(media, animeId, catalog)
    }

    override suspend fun fetchVideoUrl(animeId: String, episodeId: String): Resource<AnimationSource.VideoUrlResult> {
        val episode = EnglishStream.decode(episodeId)
        if (episode == null || episode.showId != animeId) return Resource.Error("Unknown English episode")
        val selected = episode.copy(dub = false)
        if (catalog?.allows(selected) == false) return Resource.Error("This episode is unavailable on this source.")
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
            // Measure the actual VOD playlist duration for both English lines so an upstream
            // skip archive recorded on a +5s bumper cut never shifts a clean 24:00 stream.
            val length = EnglishSegments.duration(video) ?: video.englishSegments?.episodeLengthMs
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
        val official = catalog?.page(page, pageSize, search = term)
        if (page != 1 || term.isEmpty() || !official?.animeList.isNullOrEmpty())
            return official ?: browse(page, term, "", "")
        val editions = withContext(Dispatchers.IO) { EnglishEditions.load(SakuraApplication.context) }
        val matches = editions.matches(term)
        if (official != null) {
            if (matches.isEmpty() || matches.size > 50) return official
            return official.copy(animeList = catalog?.previews(matches).orEmpty())
        }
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
        val years = catalog?.years().orEmpty()
        return listOfNotNull(group("Format", "format", listOf("TV", "TV Short", "Movie", "OVA", "ONA", "Special")),
            group("Genre", "genre", listOf("Action", "Adventure", "Comedy", "Drama", "Fantasy", "Horror",
                "Mystery", "Romance", "Sci-Fi", "Slice of Life", "Sports", "Thriller")),
            years.takeIf { it.isNotEmpty() }?.let { group("Year", "year", it) })
    }

    override suspend fun queryByCategory(categories: List<NamedValue<String>>, page: Int): AnimePageData {
        val choices = categories.associate { it.name to it.value }
        val genre = choices["genre"].orEmpty()
        val format = choices["format"].orEmpty().replace(' ', '_')
        val year = choices["year"]?.toIntOrNull()?.takeIf { it in 1900..2999 }
        return withContext(Dispatchers.IO) {
            catalog?.page(page, pageSize, genre = genre, format = format, year = year?.toString().orEmpty())
                ?: browse(page, "", genre, format, year)
        }
    }

    private suspend fun browse(page: Int, search: String, genre: String, format: String, year: Int? = null): AnimePageData {
        val args = JsonObject().apply {
            addProperty("page", page)
            if (search.isNotBlank()) addProperty("q", search)
            if (genre.isNotBlank()) addProperty("genre", genre)
            if (format.isNotBlank()) addProperty("format", format.uppercase())
            if (year != null) addProperty("year", year)
        }
        // AniList's SEARCH_MATCH often promotes obscure promos/CMs ahead of the main anime.
        val order = "POPULARITY_DESC"
        val list = query("""query(${'$'}page:Int!,${'$'}q:String,${'$'}genre:String,${'$'}format:MediaFormat,${'$'}year:Int){
          Page(page:${'$'}page,perPage:$pageSize){pageInfo{hasNextPage}
            media($FILTER,search:${'$'}q,genre:${'$'}genre,format:${'$'}format,seasonYear:${'$'}year,sort:$order){$FIELDS}}
        }""", args).obj("Page") ?: throw IOException("Search unavailable")
        return AnimePageData(page, list.obj("pageInfo")?.text("hasNextPage") == "true",
            list.objects("media").mapNotNull(::card))
    }

    internal suspend fun publishedSchedule() = auth?.fetchEnglishSchedule()

    override suspend fun fetchUpdateTimeline(): UpdateTimeLine {
        publishedSchedule()?.let { return it }
        // Keep the native local-time schedule as a fallback during an outage.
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

        internal fun card(media: JsonObject): AnimeData? = catalogCard(media, allowUpcoming = false)

        private fun catalogCard(media: JsonObject, allowUpcoming: Boolean): AnimeData? {
            val upcoming = allowUpcoming && media.text("status") == "NOT_YET_RELEASED"
            if (media.text("isAdult") == "true" || media.text("type") !in listOf("", "ANIME") ||
                (!upcoming && media.text("status") !in listOf("FINISHED", "RELEASING"))) return null
            val ani = media.text("id").toIntOrNull() ?: return null
            val rawMal = media.text("idMal").toIntOrNull()
            val mal = (if (upcoming) rawMal else EnglishEditions.malFor(ani, rawMal, media.text("format"), released(media)))
                ?: return null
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
            val poster = coverUrl(media, artwork.cover(ids.first, ids.second, year, translated?.poster))
            return AnimeData(id, "", name, badge,
                imageUrl = poster,
                posterAlternates = posterBackups(poster, listOf(coverUrl(media, null))),
                description = summary,
                tags = media.get("genres")?.takeIf { it.isJsonArray }?.asJsonArray?.take(3)
                    ?.joinToString(", ") { it.asString }.orEmpty(),
                sourceId = ID, year = year,
                rating = media.text("averageScore").toIntOrNull()?.let { (it / 10.0).toString() }.orEmpty())
        }

        internal fun detail(media: JsonObject, expected: String, catalog: EnglishWebCatalog? = null): AnimeDetailPageData {
            val item = catalogCard(media, allowUpcoming = true)?.takeIf { it.id == expected && !isSuppressedAnime(it) }
                ?: throw IOException("English title mismatch")
            return editionDetail(item, released(media), media.text("format"),
                finished = media.text("status") == "FINISHED",
                upcoming = media.text("status") == "NOT_YET_RELEASED" ||
                    (media.text("status") == "RELEASING" && media.obj("nextAiringEpisode")?.text("episode") == "1"),
                // AniList knows what has aired, but not which slots a provider withdrew.
                available = { catalog?.allows(it) != false && EnglishEditions.playback(it) != null })
        }

        internal fun editionDetail(
            item: AnimeData, count: Int, format: String, finished: Boolean, upcoming: Boolean,
            available: (EnglishEpisode) -> Boolean = { true }, preferredServer: Int = 1
        ): AnimeDetailPageData {
            val (ani, mal) = requireNotNull(pair(item.id))
            val isSingleMovie = format == "MOVIE" && count == 1
            fun line(
                label: String, server: Int,
                range: IntRange = 1..EnglishEditions.lineCount(ani, mal, server, count)
            ) = AnimePlayList(label, range.mapNotNull { n ->
                val episode = EnglishEpisode(ani, mal, n, server = server)
                if (!available(episode)) return@mapNotNull null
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
            })
            val lines = if (count == 0) emptyList() else if (count == 5 && EnglishEditions.fullSpecial(EnglishEpisode(ani, mal, 1))) {
                // Completing the whole film must not autoplay part two.
                listOf(
                    line("Full special", 1, range = 1..1),
                    line("Full special (Backup)", 2, range = 1..1),
                    line("Parts 2–5", 1, range = 2..5),
                    line("Parts 2–5 (Backup)", 2, range = 2..5)
                )
            } else listOf(
                line("English Sub", server = 1),
                line("English Sub (Backup)", server = 2)
            )
            val visible = lines.filter { it.episodeList.isNotEmpty() }
            if (count > 0 && visible.isEmpty()) throw IOException("No verified English episodes")
            val default = visible.indexOfFirst {
                EnglishStream.decode(it.episodeList.first().episodeId)?.server == preferredServer
            }.coerceAtLeast(0)
            return AnimeDetailPageData(item.id, item.title, item.description, item.imageUrl,
                posterAlternates = item.posterAlternates,
                defaultPlayListIndex = default,
                playLists = visible.mapIndexed { index, playlist -> playlist.copy(defaultPlayList = index == default) },
                seriesFinished = finished, upcoming = upcoming,
                infoList = listOf(item.year, format, item.tags).filter { it.isNotBlank() })
        }
    }
}
