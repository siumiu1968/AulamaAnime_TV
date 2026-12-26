package com.jing.sakura.player

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class BoarChatTest {
    private val ep = EnglishEpisode(113415, 40748, 5)
    private val id = "series__first-test--ii-"
    private val duration = 24 * 60_000L

    private fun threads(entry: JsonObject, episode: EnglishEpisode) =
        CrunchyrollEpisodes.match(entry, episode)?.threadIds.orEmpty()

    private fun link(number: String = "5", slug: String = "first-test-ii-") =
        """{"site":"Crunchyroll","title":"Episode $number - First Test -II-",
            "url":"https://www.crunchyroll.com/watch/AABB123$number/$slug"}"""

    private fun media(vararg links: String): JsonObject = JsonParser.parseString(
        """{"id":113415,"idMal":40748,"episodes":24,"isAdult":false,
           "externalLinks":[{"site":"Crunchyroll","url":"https://www.crunchyroll.com/series/GG9876543/series"}],
           "streamingEpisodes":[${links.joinToString()}]}"""
    ).asJsonObject

    @Test fun exactEpisodeUsesBothIdsAndArchivedPunctuationNotArrayPosition() {
        val entry = media(link("10","ten"), link("05"), link("1","one"))
        val expected = listOf(id, "series__first-test-ii-")
        assertEquals(expected, threads(entry, ep))
        assertEquals("AABB12305/first-test-ii-", CrunchyrollEpisodes.match(entry, ep)?.watchKey)
        assertEquals(expected, threads(entry, ep.copy(server = 2)))
        for (invalid in listOf(ep.copy(number = 2), ep.copy(malId = 123),
            ep.copy(aniId = 1), ep.copy(number = 0), ep.copy(dub = true))) {
            assertTrue(threads(entry, invalid).isEmpty())
        }
        entry.addProperty("isAdult", true)
        assertTrue(threads(entry, ep).isEmpty())
    }

    @Test fun rejectsMixedSeasonsSpecialsDubbedEditsAndAmbiguousLinks() {
        for (entry in listOf(
            media(link("5.5")), media(link("5-6")), media(link("SP5")), media(link("13")),
            media(link(), link("05", "other")), media(link(), link("6")),
            media(link().replace("First Test", "First Test (English Dub)")),
            media(link().replace(".com/", ".com.example.org/")), media(link().replace("watch/", "series/")),
            media(link().replace("Crunchyroll", "Other")),
            media(link()).apply { addProperty("episodes", 4) }
        )) assertTrue(threads(entry, ep).isEmpty())
    }

    @Test fun sharedWatchIdsStayOnTheirVerifiedSeasonAndEpisodeAcrossServers() {
        fun checkSeason(id: String, correct: EnglishEpisode, wrong: EnglishEpisode) {
            fun resolve(e: EnglishEpisode): String? {
                val row = link(e.number.toString()).replace("AABB123" + e.number, id)
                val entry = media(row).apply {
                    addProperty("id", e.aniId)
                    addProperty("idMal", e.malId)
                    addProperty("episodes", 51)
                }
                return CrunchyrollEpisodes.match(entry, e)?.watchKey
            }
            for (server in 1..2) {
                val episode = correct.copy(server = server)
                assertEquals("$id/first-test-ii-", resolve(episode))
                assertNull(resolve(wrong.copy(server = server)))
                assertNull(resolve(episode.copy(malId = wrong.malId)))
                assertNull(resolve(episode.copy(aniId = wrong.aniId)))
                assertNull(resolve(episode.copy(number = if (episode.number == 1) 2 else 1)))
            }
        }
        checkSeason("GR3K37MVR", EnglishEpisode(21748, 35842, 1), EnglishEpisode(21746, 33010, 1))
        checkSeason("GY0XK1G26", EnglishEpisode(21748, 35842, 6), EnglishEpisode(21746, 33010, 6))
        checkSeason("GY8VJZ9WY", EnglishEpisode(2923, 2923, 1), EnglishEpisode(5262, 5262, 1))
        checkSeason("GY8VJ8D8Y", EnglishEpisode(2923, 2923, 51), EnglishEpisode(5262, 5262, 51))
        checkSeason("GWDU82VME", EnglishEpisode(109731, 39894, 1), EnglishEpisode(20912, 27989, 1))
        checkSeason("GMKUX193Z", EnglishEpisode(109731, 39894, 13), EnglishEpisode(20912, 27989, 13))
    }

    @Test fun onlyConfirmedSeasonGetsTheOldTitle() {
        val entry = media(link("3","a-dim-light-in-the-darkness-of-despair-humanity-rises-again-1")).apply {
            addProperty("id",16498)
            addProperty("idMal",16498)
            addProperty("episodes",25)
            getAsJsonArray("externalLinks")[0].asJsonObject.addProperty("url","http://www.crunchyroll.com/attack-on-titan")
        }
        val episode = EnglishEpisode(16498,16498,3)
        assertEquals("attack-on-titan__a-dim-light-amid-despair---humanitys-comeback-part-1",
            threads(entry, episode).first())
        entry.addProperty("id", 20958)
        assertEquals(1, threads(entry, episode.copy(aniId = 20958)).size)
    }

    @Test fun secondSeasonNumbersNeverStandInForTheFirstSeason() {
        val entry = media(link("13", "other-episode")).apply {
            addProperty("id", 171018)
            addProperty("idMal", 57334)
            addProperty("episodes", 12)
            getAsJsonArray("externalLinks")[0].asJsonObject
                .addProperty("url", "https://www.crunchyroll.com/series/GG5H5XQ0D/dan-da-dan")
        }
        val first = EnglishEpisode(171018,57334,1)
        val paths = (1..12).map { CrunchyrollEpisodes.match(entry,first.copy(number=it))?.watchKey }
        assertTrue(paths.none { it == null || it.endsWith("other-episode") })
        assertEquals(12, paths.distinct().size)
        assertEquals("dan-da-dan__thats-how-love-starts-ya-know", threads(entry, first).single())
        assertNull(CrunchyrollEpisodes.match(entry,first.copy(number=13)))
        assertNull(CrunchyrollEpisodes.match(entry,first.copy(malId=1)))
        entry.remove("externalLinks")
        assertNull(CrunchyrollEpisodes.match(entry,first))
    }

    private fun row(body: String, seconds: String = "null") = """{"episode_id":"$id","platform":"crunchyroll",
        "content":"$body","language":"en","timecode_seconds":$seconds,
        "is_spoiler":false,"is_deleted":false,"reports_count":0}"""
    private fun parse(vararg rows: String) =
        BoarChat.parse(JsonParser.parseString(rows.joinToString(",", "[", "]")).asJsonArray, id, duration)

    @Test fun acceptsRealMarkersAndASeparateMediaTimeButNeverAPostDate() {
        val cues = parse(row("This was lovely!", "610"), row("00:00 I love the music"),
            row("Look at 01:05","65"), row("00:34 Wow!"), row("00:34 WOW!"),
            row("What an amazing show").replace("null", "null,\"created_at\":\"2026-10-01T12:02:00Z\""))
        assertEquals(listOf(0L, 34000L, 65000L, 610000L), cues.map { it.ms })
        assertTrue(cues.all { it.source == CommentSource.BoarChat })
        assertEquals("This was lovely!", cues.last().text)
    }

    @Test fun filtersAmbiguousTimesWrongLanguagesMistaggedPostsAndHiddenRows() {
        val valid = row("00:20 I love the music")
        val invalid = listOf(
            "null", "true", "{}", valid.replace(id,"other__episode"), valid.replace("crunchyroll","other"),
            valid.replace("\"en\"","\"de\""), valid.replace("spoiler\":false","spoiler\":true"),
            valid.replace("deleted\":false","deleted\":true"), valid.replace("count\":0","count\":5"),
            valid.replace("spoiler\":false","spoiler\":null"), row("5:45"), row("00:35 Un poco de ruido"),
            row("02:00 太精彩了"), row("I love this at 04:04 yesterday"), row("I love this at 4:04 PM"),
            row("It came out at 4:04"), row("05:00 See this at 06:30"), row("24:00 I loved this"),
            row("00:34 I love the music","35"), row("What a beautiful scene","-3"),
            row("I love the music","1440"), row("I love the music","{}"), row("I love the music","\"32\""),
            row("00:44 The best fight www.example.org"), row("01:15 Final manga chapter is out now")
        )
        assertTrue(parse(*invalid.toTypedArray()).isEmpty())
    }

    @Test fun rejectsCrossEpisodeReferencesTimestampsForClocksBookmarksAndHiddenDuplicates() {
        val original = row("At 10:19 I love the music")
        val hidden = original.replace("spoiler\":false","spoiler\":true").replace("love","LOVE ")
        val result = parse(original, hidden, row("Watch episode 1. Around 16:35 I love this scene"),
            row("It is 5:00 in the morning!"), row("03:04 is start time"), row("2:18 I'll be back."),
            row("Skip to 2:17 to skip intro and recap"), row("@somebody I love the music at 03:30"),
            row("@17:20 I love this scene"), row("That was beautiful @ 10:12"),
            row("06:47\\nThis was amazing"))
        assertEquals(listOf(407000L, 612000L, 1040000L), result.map { it.ms })
        assertEquals("I love this scene", result.last().text)
    }

    @Test fun acceptsShortEnglishReactionsWithoutTreatingTheLanguageTagAsProof() {
        val result = parse(row("00:18 He loves sports!"), row("00:42 y’all having lunch?"),
            row("01:13 awww yeeahhh!"), row("01:30 me he perdido"), row("02:01 me has hecho llorar"),
            row("02:14 Un momento precioso"), row("02:45 first first first"), row("03:18 Just 3:19"))
        assertEquals(listOf(18000L, 42000L, 73000L), result.map { it.ms })
    }

    @Test fun mergeKeepsRealTimesAndPartialResultsEvenWhenOneServiceFails() {
        val archive = parse(row("3:12 Look at this!"))
        val existing = Cue(1000, "Wow!", "scroll", 0xffffff)
        val both = EnglishDanmaku.merge(listOf(archive.first().copy(text="LOOK AT THIS!"), existing),archive)
        assertEquals(listOf(1000L,192000L),both?.map { it.ms })
        assertEquals(archive, EnglishDanmaku.merge(null,archive))
        assertEquals(listOf(existing), EnglishDanmaku.merge(listOf(existing),null))
        assertNull(EnglishDanmaku.merge(null,emptyList()))
        assertEquals(emptyList<Cue>(),EnglishDanmaku.merge(emptyList(),emptyList()))
    }
}
