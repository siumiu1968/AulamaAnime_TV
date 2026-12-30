package com.jing.sakura.auth

import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.CycaniSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.TimeZone

class EnglishRecommendationTest {
    private val work = "en:21087:30276"
    private val sequel = "en:97668:34134"
    private val third = "en:153800:52807"

    private fun card(id: String, counts: String = """{"en1":2,"en2":2}"""): String {
        val (_, ani, mal) = id.split(':')
        return """{"id":"$id","title":"Show $ani","anilistId":$ani,"malId":$mal,
            "poster":"/anime/api/image?url=https%3A%2F%2Fexample.org%2F$ani.jpg","tags":["Action"],
            "anilistRating":8.5,"catalogEpisodeCount":2,"providerEpisodeCounts":$counts}"""
    }

    private fun detail(): String = """{"ok":true,"item":{${card(work).drop(1).dropLast(1)},
        "relatedReady":true,"related":[${card(work)},${card(sequel)},${card(sequel)}],
        "recommendations":[${card(sequel)},${card(third)},${card(work)}],
        "personalizedRecommendations":true,"status":"Completed","completion":{"finished":true,"expectedEpisodes":2},
        "episodes":[{"id":"en1:21087:30276:1"},{"id":"en1:21087:30276:2","alternateId":"en2:21087:30276:2"}]}}"""

    private val home get() = """{"ok":true,"recommendations":[${card(sequel)},${card(third)}]}"""

    private class Storage(private val signedIn: Boolean) : AulamaAuthStorage {
        override fun loadSession() = if (!signedIn) null else AuthSession("test-a", "Bearer", Long.MAX_VALUE,
            AulamaAccount("A", "free", "a@example.test"))
        override fun saveSession(session: AuthSession) = Unit
        override fun clearSession() = Unit
        override fun stableDeviceId() = "test-device"
    }

