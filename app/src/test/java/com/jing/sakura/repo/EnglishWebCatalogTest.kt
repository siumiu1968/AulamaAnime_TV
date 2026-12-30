package com.jing.sakura.repo

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.HomePageData
import com.jing.sakura.data.NamedValue
import com.jing.sakura.home.previewCandidates
import com.jing.sakura.home.previewEpisode
import com.jing.sakura.player.EnglishEpisode
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.room.VideoHistoryEntity
import java.io.IOException
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class EnglishWebCatalogTest {
    @Test fun heroRequestsJustTheSynopsisForTheSelectedEdition() = runBlocking {
        val edition = "en:209709:63901"
        var calls = 0
        var body = """{"ok":true,"summaryLanguage":"en","summaryStatus":"ready","summary":"A white seal."}"""
        val api = EnglishWebCatalog { url ->
            calls++
            assertEquals(listOf("en", "synopsis", edition), url.pathSegments.takeLast(3))
            body
        }
        assertNull(api.synopsis("gg:GV27240"))
        assertEquals(0, calls)
        assertEquals("A white seal.", api.synopsis(edition))
        assertEquals(1, calls)
        val valid = body
        for (bad in listOf(valid.replace("ready", "pending"), valid.replace("\"en\"", "\"zh\""),
            valid.replace("A white seal.", "No English synopsis available."),
            valid.replace("A white seal.", "中文故事"), valid.replace("{", """{"id":"en:214593:64717","""))) {
            body = bad
            assertNull(api.synopsis(edition))
        }
    }

    private val spirit = "en:219548:65323"
    private fun item(
        ani: Int = 219548, mal: Int = 65323, count: Int = 7, first: Int = count, second: Int = 0,
        title: String = "Spirit Circle", format: String = "TV", only: Boolean = count == 0,
        hidden: Boolean = false, episodes: String = "[]", missing: String = "{}"
    ) = """{"id":"en:$ani:$mal","anilistId":$ani,"malId":$mal,"title":"$title","format":"$format",
        "year":"2027","tags":["Fantasy","Adventure"],"summary":"An English synopsis.",
        "catalogOnly":$only,"hidden":$hidden,"status":"${if (only) "Coming soon" else "Airing"}",
        "completion":{"finished":false,"expectedEpisodes":18},"catalogEpisodeCount":$count,
        "providerEpisodeCounts":{"en1":$first,"en2":$second},"unavailableSlots":$missing,"episodes":$episodes}"""
    private fun page(items: String, page: Int = 1, more: Boolean = false) =
        """{"ok":true,"items":[$items],"page":$page,"limit":24,"hasMore":$more}"""
    private fun detail(item: String) = """{"ok":true,"item":$item}"""
    private fun episodes(n: Int) = (0 until n).joinToString(",", "[", "]") {
        """{"episodeIndex":$it,"id":"en1:219548:65323:${it + 1}","alternateId":"en2:219548:65323:${it + 1}"}"""
    }

    @Test fun upcomingCardsLocalizeTheAirtimeWithoutReleasingForecastEpisodes() = runBlocking {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val label = "Coming soon · Mon 08:30 HKT"
            val next = ""","nextAiringAt":"2027-01-04T00:30:00Z"}"""
            val pending = item(count = 0).replace("Coming soon", label).dropLast(1) + next
            var response = pending
            val catalog = EnglishWebCatalog { page(response) }
            suspend fun badge() = catalog.page(1, 24)!!.animeList.single().currentEpisode
            assertEquals("Coming soon · Sun 19:30", badge())
            assertFalse(catalog.allows(EnglishEpisode(219548, 65323, 1)))
            response = pending.replace("nextAiringAt", "scheduledAt")
            assertEquals(label, badge())
            response = item(count = 7).replace("Airing", "Ep. 8 · Mon 08:30 HKT").dropLast(1) + next
            assertEquals("Ep 7", badge())
            assertFalse(catalog.allows(EnglishEpisode(219548, 65323, 8)))
        } finally {
            TimeZone.setDefault(original)
        }
    }

    // Web episodeFor uses B as the primary ID after A ends, with no duplicate alternateId.
    private fun release(ani: Int, mal: Int, title: String, a: Int, b: Int, preferred: String): String {
        val count = maxOf(a, b)
        val episodes = (1..count).joinToString(",", "[", "]") { n ->
            val server = if (n <= a) 1 else 2
            val other = if (n <= a && n <= b) ""","alternateId":"en2:$ani:$mal:$n" """ else ""
            """{"episodeIndex":${n - 1},"id":"en$server:$ani:$mal:$n"$other}"""
        }
        val providers = listOf(a, b).mapIndexedNotNull { index, size ->
            if (size == 0) null else """{"id":"en${index + 1}","episodeCount":$size,"available":true,"pending":false}"""
        }.joinToString(",")
        val base = item(ani, mal, count, a, b, title, format = if (ani == 219548) "TV" else "ONA",
            episodes = episodes).dropLast(1)
        return detail("""$base,"defaultPlaybackProvider":"$preferred","playbackProviders":[$providers]}""")
    }

    // Public /en/detail/en:169581:56733?stage=core has no episodeIndex or provider IDs.
    private fun publicMenu(count: Int, first: Int = 1) = (0 until count).joinToString(",", "[", "]") { index ->
        val label = "Episode " + (index + first).toString().padStart(2, '0')
        """{"id":"guest:$index","title":"$label","label":"$label"}"""
    }

    private fun magicalExplorer(menu: String = publicMenu(13)): String {
        val root = JsonParser.parseString(release(169581, 56733, "Magical Explorer", 13, 13, "en1")).asJsonObject
        root.getAsJsonObject("item").apply {
            add("episodes", JsonParser.parseString(menu))
            add("providers", get("playbackProviders"))
            add("completion", JsonParser.parseString("""{"finished":true,"expectedEpisodes":13}"""))
        }
        return root.toString()
    }

    @Test fun aCompletePublicMenuDisplaysBothLinesButGuestIdsCannotAuthorizePlayback() = runBlocking {
        val id = "en:169581:56733"
        val source = EnglishSource(catalog = EnglishWebCatalog { url ->
            assertEquals("/anime/api/en/detail/$id", url.encodedPath)
            assertEquals("core", url.queryParameter("stage"))
            magicalExplorer()
        })
        val show = source.fetchDetailPage(id)
        assertEquals("Magical Explorer", show.animeName)
        assertEquals(true, show.seriesFinished)
        assertEquals(2, show.playLists.size)
        show.playLists.forEachIndexed { offset, line ->
            assertEquals((1..13).map { "Ep $it" }, line.episodeList.map { it.episode })
            assertEquals((1..13).map { "en${offset + 1}:169581:56733:$it" }, line.episodeList.map { it.episodeId })
        }
        assertTrue(source.fetchVideoUrl(id, "guest:0") is com.jing.sakura.data.Resource.Error)
    }

    @Test fun partialMixedReorderedDuplicateOrUnexpectedGuestDataCannotFallThroughToPreview() = runBlocking {
        val complete = publicMenu(13)
        val damaged = listOf(
            publicMenu(12), publicMenu(14), complete.replaceFirst("[", "[null,"),
            complete.replaceFirst("guest:2", "guest:1"),
            complete.replaceFirst("guest:0", "guest:swap").replaceFirst("guest:1", "guest:0")
                .replaceFirst("guest:swap", "guest:1"),
            complete.replaceFirst("guest:0", "guest:00"),
            complete.replaceFirst("guest:12", "en1:169581:56733:13"),
            complete.replaceFirst("Episode 02", "Episode 01"),
            complete.replaceFirst("\"id\":", "\"alternateId\":\"en2:169581:56733:1\",\"id\":"),
            complete.replaceFirst("\"id\":", "\"episodeIndex\":0,\"id\":")
        )
        for (menu in damaged) {
            val catalog = EnglishWebCatalog { url ->
                assertTrue(url.encodedPath.contains("/detail/"))
                magicalExplorer(menu)
            }
            assertTrue(runCatching { catalog.detail("en:169581:56733") }.exceptionOrNull() is IOException)
        }
    }

    @Test fun publicMenusRespectGapsZeroBasedProloguesMoviesAndBackupOnlyTitles() = runBlocking {
        val b = EnglishWebCatalog { detail(item(206272, 61563, 3, 0, 3, "Wan Xiang Zhi Wang", "ONA",
            episodes = publicMenu(3), missing = """{"en2":[1]}""")) }.detail("en:206272:61563")!!
        assertEquals(listOf("en2:206272:61563:1", "en2:206272:61563:3"),
            b.playLists.single().episodeList.map { it.episodeId })
        val prologue = EnglishWebCatalog { detail(item(97767, 34281, 3, second = 3,
            missing = """{"en1":[0]}""", episodes = publicMenu(3, first = 0))) }.detail("en:97767:34281")!!
        assertEquals("Ep 1", prologue.playLists.first().episodeList.first().episode)
        assertEquals("Ep 0", prologue.playLists.last().episodeList.first().episode)
        val film = EnglishWebCatalog { detail(item(count = 1, format = "MOVIE",
            episodes = """[{"id":"guest:0","title":"Movie","label":"Movie"}]""")) }.detail(spirit)!!
        assertEquals("Movie", film.playLists.single().episodeList.single().episode)
    }

    @Test fun aSlowDamagedCoreCannotBeReplacedByAnEarlierPreview() = runBlocking {
        val previewStarted = CompletableDeferred<Unit>()
        val catalog = EnglishWebCatalog { url ->
            if (url.encodedPath.contains("/detail/")) {
                previewStarted.await()
                magicalExplorer(publicMenu(12))
            } else {
                previewStarted.complete(Unit)
                detail(item(169581, 56733, 13, second = 13, title = "Magical Explorer", format = "ONA"))
            }
        }
        withTimeout(4_000L) {
            assertTrue(runCatching { catalog.detail("en:169581:56733") }.exceptionOrNull() is IOException)
        }
        assertTrue(previewStarted.isCompleted)
    }

    @Test fun theLatestListAlreadyBlocksStaleAutoplayBeforeOpeningTheDetail() = runBlocking {
        val catalog = EnglishWebCatalog {
            page(item(206272, 61563, 3, 0, 3, "Wan Xiang Zhi Wang", "ONA", missing = """{"en2":[1]}"""))
        }
        val source = EnglishSource(catalog = catalog)
        val id = catalog.page(1, 24)!!.animeList.single().id
        assertFalse(catalog.allows(EnglishEpisode(206272, 61563, 1)))
        assertTrue(catalog.allows(EnglishEpisode(206272, 61563, 1, server = 2)))
        assertFalse(catalog.allows(EnglishEpisode(206272, 61563, 2, server = 2)))
        assertFalse(catalog.allows(EnglishEpisode(206272, 61563, 4, server = 2)))
        assertTrue(source.fetchVideoUrl(id, "en1:206272:61563:1") is com.jing.sakura.data.Resource.Error)
    }

    @Test fun aniListFallbackCannotRestoreWithdrawnLinesMissingSlotsOrLaterEpisodes() = runBlocking {
        val catalog = EnglishWebCatalog { url ->
            if (url.pathSegments.last() == spirit) null
            else page(item(count = 3, first = 0, second = 3, missing = """{"en2":[1]}"""))
        }
        val id = catalog.page(1, 24)!!.animeList.single().id
        assertNull(catalog.detail(id))
        val media = JsonParser.parseString("""{"id":219548,"idMal":65323,"format":"TV","status":"FINISHED",
            "episodes":4,"title":{"english":"Spirit Circle"}}""").asJsonObject
        val fallback = EnglishSource.detail(media, id, catalog)
        assertEquals(listOf("en2:219548:65323:1", "en2:219548:65323:3"),
            fallback.playLists.flatMap { line -> line.episodeList.map { it.episodeId } })
        assertTrue(fallback.playLists.single().defaultPlayList)
        assertEquals(listOf(4, 4), EnglishSource.detail(media, id, EnglishWebCatalog { null })
            .playLists.map { it.episodeList.size })
    }

    @Test fun backupOnlyShowsOneDefaultLineAndCannotSilentlyStartOrRetryOnA() = runBlocking {
        val catalog = EnglishWebCatalog { release(206272, 61563, "Wan Xiang Zhi Wang", 0, 3, "en2") }
        val show = catalog.detail("en:206272:61563")!!
        val line = show.playLists.single()
        assertTrue(line.defaultPlayList)
        assertEquals(0, show.defaultPlayListIndex)
        assertEquals((1..3).map { "en2:206272:61563:$it" }, line.episodeList.map { it.episodeId })
        for (setting in PlaybackLinePreference.englishChoices) {
            val pick = previewEpisode(show, null, null, setting)!!
            assertEquals("en2:206272:61563:1", pick.episode.episodeId)
            assertEquals(1, previewCandidates(show, pick).size)
        }
        assertFalse(catalog.allows(EnglishEpisode(206272, 61563, 1)))
        assertTrue(catalog.allows(EnglishEpisode(206272, 61563, 3, server = 2)))
        assertFalse(catalog.allows(EnglishEpisode(206272, 61563, 4, server = 2)))
    }

    @Test fun longerBackupIsTheAutomaticLineButOnlyMatchingEpisodesCanSwitch() = runBlocking {
        val catalog = EnglishWebCatalog { release(205907, 59637, "Huo Wang", 2, 6, "en2") }
        val show = catalog.detail("en:205907:59637")!!
        assertEquals(listOf(2, 6), show.playLists.map { it.episodeList.size })
        assertEquals(listOf(false, true), show.playLists.map { it.defaultPlayList })
        assertEquals(1, show.defaultPlayListIndex)
        assertEquals("en2:205907:59637:1", previewEpisode(show, null, null)!!.episode.episodeId)
        val preferred = PlaybackLinePreference.ENGLISH_SUB
        assertEquals("en1:205907:59637:1", previewEpisode(show, null, null, preferred)!!.episode.episodeId)
        val saved = VideoHistoryEntity("en2:205907:59637:5", "english", "Huo Wang", show.animeId, "Ep 5",
            10L, 31_000L, 125_000L)
        val resume = previewEpisode(show, null, saved, preferred)!!
        assertEquals(saved.episodeId, resume.episode.episodeId)
        assertEquals(saved.lastPlayTime, resume.startPositionMs)
        assertEquals(1, previewCandidates(show, resume).size)
        assertFalse(catalog.allows(EnglishEpisode(205907, 59637, 5)))
        val early = saved.copy(episodeId = "en2:205907:59637:2", lastEpisodeName = "Ep 2")
        assertEquals("en1:205907:59637:2", previewEpisode(show, null, early, preferred)!!.episode.episodeId)
    }

    @Test fun reviewedDefaultAndBothSevenEpisodeLinesSurviveTheDetailCacheJsonRoundTrip() = runBlocking {
        val catalog = EnglishWebCatalog { release(219548, 65323, "Spirit Circle", 7, 7, "en1") }
        val page = catalog.detail(spirit)!!
        val gson = Gson()
        val restored = gson.fromJson(gson.toJson(page), AnimeDetailPageData::class.java)
        assertEquals(spirit, restored.animeId)
        assertEquals(0, restored.defaultPlayListIndex)
        assertEquals(listOf(true, false), restored.playLists.map { it.defaultPlayList })
        assertEquals(listOf(7, 7), restored.playLists.map { it.episodeList.size })
        assertEquals("en2:219548:65323:7", restored.playLists[1].episodeList.last().episodeId)
        assertEquals(2, previewCandidates(restored, previewEpisode(restored, null, null)!!).size)
        assertFalse(catalog.allows(EnglishEpisode(219548, 65323, 8)))
        val reviewed = EnglishWebCatalog { release(219548, 65323, "Spirit Circle", 7, 7, "en2") }.detail(spirit)!!
        assertEquals(1, reviewed.defaultPlayListIndex)
        assertEquals("en2:219548:65323:1", previewEpisode(reviewed, null, null)!!.episode.episodeId)
        assertEquals("en1:219548:65323:1",
            previewEpisode(reviewed, null, null, PlaybackLinePreference.ENGLISH_SUB)!!.episode.episodeId)
    }

    @Test fun aPreviewWithoutEpisodeRowsStillRespectsTheOnlyPublishedLineAndItsGaps() = runBlocking {
        val catalog = EnglishWebCatalog { url ->
            if (url.encodedPath.contains("/detail/")) throw IOException("Offline")
            detail(item(206272, 61563, 3, 0, 3, "Wan Xiang Zhi Wang", "ONA", missing = """{"en2":[1]}"""))
        }
        val show = catalog.detail("en:206272:61563")!!
        val line = show.playLists.single()
        assertTrue(line.defaultPlayList)
        assertEquals(listOf("en2:206272:61563:1", "en2:206272:61563:3"), line.episodeList.map { it.episodeId })
        assertFalse(catalog.allows(EnglishEpisode(206272, 61563, 2, server = 2)))
        assertFalse(catalog.allows(EnglishEpisode(206272, 61563, 1)))
    }

    @Test fun explicitlyPendingOrUnavailableProvidersCannotBeResurrectedByPositiveCounts() = runBlocking {
        for (flag in listOf("\"available\":false,\"pending\":false", "\"available\":true,\"pending\":true")) {
            val body = release(205907, 59637, "Huo Wang", 2, 6, "en2")
                .replaceFirst("\"available\":true,\"pending\":false", flag)
            val catalog = EnglishWebCatalog { body }
            val show = catalog.detail("en:205907:59637")!!
            assertEquals(6, show.playLists.single().episodeList.size)
            assertFalse(catalog.allows(EnglishEpisode(205907, 59637, 1)))
        }
    }

    @Test fun discoverAndBilingualSearchUseThePublicCatalogueAndRespectPagination() = runBlocking {
        val source = EnglishSource(catalog = EnglishWebCatalog { url ->
            assertEquals("24", url.queryParameter("limit"))
            when (url.encodedPath) {
                "/anime/api/en/list" -> {
                    assertEquals("2", url.queryParameter("page"))
                    assertEquals("20", url.queryParameter("type_id"))
                    assertEquals("TV", url.queryParameter("format"))
                    assertEquals("Fantasy", url.queryParameter("class"))
                    page(listOf(item(), item(), item(format = "TV_SHORT", ani = 1), item(hidden = true, ani = 2),
                        item(ani = 3).replace("\"malId\":65323", "\"malId\":4")).joinToString(","), 2, true)
                }
                "/anime/api/en/search" -> {
                    assertTrue(url.queryParameter("q") in setOf("Spirit Circle", "魂環"))
                    page(item())
                }
                else -> error("Unexpected request $url")
            }
        })
        val result = source.queryByCategory(listOf(NamedValue("format", "TV"), NamedValue("genre", "Fantasy")), 2)
        assertEquals(2, result.page)
        assertTrue(result.hasNextPage)
        assertEquals(spirit, result.animeList.single().id)
        assertEquals("Ep 7", result.animeList.single().currentEpisode)
        for (term in listOf("Spirit Circle", "魂環")) {
            val hit = source.searchAnimation(term, 1).animeList.single()
            assertEquals(spirit, hit.id)
            assertEquals("english", hit.sourceId)
            assertEquals("Spirit Circle", hit.title)
        }
    }

    @Test fun homePublishesTheLatestRowEvenWhenHomeEnrichmentFailsAndNeverCachesPersonalPicks() = runBlocking {
        for (offline in listOf(true, false)) {
            val source = EnglishSource(catalog = EnglishWebCatalog { url ->
                if (url.encodedPath.endsWith("/list")) page(item())
                else if (offline) throw IOException("Unavailable")
                else """{"ok":true,"items":[${item(ani = 7)}],"theaterItems":[${item(ani = 8, format = "MOVIE")}],
                    "recommendations":[${item(ani = 9, title = "Personal pick")}]}"""
            })
            val partial = mutableListOf<HomePageData>()
            val rows = source.fetchHomePageDataProgressively { partial.add(it) }.seriesList
            assertEquals("Latest", partial.single().seriesList.single().name)
            assertEquals(spirit, rows.first().value.single().id)
            assertTrue(rows.flatMap { it.value }.none { it.title == "Personal pick" })
            if (!offline) assertTrue(rows.any { it.name == "Movies" })
        }
    }

    @Test fun sevenReleasedEpisodesDoNotExpandToTheAnnouncedEighteenOrUnverifiedBackups() = runBlocking {
        val source = EnglishSource(catalog = EnglishWebCatalog { url ->
            assertEquals("/anime/api/en/detail/$spirit", url.encodedPath)
            assertEquals("core", url.queryParameter("stage"))
            detail(item(second = 3, missing = """{"en2":[1]}""", episodes = episodes(7)))
        })
        val show = source.fetchDetailPage(spirit)
        assertFalse(show.upcoming)
        assertEquals(listOf(7, 2), show.playLists.map { it.episodeList.size })
        assertEquals("en1:219548:65323:1", show.playLists.first().episodeList.first().episodeId)
        assertEquals("en1:219548:65323:7", show.playLists.first().episodeList.last().episodeId)
        assertEquals(listOf("Ep 1", "Ep 3"), show.playLists.last().episodeList.map { it.episode })
    }

    @Test fun zeroCountAndCatalogueOnlyBothPreventInventedEpisodesDuringAnOutageThenAllowRelease() = runBlocking {
        for (pending in listOf(item(count = 0, first = 18, only = false), item(count = 18, only = true))) {
            var released = false
            val catalog = EnglishWebCatalog { url ->
                when {
                    url.encodedPath.endsWith("/list") -> page(pending)
                    released -> detail(item(episodes = episodes(7)))
                    else -> null
                }
            }
            val source = EnglishSource(catalog = catalog)
            assertEquals(spirit, source.queryByCategory(emptyList(), 1).animeList.single().id)
            val waiting = source.fetchDetailPage(spirit)
            assertTrue(waiting.upcoming)
            assertFalse(waiting.hasEpisodes)
            assertEquals("An English synopsis.", waiting.description)
            assertFalse(catalog.allows(EnglishEpisode(219548, 65323, 1)))
            assertFalse(catalog.allows(EnglishEpisode(219548, 65323, 1, server = 2)))
            released = true
            assertEquals(7, source.fetchDetailPage(spirit).playLists.single().episodeList.size)
            assertTrue(catalog.allows(EnglishEpisode(219548, 65323, 1)))
            assertFalse(catalog.allows(EnglishEpisode(219548, 65323, 1, server = 2)))
        }
    }

    @Test fun aPreviewCanConfirmATitleButMustNeverOverrideAnExplicitlyDifferentSeason() = runBlocking {
        val requests = mutableListOf<String>()
        val catalog = EnglishWebCatalog { url ->
            requests.add(url.encodedPath)
            if (url.encodedPath.contains("/detail/")) null else detail(item(count = 0))
        }
        assertTrue(catalog.detail(spirit)!!.upcoming)
        assertEquals(listOf("/anime/api/en/detail/$spirit", "/anime/api/en/preview/$spirit"), requests)
        val mismatched = EnglishWebCatalog { detail(item(mal = 111, episodes = episodes(7))) }
        assertTrue(runCatching { mismatched.detail(spirit) }.exceptionOrNull() is IOException)
        val hidden = EnglishWebCatalog { detail(item(hidden = true)) }
        assertTrue(runCatching { hidden.detail(spirit) }.exceptionOrNull() is IOException)
    }

    @Test fun theWebPrologueDoesNotBecomeEpisodeOneOnThePrimaryLine() = runBlocking {
        val records = """[{"episodeIndex":0,"id":"en2:97767:34281:1"},
            {"episodeIndex":1,"id":"en1:97767:34281:1","alternateId":"en2:97767:34281:2"},
            {"episodeIndex":2,"id":"en1:97767:34281:2","alternateId":"en2:97767:34281:3"}]"""
        val catalog = EnglishWebCatalog { detail(item(97767, 34281, 3, second = 3,
            missing = """{"en1":[0]}""", episodes = records)) }
        val lines = catalog.detail("en:97767:34281")!!.playLists
        assertEquals(listOf("Ep 1", "Ep 2"), lines[0].episodeList.map { it.episode })
        assertEquals(listOf("Ep 0", "Ep 1", "Ep 2"), lines[1].episodeList.map { it.episode })
    }

    @Test fun newlyPublishedRowsCannotBorrowAnEpisodeFromAnotherSlotOnTheSameLine() = runBlocking {
        val records = """[{"episodeIndex":0,"id":"en1:219548:65323:1","alternateId":"en2:219548:65323:1"},
            {"episodeIndex":1,"id":"en1:219548:65323:3","alternateId":"en2:219548:65323:2"},
            {"episodeIndex":2,"id":"en1:219548:65323:4","alternateId":"en2:219548:65323:3"}]"""
        val catalog = EnglishWebCatalog { detail(item(count = 3, second = 3, episodes = records)) }
        val show = catalog.detail(spirit)!!
        assertEquals(listOf(1, 3), show.playLists.map { it.episodeList.size })
        assertFalse(catalog.allows(EnglishEpisode(219548, 65323, 3)))
        assertTrue(catalog.allows(EnglishEpisode(219548, 65323, 3, server = 2)))
    }

    @Test fun retiredIdsDubbedStreamsAndForeignSeasonsCannotCreateAnotherEnglishLine() = runBlocking {
        val records = """[{"episodeIndex":0,"id":"en1:219548:65323:1","retiredId":"en2:219548:65323:1"},
            {"episodeIndex":1,"id":"en1:219548:65323:2","alternateId":"en2d:219548:65323:2"},
            {"episodeIndex":2,"id":"en1:219548:65323:3","alternateId":"en2:219548:65324:3"}]"""
        val catalog = EnglishWebCatalog { detail(item(count = 3, second = 3, episodes = records)) }
        val only = catalog.detail(spirit)!!.playLists.single()
        assertEquals("English Sub", only.name)
        assertEquals(3, only.episodeList.size)
        val partial = EnglishWebCatalog { detail(item(count = 7, episodes = records)) }
        assertTrue(runCatching { partial.detail(spirit) }.exceptionOrNull() is IOException)
    }

    @Test fun mixedLegacyOvaPagesSkipUnrelatedSpecialsWithoutLosingTheNextPage() = runBlocking {
        val pages = mutableListOf<Int>()
        val catalog = EnglishWebCatalog { url ->
            val apiPage = url.queryParameter("page")!!.toInt()
            pages.add(apiPage)
            assertEquals("22", url.queryParameter("type_id"))
            assertEquals("OVA", url.queryParameter("format"))
            page(item(ani = apiPage, format = if (apiPage == 1) "SPECIAL" else "OVA"), apiPage, apiPage < 3)
        }
        assertEquals("en:2:65323", catalog.page(1, 24, format = "OVA")!!.animeList.single().id)
        assertEquals("en:3:65323", catalog.page(2, 24, format = "OVA")!!.animeList.single().id)
        assertEquals(listOf(1, 2, 3), pages)
    }

    @Test fun transportFailureAllowsFallbackButCancellationAndValidEmptyResultsStayDistinct() = runBlocking {
        assertNull(EnglishWebCatalog { throw IOException("Offline") }.page(1, 24))
        assertNull(EnglishWebCatalog { """{"ok":false}""" }.page(1, 24))
        assertTrue(EnglishWebCatalog { page("") }.page(1, 24)!!.animeList.isEmpty())
        val interrupted = EnglishWebCatalog { throw CancellationException("Back") }
        assertTrue(runCatching { interrupted.page(1, 24) }.exceptionOrNull() is CancellationException)
    }
}