    private fun repository(signedIn: Boolean, response: (Request) -> Pair<Int, String>): AulamaAuthRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val (status, body) = response(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status)
                .message("fixture").body(body.toResponseBody()).build()
        }.build()
        return AulamaAuthRepository(client, Storage(signedIn))
    }

    @Test fun guestUsesOnlyPublicEnglishPicksAndPublicRelatedWithoutAnAccountOrTrial() = runBlocking {
        val requests = mutableListOf<Request>()
        val repo = repository(false) { request ->
            requests.add(request)
            200 to if (request.url.encodedPath.endsWith("recommendations")) home else detail()
        }
        assertEquals(listOf(sequel, third), repo.fetchEnglishRecommendations()!!.map { it.id })
        val result = repo.fetchEnglishRelated(work)!!
        assertTrue(result.completion.finished)
        assertEquals("Completed", result.completion.sourceStatus)
        assertEquals(listOf(sequel), result.related.map { it.id })
        assertTrue(result.recommendations.isEmpty())
        assertFalse(result.personalizedRecommendations)
        assertNull(repo.fetchEnglishRelated(work, "en1:21087:30276:2"))
        assertEquals(listOf("/anime/api/en/recommendations", "/anime/api/en/detail/$work"),
            requests.map { it.url.encodedPath })
        assertEquals("related", requests.last().url.queryParameter("sections"))
        assertTrue(requests.all { it.method == "GET" && it.url.host == "aulama.org" &&
            it.header("Authorization") == null && it.header("X-Aulama-TV-Trial") == null })
    }

    @Test fun guestAndSignedInDetailPicksUseTheirOwnCatalogueAndExcludeTheCurrentSeason() = runBlocking {
        val chinese = """{"ok":true,"recommendations":[{"id":"cw:195","title":"目前作品"},
            {"id":"3712","title":"推薦作品","providerEpisodeCounts":{"cycani":15,"girigiri_cht":0}},
            {"id":"3712","title":"重複"},{"id":"11","title":"隱藏","hidden":true},
            {"id":"12","title":"未上架","catalogOnly":true},{"id":"13","title":"利維坦號戰記"},
            {"id":"14","title":"沒有線路","providerEpisodeCounts":{"cycani":0,"en1":12}},
            {"id":"bad","title":"無效"},null,${card(work)}]}"""
        for (signedIn in listOf(false, true)) {
            val requests = mutableListOf<Request>()
            val repo = repository(signedIn) { request ->
                requests += request
                200 to when (request.url.encodedPath.removePrefix("/anime/api/")) {
                    "en/recommendations" -> """{"ok":true,"recommendations":[${card(work)},${card(sequel)},${card(third, "{}")}]}"""
                    "recommendations" -> chinese
                    else -> error("Unexpected route")
                }
            }
            assertEquals(listOf(sequel), repo.fetchDetailPicks(work, EnglishSource.ID).map { it.id })
            assertEquals(listOf("3712"), repo.fetchDetailPicks("cw:195", CycaniSource.SOURCE_ID).map { it.id })
            assertTrue(repo.fetchDetailPicks("cw:195", EnglishSource.ID).isEmpty())
            assertTrue(repo.fetchDetailPicks(work, CycaniSource.SOURCE_ID).isEmpty())
            assertEquals(listOf(work, "cw:195"), requests.map { it.url.queryParameter("exclude") })
            assertTrue(requests.all { it.header("Authorization") == if (signedIn) "Bearer test-a" else null })
        }
    }

    @Test fun guestChineseRelatedAcceptsCompactCardsButNeverCachesPersonalPicksOrAnotherSeason() = runBlocking {
        val body = """{"ok":true,"item":{"id":"cw:195","title":"本季","relatedReady":true,
            "related":[{"id":"275","title":"續集"},{"id":"cw:195","title":"本季"},${card(work)}],
            "recommendations":[{"id":"3712","title":"個人推介"}],"personalizedRecommendations":true}}"""
        val repo = repository(false) { request ->
            assertEquals("/anime/api/detail/cw:195", request.url.encodedPath)
            assertEquals("related", request.url.queryParameter("sections"))
            assertNull(request.header("Authorization"))
            assertNull(request.header("X-Aulama-TV-Trial"))
            200 to body
        }
        val result = repo.fetchDetailRelated("cw:195", CycaniSource.SOURCE_ID)!!
        assertEquals(listOf("275"), result.related.map { it.id })
        assertTrue(result.recommendations.isEmpty())
        assertFalse(result.personalizedRecommendations)
        assertNull(chineseDetailRelated(body, "cw:196"))
        assertNull(chineseDetailRelated(body.replace("relatedReady\":true", "relatedReady\":false"), "cw:195"))
        assertNull(repo.fetchDetailRelated("cw:195", EnglishSource.ID))
        assertNull(repo.fetchDetailRelated(work, CycaniSource.SOURCE_ID))
    }

    @Test fun announcementsMayHaveRelatedTitlesButCannotBeRecommendedOrOpenTheFinale() {
        val subject = card(work, """{"en1":0,"en2":0}""").dropLast(1) + ""","catalogOnly":true}"""
        val english = """{"ok":true,"item":{${subject.drop(1).dropLast(1)},"relatedReady":true,
            "related":[$subject,${card(sequel)},${card(third, "{}")}],"episodes":[]}}"""
        assertEquals(listOf(sequel), EnglishRecommendationParser.detail(english, work, null)!!.related.map { it.id })
        assertNull(EnglishRecommendationParser.detail(english, work, "en1:21087:30276:1"))
        assertNull(EnglishRecommendationParser.detail(english, sequel, null))
        assertNull(EnglishRecommendationParser.detail(english.replace("\"catalogOnly\":true", "\"hidden\":true"), work, null))
        assertTrue(EnglishRecommendationParser.home("""{"ok":true,"recommendations":[$subject]}""")!!.isEmpty())
        val chinese = """{"ok":true,"item":{"id":"cw:4039","title":"第二季","catalogOnly":true,
            "providerEpisodeCounts":{"cycani":0},"relatedReady":true,"related":[
            {"id":"cw:11","title":"第一季"},{"id":"cw:12","title":"預告","catalogOnly":true},
            {"id":"cw:13","title":"無線路","providerEpisodeCounts":{"cycani":0}}]}}"""
        assertEquals(listOf("cw:11"), chineseDetailRelated(chinese, "cw:4039")!!.related.map { it.id })
        assertNull(chineseDetailRelated(chinese, "cw:11"))
        assertNull(chineseDetailRelated(chinese.replace("\"catalogOnly\":true", "\"hidden\":true"), "cw:4039"))
    }

    @Test fun detailPreviewRefreshesTheSameEpisodeCountWithoutFetchingPlaylists() = runBlocking {
        val paths = mutableListOf<String>()
        var finished = false
        val repo = repository(false) { request ->
            val path = request.url.encodedPath.removePrefix("/anime/api/")
            paths += path
            assertNull(request.header("Authorization"))
            val item = if (path.startsWith("en/")) card(work) else """{"id":"11","title":"作品"}"""
            200 to """{"ok":true,"item":{${item.drop(1).dropLast(1)},"currentEpisode":"Episode 2",
                "completion":{"expectedEpisodes":2,"finished":$finished}}}"""
        }
        assertFalse(repo.fetchSeriesCompletion(work)!!.finished)
        finished = true
        assertTrue(repo.fetchSeriesCompletion(work)!!.finished)
        assertTrue(repo.fetchSeriesCompletion("11")!!.finished)
        assertNull(repo.fetchSeriesCompletion(sequel))
        assertNull(repo.fetchSeriesCompletion("12"))
        assertNull(repo.fetchSeriesCompletion("en:invalid"))
        assertEquals(listOf("en/preview/$work", "en/preview/$work", "preview/11", "en/preview/$sequel", "preview/12"), paths)
    }

    @Test fun signedInFinaleUsesFullDetailAndKeepsRelatedAheadOfPersonalPicks() = runBlocking {
        val requests = mutableListOf<Request>()
        val repo = repository(true) { request ->
            requests.add(request)
            200 to if (request.url.encodedPath.endsWith("recommendations")) home else detail()
        }
        val row = repo.fetchEnglishRecommendations()!!.first()
        assertEquals("https://example.org/97668.jpg", row.imageUrl)
        assertEquals(EnglishSource.ID, row.sourceId)
        assertEquals("8.5", row.rating)
        val result = repo.fetchEnglishRelated(work, "en2:21087:30276:2")!!
        assertEquals(listOf(sequel), result.related.map { it.id })
        assertEquals(listOf(third), result.recommendations.map { it.id })
        assertTrue(result.personalizedRecommendations)
        assertTrue(result.completion.finished)
        assertEquals(2, result.completion.expectedEpisodes)
        assertNull(requests.last().url.query)
        assertEquals("/anime/api/en/detail/$work", requests.last().url.encodedPath)
        assertTrue(requests.all { it.header("Authorization") == "Bearer test-a" })
    }

    @Test fun discardLatePicksWhenTheViewerChanges() = runBlocking {
        lateinit var repo: AulamaAuthRepository
        repo = repository(true) { request ->
            if (request.header("Authorization") == "Bearer test-a") {
                repo.authorize(DeviceTokenPollResult.Authorized("test-b", "Bearer", 3600,
                    AulamaAccount("B", "free", "b@example.test")), System.currentTimeMillis())
                200 to home
            } else 200 to """{"ok":true,"recommendations":[${card(third)}]}"""
        }
        assertNull(repo.fetchEnglishRecommendations())
        assertEquals(listOf(third), repo.fetchEnglishRecommendations()!!.map { it.id })
    }

    @Test fun detailFallbackNeverPublishesAPreviousViewersPicks() = runBlocking {
        lateinit var repo: AulamaAuthRepository
        repo = repository(true) {
            repo.clearSession()
            200 to home
        }
        assertTrue(repo.fetchDetailPicks(work, EnglishSource.ID).isEmpty())
    }

    @Test fun rejectsUnplayableMixedWrongSeasonAndMalformedCardsWithoutLosingValidRows() {
        val body = """{"ok":true,"recommendations":[null,{"id":"cw:195","title":"Wrong language"},
            ${card(work, """{"en1":0,"cycani":12}""")},${card(work).replace("\"malId\":30276", "\"malId\":34134")},
            ${card(work).replace("\"title\":", "\"hidden\":true,\"title\":")},
            ${card(work).replace("\"title\":", "\"catalogOnly\":true,\"title\":")},
            ${card(work, """{"en2":1}""").replace(work, "en:10:20")},
            ${card(third, """{"en2":1}""")},${card(sequel)},${card(third)}]}"""
        assertEquals(listOf(third, sequel), EnglishRecommendationParser.home(body)!!.map { it.id })
        assertTrue(EnglishRecommendationParser.home("""{"ok":true,"recommendations":[]}""")!!.isEmpty())
        assertNull(EnglishRecommendationParser.home("""{"ok":false,"recommendations":[]}"""))
        assertNull(EnglishRecommendationParser.home("unavailable"))
    }

    @Test fun incompleteSeasonsWrongIdentitiesAndShortLinesCannotOpenTheFinale() {
        val last = "en1:21087:30276:2"
        fun parse(body: String, id: String = last) = EnglishRecommendationParser.detail(body, work, id)
        assertNotNull(parse(detail()))
        assertNull(parse(detail(), "en1:21087:30276:1"))
        assertNull(parse(detail().replace("\"finished\":true", "\"finished\":false")))
        assertNull(parse(detail().replace("\"expectedEpisodes\":2", "\"expectedEpisodes\":3")))
        assertNull(parse(detail().replace("\"relatedReady\":true", "\"relatedReady\":false")))
        assertNull(parse(detail().replaceFirst(card(work).dropLast(1), card(sequel).dropLast(1))))
        assertNull(EnglishRecommendationParser.detail(detail(), sequel, null))
    }

    @Test fun invalidIdsNeverLeaveTheDeviceAndNetworkFailuresDoNotEndTheSession() = runBlocking {
        var calls = 0
        val repo = repository(true) {
            when (++calls) {
                1 -> 503 to "temporarily unavailable"
                2 -> 200 to "{"
                else -> throw IOException("offline")
            }
        }
        assertNull(repo.fetchEnglishRelated("cw:195"))
        assertNull(repo.fetchEnglishRelated(work, "en1:97668:34134:2"))
        assertEquals(0, calls)
        assertNull(repo.fetchEnglishRecommendations())
        assertNull(repo.fetchEnglishRelated(work))
        assertNull(repo.fetchEnglishRecommendations())
        assertEquals(3, calls)
        assertNotNull(repo.session.value)
    }

    @Test fun datedAnnouncementsAppearOnlyInScheduleAndNeverInPlayablePicks() {
        val upcoming = card(third, "{}").replace("\"catalogEpisodeCount\":2",
            "\"catalogOnly\":true,\"catalogEpisodeCount\":0,\"status\":\"Coming soon · Wed 22:00 HKT\"")
        val days = (1..7).joinToString(",") { day ->
            val items = if (day == 3) upcoming else ""
            """{"day":$day,"items":[$items]}"""
        }
        val body = """{"ok":true,"days":[$days],"recommendations":[$upcoming]}"""
        val week = EnglishRecommendationParser.schedule(body, 0)!!
        assertEquals(third, week.timeline[2].second.single().id)
        assertTrue(EnglishRecommendationParser.home(body)!!.isEmpty())
        assertNull(EnglishRecommendationParser.schedule(body.replace("22:00 HKT", "22:00"), 0))
    }

    @Test fun scheduleRequestsTheCurrentDeviceZoneOnEveryReadAndRetainsAnnouncements() = runBlocking {
        val original = TimeZone.getDefault()
        val queries = mutableListOf<String?>()
        val repo = repository(true) { request ->
            val zone = request.url.queryParameter("tz")
            queries.add(zone)
            val local = if (zone == "America/New_York") "Sun 19:30" else "Mon 00:30"
            val slot = if (zone == "America/New_York") 7 else 1
            val upcoming = card(third, "{}").replace(""""catalogEpisodeCount":2""",
                """"catalogOnly":true,"catalogEpisodeCount":0,"status":"$local","scheduledAt":"2027-01-04T00:30:00Z"""")
            val days = (1..7).joinToString(",") { """{"day":$it,"items":[${if (it == slot) upcoming else ""}]}""" }
            200 to """{"ok":true,"scheduleTimeZone":"$zone","days":[$days]}"""
        }
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val ny = repo.fetchEnglishSchedule()!!
            assertFalse(ny.hongKongSchedule)
            assertEquals("Sun 19:30", ny.timeline[6].second.single().currentEpisode)
            assertTrue(repo.englishAnnouncements[third]!!.upcoming)
            assertFalse(repo.englishAnnouncements[third]!!.hasEpisodes)
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
            val uk = repo.fetchEnglishSchedule()!!
            assertEquals("Mon 00:30", uk.timeline.first().second.single().currentEpisode)
            assertTrue(uk.timeline[6].second.isEmpty())
            assertEquals(listOf("America/New_York", "Europe/London"), queries)
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test fun localWeekdayAcceptsCanonicalZoneAliasesAndRejectsResponsesFromAnotherZone() {
        val eastern = TimeZone.getTimeZone("US/Eastern")
        val now = CloudTimestamp.parseEpochMs("2027-01-04T00:30:00Z")
        val released = card(work).replace(""""catalogEpisodeCount":2""", """"catalogEpisodeCount":2,"status":"Ep. 2 · Sun 19:30"""")
        val days = (1..7).joinToString(",") { """{"day":$it,"items":[${if (it == 7) released else ""}]}""" }
        val body = """{"ok":true,"scheduleTimeZone":"America/New_York","days":[$days]}"""
        val week = EnglishRecommendationParser.schedule(body, now, eastern)!!
        assertEquals(6, week.current)
        assertEquals("Ep 2 · Sun 19:30", week.timeline[week.current].second.single().currentEpisode)
        assertNull(EnglishRecommendationParser.schedule(body, now, TimeZone.getTimeZone("Europe/London")))
        val legacy = EnglishRecommendationParser.schedule("""{"ok":true,"days":[$days]}""", now, eastern)!!
        assertTrue(legacy.hongKongSchedule)
        assertEquals(0, legacy.current)
    }

    private fun mondaySchedule(item: String, zone: String? = null): String {
        val days = (1..7).joinToString(",") { """{"day":$it,"items":[${if (it == 1) item else ""}]}""" }
        val zoneField = zone?.let { ""","scheduleTimeZone":"$it"""" }.orEmpty()
        return """{"ok":true,"days":[$days]$zoneField}"""
    }

    @Test fun onlyLegacyHktRowsCanUseVerifiedProviderCountsWhenCatalogCountIsAbsent() {
        val old = card(work, """{"en1":1,"en2":2}""").replace(""""catalogEpisodeCount":2""",
            """"status":"Ep. 2 · Mon 23:35 HKT"""")
        var count = 0
        val week = EnglishRecommendationParser.schedule(mondaySchedule(old)) { _, _, n -> count = n }!!
        assertTrue(week.hongKongSchedule)
        assertEquals("Ep 2 · Mon 23:35 HKT", week.timeline.first().second.single().currentEpisode)
        assertEquals(2, count)
        assertNull(EnglishRecommendationParser.schedule(mondaySchedule(old.replace(" HKT", ""), "UTC"),
            timeZone = TimeZone.getTimeZone("UTC")))
        for (bad in listOf(old.replace(" HKT", ""), old.replace(""""en1":1,"en2":2""", """"en3":2"""),
            old.replace(""""status":""", """"catalogEpisodeCount":null,"status":"""),
            old.replace(""""status":""", """"catalogOnly":true,"status":"""))) {
            assertNull(EnglishRecommendationParser.schedule(mondaySchedule(bad)))
        }
    }

    @Test fun fixedOffsetAndStaleHktUseTheScheduledInstantEvenWhenTheLocalDayChanges() {
        val zone = TimeZone.getTimeZone("GMT+05:30")
        val moment = "2027-01-03T18:00:00.000Z"
        val stale = card(work).dropLast(1) + ""","status":"Ep. 2 · Mon 02:00 HKT","scheduledEpisode":3,
            "scheduledAt":"$moment","nextAiringAt":"2027-01-05T18:00:00Z"}"""
        val body = mondaySchedule(stale, "+05:30")
        val week = EnglishRecommendationParser.schedule(body, CloudTimestamp.parseEpochMs(moment), zone)!!
        assertFalse(week.hongKongSchedule)
        assertEquals(6, week.current)
        assertTrue(week.timeline.first().second.isEmpty())
        val item = week.timeline.last().second.single()
        assertEquals("Ep 2 · Sun 23:30", item.currentEpisode)
        assertEquals("Ep 3 scheduled · Sun 23:30", item.scheduledLabel)
        assertNull(EnglishRecommendationParser.schedule(body.replace(moment, "invalid"), timeZone = zone))
        assertNull(EnglishRecommendationParser.schedule(body.replace("+05:30", "-05:30"), timeZone = zone))
        assertNull(EnglishRecommendationParser.schedule(body.replace("+05:30", "+25:00"), timeZone = zone))
    }

    @Test fun recommendationsAndUpcomingDetailsConvertOnlyExplicitNextAiringInstants() {
        val original = TimeZone.getDefault()
        val moment = "2027-01-04T00:30:00Z"
        val info = ""","status":"Ep. 2 · Mon 08:30 HKT","nextAiringAt":"$moment"}"""
        val body = """{"ok":true,"recommendations":[${card(work).dropLast(1)}$info]}"""
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            assertEquals("Ep 2 · Sun 19:30", EnglishRecommendationParser.home(body)!!.single().currentEpisode)
            for (fallback in listOf(body.replace("nextAiringAt", "scheduledAt"), body.replace(moment, "invalid"))) {
                assertEquals("Ep 2 · Mon 08:30 HKT", EnglishRecommendationParser.home(fallback)!!.single().currentEpisode)
            }
            val pending = card(work, "{}").dropLast(1) + ""","relatedReady":true,"related":[],"catalogOnly":true""" +
                info.replace("Ep. 2", "Coming soon")
            val payload = EnglishRecommendationParser.detail("""{"ok":true,"item":$pending}""", work, null)!!
            assertEquals("Coming soon · Sun 19:30", payload.catalogItem!!.currentEpisode)
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kathmandu"))
            assertEquals("Ep 2 · Mon 06:15", EnglishRecommendationParser.home(body)!!.single().currentEpisode)
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test fun sameShowOnTwoDatesKeepsBothSlotsWithoutRepeatingADailyCard() {
        fun event(day: String) = card(work).replace(""""catalogEpisodeCount":2""",
            """"catalogEpisodeCount":2,"status":"Ep. 2 · $day 19:30","scheduledEpisode":3""")
        val days = (1..7).joinToString(",") { day ->
            val items = when (day) {
                1 -> listOf(event("Mon"), event("Mon")).joinToString(",")
                4 -> event("Thu")
                else -> ""
            }
            """{"day":$day,"items":[$items]}"""
        }
        val body = """{"ok":true,"scheduleTimeZone":"Europe/London","days":[$days]}"""
        val week = EnglishRecommendationParser.schedule(body, timeZone = TimeZone.getTimeZone("Europe/London"))!!
        assertEquals("Ep 2 · Mon 19:30", week.timeline[0].second.single().currentEpisode)
        assertEquals("Ep 2 · Thu 19:30", week.timeline[3].second.single().currentEpisode)
        assertEquals("Ep 3 scheduled · Thu 19:30", week.timeline[3].second.single().scheduledLabel)
        val earlier = EnglishRecommendationParser.schedule(body.replace("\"scheduledEpisode\":3", "\"scheduledEpisode\":1"),
            timeZone = TimeZone.getTimeZone("Europe/London"))!!.timeline[3].second.single()
        assertEquals("Ep 1 · Thu 19:30", earlier.scheduledLabel)
        assertEquals("Ep 2 · Thu 19:30", earlier.currentEpisode)
    }

    @Test fun aFirstReleaseUpdatesAnOpenScheduleBeforeItsMenuIsReachableWithoutInventingAnyEpisodes() = runBlocking {
        val pending = card(work, "{}").replace("\"catalogEpisodeCount\":2",
            """"catalogOnly":true,"catalogEpisodeCount":0,"scheduledEpisode":1,"status":"Thu 19:30","summary":"Synopsis." """)
        val available = card(work, """{"en2":2}""").replace("\"catalogEpisodeCount\":2",
            """"catalogEpisodeCount":2,"scheduledEpisode":3,"status":"Ep. 3 · Thu 19:30" """)
        var row = pending
        var core = false
        val repo = repository(false) { request ->
            when (request.url.encodedPath.removePrefix("/anime/api/en/")) {
                "schedule" -> {
                    val days = (1..7).joinToString(",") { """{"day":$it,"items":[${if (it == 4) row else ""}]}""" }
                    200 to """{"ok":true,"scheduleTimeZone":"${request.url.queryParameter("tz")}","days":[$days]}"""
                }
                "detail/$work" -> if (!core) 503 to "Unavailable" else 200 to """{"ok":true,"item":{
                    ${available.drop(1).dropLast(1)},"episodes":[
                    {"id":"en2:21087:30276:1","episodeIndex":0},{"id":"en2:21087:30276:2","episodeIndex":1}]}}"""
                else -> 503 to "Unavailable"
            }
        }
        val source = EnglishSource(repo)
        assertEquals("Ep 1 scheduled · Thu 19:30", source.publishedSchedule()!!.timeline[3].second.single().scheduledLabel)
        assertTrue(source.fetchDetailPage(work).upcoming)
        row = available.replace(""""en2":2""", """"en2":9""")
        assertNull(source.publishedSchedule())
        assertTrue(repo.englishAnnouncements[work]!!.upcoming)
        row = available
        val current = source.publishedSchedule()!!.timeline[3].second.single()
        assertEquals("Ep 2 · Thu 19:30", current.currentEpisode)
        assertEquals("Ep 3 scheduled · Thu 19:30", current.scheduledLabel)
        val offline = source.fetchDetailPage(work)
        assertFalse(offline.upcoming)
        assertFalse(offline.hasEpisodes)
        assertEquals("Synopsis.", offline.description)
        assertTrue(source.fetchVideoUrl(work, "en2:21087:30276:1") is com.jing.sakura.data.Resource.Error)
        core = true
        val detail = source.fetchDetailPage(work)
        assertNull(repo.englishAnnouncements[work])
        assertEquals(listOf("en2:21087:30276:1", "en2:21087:30276:2"),
            detail.playLists.single().episodeList.map { it.episodeId })
        assertTrue(source.fetchVideoUrl(work, "en2:21087:30276:3") is com.jing.sakura.data.Resource.Error)
    }

    @Test fun scheduleOnlyAnnouncementsStayUnplayableAcrossDetailOutagesAndAccountChangesUntilRelease() = runBlocking {
        val pending = card(third, "{}").replace("\"catalogEpisodeCount\":2",
            """"catalogOnly":true,"catalogEpisodeCount":0,"status":"Awaiting English release · Thu 21:00 HKT",
                "summary":"Public synopsis","format":"TV","progress":83,"favorite":true,
                "completion":{"expectedEpisodes":18},"recommendations":[${card(work)}]""")
        val days = (1..7).joinToString(",") { day ->
            """{"day":$day,"items":[${if (day == 4) pending else ""}]}"""
        }
        var released = false
        val requests = mutableListOf<String>()
        val repo = repository(true) { request ->
            val path = request.url.encodedPath.removePrefix("/anime/api/en/")
            requests.add(path)
            when {
                path == "schedule" -> 200 to """{"ok":true,"days":[$days]}"""
                path == "detail/$third" && released -> 200 to """{"ok":true,"item":{
                    ${card(third, """{"en2":2}""").drop(1).dropLast(1)},"episodes":[
                    {"id":"en2:153800:52807:1","episodeIndex":0},{"id":"en2:153800:52807:2","episodeIndex":1}]}}"""
                else -> 503 to "Unavailable"
            }
        }
        val source = EnglishSource(repo)
        assertEquals(third, repo.fetchEnglishSchedule()!!.timeline[3].second.single().id)
        val announcement = source.fetchDetailPage(third)
        assertEquals(listOf("schedule", "detail/$third", "preview/$third"), requests)
        assertTrue(announcement.upcoming)
        assertFalse(announcement.hasEpisodes)
        assertEquals("Public synopsis", announcement.description)
        assertTrue(announcement.otherAnimeList.isEmpty())
        assertEquals(0 to 0, announcement.lastPlayEpisodePosition)
        assertTrue(source.fetchVideoUrl(third, "en1:153800:52807:1") is com.jing.sakura.data.Resource.Error)
        repo.clearSession()
        val guest = EnglishSource(repo)
        assertEquals(announcement, guest.fetchDetailPage(third))
        assertNull(repository(false) { error("Unexpected network request") }.englishAnnouncements[third])
        released = true
        val live = guest.fetchDetailPage(third)
        assertFalse(live.upcoming)
        assertEquals(listOf("en2:153800:52807:1", "en2:153800:52807:2"),
            live.playLists.single().episodeList.map { it.episodeId })
        assertNull(repo.englishAnnouncements[third])
    }

    @Test fun scheduleUsesTheSharedWeekAndOnlyPlayableTitles() = runBlocking {
        val days = (1..7).joinToString(",") { day ->
            val rows = when (day) {
                1 -> card(work)
                7 -> listOf(card(work), card(sequel), card(third, "{}"), """{"id":"11","title":"原版"}""").joinToString(",")
                else -> ""
            }
            """{"day":$day,"items":[$rows]}"""
        }
        val repo = repository(false) { request ->
            assertEquals("/anime/api/en/schedule", request.url.encodedPath)
            assertNull(request.header("Authorization"))
            200 to """{"ok":true,"days":[$days]}"""
        }
        val week = repo.fetchEnglishSchedule()!!
        assertTrue(week.hongKongSchedule)
        assertEquals(7, week.timeline.size)
        assertEquals(work, week.timeline.first().second.single().id)
        assertEquals(sequel, week.timeline.last().second.single().id)
        assertNull(EnglishRecommendationParser.schedule("""{"ok":true,"days":[]}""", 0))
    }

    @Test fun bilingualQueriesRequireTheCorrectEditionAndMatchingPreview() = runBlocking {
        val chinese = """{"id":"11","title":"作品"}"""
        var mismatch = false
        val repo = repository(false) { request ->
            assertNull(request.header("Authorization"))
            val url = request.url
            200 to when (url.encodedPath.removePrefix("/anime/api/")) {
                "search" -> """{"items":[$chinese]}"""
                "en/search" -> """{"items":[${card(work)}]}"""
                "en/counterpart" -> {
                    val other = if (url.queryParameter("animeId") == "11") work else "11"
                    """{"ok":true,"animeId":"$other"}"""
                }
                "en/preview/$work" -> """{"ok":true,"item":${card(if (mismatch) sequel else work)}}"""
                "preview/11" -> """{"ok":true,"item":$chinese}"""
                else -> error("unexpected path")
            }
        }
        assertEquals(work, repo.translatedSearch("作品", true).single().id)
        assertEquals("11", repo.translatedSearch("Show", false).single().id)
        mismatch = true
        assertTrue(repo.translatedSearch("作品", true).isEmpty())
    }

    @Test fun favoritesAndResumeUseTheSameEditionAsTheCurrentScreen() = runBlocking {
        val paths = mutableListOf<String>()
        val repo = repository(true) { request ->
            val path = request.url.toString().substringAfter("/anime/api/")
            paths.add(path)
            val id = if (path.startsWith("en/")) work else "11"
            200 to """{"ok":true,"items":[{"animeId":"$id","id":"$id","title":"Title","episodeIndex":2,"currentTime":221,"duration":1400}]}"""
        }
        for ((source, id) in listOf(EnglishSource.ID to work, "cycani" to "11")) {
            assertEquals(id, repo.fetchFavorites(source).single().id)
            assertEquals(221.0, repo.fetchTvHistoryItem(id)!!.currentTimeSeconds, 0.001)
            assertTrue(repo.deleteFavorite(id))
        }
        assertEquals(listOf("en/favorites", "en/history", "en/favorites/$work",
            "favorites?edition=zh", "history?edition=zh", "favorites/11?edition=zh"), paths)
    }
}
