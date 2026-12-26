package com.jing.sakura.player

import com.google.gson.JsonParser
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.data.EnglishCatalog
import com.jing.sakura.repo.EnglishEditions
import com.jing.sakura.repo.EnglishRouteCheck
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.EnglishProvider
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class EnglishEditionTest {
    private val editions = File("src/main/assets/english-editions.json").bufferedReader().use(EnglishEditions::read)
    private fun id(ani: Int, mal: Int, n: Int, count: Int) =
        editions.catalogueEpisodeId(EnglishEpisode(ani, mal, n), count)

    @Test fun exSeasonUsesTheWholeOvaInsteadOfTheTwoMinuteBonus() {
        assertEquals(133119, id(12187, 12187, 1, 1))
        assertNull(id(12187, 12187, 1, 2))
        assertNull(id(12187, 12187, 2, 1))
    }

    @Test fun neverPairsAnOvaOrInsertedEpisodeWithTheNextRegularEpisode() {
        assertEquals(200233, id(10464, 10464, 1, 10))
        assertEquals(200242, id(10464, 10464, 10, 10))
        assertEquals(294007, id(15963, 15963, 1, 1))
        assertEquals(1378022, id(179999, 59490, 1, 1))
        assertEquals(1526365, id(178754, 59177, 1, 11))
        assertNull(id(20447, 20507, 13, 12))
        assertNull(id(20447, 20507, 1, 14))
        assertNull(id(10464, 15963, 1, 10))
    }

    @Test fun highCardEpisode25BelongsToItsOwnRelease() {
        assertEquals(setOf(163151 to 54869, 176369 to 58531), editions.matches("至高之牌 第二季"))
        assertEquals(1277006, id(163151, 54869, 12, 12))
        assertNull(id(163151, 54869, 13, 13))
        assertEquals(1319999, id(176369, 58531, 1, 1))
    }

    @Test fun dateALiveSpecialsKeepTheirOwnSeasonAndIdentity() {
        assertEquals(setOf(15583 to 15583, 17641 to 17641), editions.matches("約會大作戰"))
        assertEquals(setOf(19163 to 19163, 20767 to 22961), editions.matches("约会大作战2"))
        assertEquals(247855, id(17641, 17641, 1, 1))
        assertEquals(380890, id(20767, 22961, 1, 1))
        assertNull(id(19163, 19163, 11, 11))
        assertNull(id(15583, 15583, 1, 25))
    }

    @Test fun chunibyoShortsAreSeparateFromTheOvaAndTheMainSeason() {
        assertEquals(setOf(14741 to 14741, 16934 to 16934, 15879 to 15879), editions.matches("中二病也要談戀愛！"))
        assertEquals(198022, id(14741, 14741, 12, 12))
        assertEquals(227091, id(16934, 16934, 1, 1))
        assertEquals(220105, id(15879, 15879, 1, 7))
        assertEquals(285758, id(15879, 15879, 7, 7))
        assertNull(id(15879, 15879, 1, 6))
    }

    @Test fun yamaSpecialsDoNotAdvanceTheNumberOfTheNextRegularEpisode() {
        assertTrue(editions.matches("向山進發 第二季").containsAll(setOf(20485 to 21435, 21003 to 27887)))
        assertEquals(411007, id(20485, 21435, 6, 24))
        assertEquals(442284, id(21003, 27887, 1, 2)) // 6.5
        assertEquals(411008, id(20485, 21435, 7, 24))
        assertEquals(411025, id(20485, 21435, 24, 24))
        assertEquals(510001, id(21003, 27887, 2, 2)) // 25
        assertNull(id(20485, 21435, 7, 26))
    }

    @Test fun kenganSeasonTwoHasTwoDistinctPartsEvenWhenListedAsOneSeason() {
        assertEquals(setOf(146638 to 51369, 169692 to 56704), editions.matches("拳愿阿修罗第二季"))
        assertEquals(1250890, id(146638, 51369, 12, 12))
        assertEquals(1382366, id(169692, 56704, 1, 16))
        assertEquals(1382381, id(169692, 56704, 16, 16))
        assertNull(id(146638, 51369, 13, 28))
        assertNull(id(169692, 51369, 1, 16))
    }

    @Test fun collectionsResolveToTheCorrectPartAndEpisode() {
        assertEquals(setOf(125426 to 43692, 132193 to 48707), editions.matches("極主夫道"))
        assertEquals(1020568, id(125426, 43692, 5, 5))
        assertEquals(1053410, id(132193, 48707, 1, 5))
        assertEquals(1053414, id(132193, 48707, 5, 5))
        assertNull(id(125426, 43692, 6, 10))
        assertEquals(setOf(100891 to 36903, 111048 to 40269), editions.matches("拳愿阿修罗"))
        assertEquals(898705, id(100891, 36903, 12, 12))
        assertEquals(900615, id(111048, 40269, 1, 12))
        assertEquals(715691, id(98635, 35466, 1, 4))
        assertEquals(1092423, id(144677, 50953, 13, 24))
        assertEquals(1115540, id(144677, 50953, 14, 24))
        assertEquals(1093127, id(146722, 51367, 12, 26))
        assertEquals(1122368, id(146722, 51367, 13, 26))
        assertEquals(4, editions.matches("玉響~畢業寫真~").size)
    }

    @Test fun finalSpecialHasItsOwnIdAndUsesEpisodeTwoOnTheCombinedRoute() {
        val source = JsonParser.parseString("""{"id":162314,"idMal":null,"format":"SPECIAL",
          "episodes":1,"status":"FINISHED","title":{"english":"Final Chapters Special 2"}}""").asJsonObject
        val item = requireNotNull(EnglishSource.card(source))
        assertEquals("en:162314:51535", item.id)
        val saved = EnglishEpisode(162314, 51535, 1, server = 2)
        assertEquals(EnglishEpisode(146984, 51535, 2, server = 2), EnglishEditions.playback(saved))
        assertNull(EnglishEditions.playback(saved.copy(number = 2)))
        assertEquals(saved, EnglishEditions.standalone(requireNotNull(EnglishEditions.playback(saved))))
        assertNull(EnglishEditions.standalone(EnglishEpisode(146984, 51535, 1, server = 2)))
        assertEquals(1178723, editions.catalogueEpisodeId(saved, 1))
        source.addProperty("id", 1234)
        assertNull(EnglishSource.card(source))
    }

    @Test fun routeCannotChangeShowNumberLanguageOrSkipAMissingPackage() {
        val ep = EnglishEpisode(111048, 40269, 1)
        val boot = JsonParser.parseString("""{"source":"anilist","episode":1,"id":111048,
            "effectiveLanguage":"sub","core":{"anilistId":111048,"malId":40269},
            "anipmPackages":{"anilistId":111048,"episodes":{"1":{"key":"a111048e1","sub":true}}}}""").asJsonObject
        assertTrue(EnglishRouteCheck.valid(boot, ep, true))
        assertFalse(EnglishRouteCheck.valid(boot, ep.copy(number = 2), true))
        assertFalse(EnglishRouteCheck.valid(boot, ep.copy(malId = 12), true))
        assertFalse(EnglishRouteCheck.valid(boot, ep.copy(dub = true), true))
        assertFalse(EnglishRouteCheck.valid(boot, ep.copy(aniId = 1), false))
        boot.getAsJsonObject("anipmPackages").getAsJsonObject("episodes").getAsJsonObject("1").addProperty("key", "a111048e2")
        assertFalse(EnglishRouteCheck.valid(boot, ep, true))
        boot.getAsJsonObject("anipmPackages").getAsJsonObject("episodes").remove("1")
        assertFalse(EnglishRouteCheck.valid(boot, ep, true))
    }

    @Test fun sameLabelCannotCrossASeasonAndDifferentLabelsCanIdentifyOneEpisode() {
        val source = AnimePlayListEpisode("Ep 1", "en1:111048:40269:1")
        val wrong = AnimePlayListEpisode("Ep 1", "en2:100891:36903:1")
        val right = AnimePlayListEpisode("第13集", "en2:111048:40269:1")
        fun find(vararg items: AnimePlayListEpisode) =
            PlaybackSourceFallbackPolicy.matchingEpisode(AnimePlayList("Sub", items.toList()), source)
        assertEquals(1, find(wrong, right))
        assertNull(find(wrong))
        assertNull(find(right, right))
        assertNull(find(AnimePlayListEpisode("Ep 1", "unknown")))
    }

    @Test fun chapterCountsDoNotGeneratePhantomEpisodes() {
        fun count(ani: Int, mal: Int, total: Int) = EnglishSource.released(
            JsonParser.parseString("""{"id":$ani,"idMal":$mal,"episodes":$total,"status":"FINISHED"}""").asJsonObject)
        assertEquals(24, count(21804, 33255, 120))
        assertEquals(12, count(144676, 50955, 60))
        assertEquals(1, count(1689, 1689, 3))
        assertEquals(12, count(19603, 22297, 13))
        assertEquals(13, count(19603, 27821, 13))
        assertEquals(435522, id(19603, 22297, 1, 12))
        assertEquals(436170, id(19603, 22297, 12, 12))
        assertNull(EnglishEditions.playback(EnglishEpisode(19603, 22297, 13)))
        assertEquals(60, count(144676, 12, 60))
        assertEquals(672225, id(21804, 33255, 24, 24))
        assertNull(EnglishEditions.playback(EnglishEpisode(21804, 33255, 25)))
        assertEquals(4, editions.matches("银魂 第四季").size)
        assertEquals(751749, id(99714, 35843, 1, 13))
        assertEquals(3, editions.matches("城市猎人").size)
        assertEquals(199109, id(15489, 15489, 1, 73))
    }

    @Test fun splitCutAndFeatureCannotShareAutoplayOrFallbackPositions() {
        val media = JsonParser.parseString("""{"id":20593,"idMal":21855,"format":"TV","status":"FINISHED",
            "episodes":5,"title":{"english":"Hanamonogatari"}}""").asJsonObject
        val lines = EnglishSource.detail(media, "en:20593:21855").playLists
        assertEquals(listOf(1, 1, 4, 4), lines.map { it.episodeList.size })
        val special = lines.first().episodeList.single()
        assertEquals("Full special (1–5)", special.episode)
        assertEquals(0, PlaybackSourceFallbackPolicy.matchingEpisode(lines[1], special))
        assertNull(PlaybackSourceFallbackPolicy.matchingEpisode(lines[2], special))
        assertEquals("Ep 2", lines[2].episodeList.first().episode)
        assertEquals(3, PlaybackSourceFallbackPolicy.matchingEpisode(lines[3], lines[2].episodeList.last()))
        val film = requireNotNull(EnglishStream.decode(special.episodeId))
        assertTrue(EnglishEditions.acceptsCut(film, 6_959_950))
        assertFalse(EnglishEditions.acceptsCut(film, null))
        assertFalse(EnglishEditions.acceptsCut(film, 1_543_128))
        assertFalse(EnglishEditions.acceptsCut(film.copy(number = 2), 6_959_950))
        assertTrue(EnglishEditions.acceptsCut(film.copy(number = 2), 1_543_128))
    }

    @Test fun distinguishRecapsPrequelsAndIndividualSpecials() {
        assertEquals(setOf(17074 to 17074, 20593 to 21855), editions.matches("物语系列 2nd season"))
        assertEquals(288825, id(17074, 17074, 6, 26))
        assertEquals(288830, id(17074, 17074, 11, 26))
        assertEquals(288835, id(17074, 17074, 16, 26))
        assertEquals(751952, id(97769, 34445, 1, 6))
        assertEquals(setOf(889 to 889, 1519 to 1519, 8440 to 8440), editions.matches("黑礁"))
        assertEquals(241787, id(8440, 8440, 1, 7))
        assertEquals(37941, id(4901, 4901, 1, 5))
        assertEquals(130707, id(1913, 1913, 5, 5))
        assertEquals(10823, id(245, 245, 1, 43))
        assertEquals(11175, id(516, 516, 52, 358))
        assertEquals(905531, id(114308, 40540, 1, 11))
        assertEquals(125743, id(11701, 11701, 1, 1))
        assertEquals(133415, id(11111, 11111, 1, 12))
    }

    @Test fun splitSeasonsRequireTheExactProviderKey() {
        val ep = EnglishEpisode(149939, 210, 1)
        val boot = JsonParser.parseString("""{"episode":1,"core":{"anilistId":149939,"malId":null},
            "packages":{"episodes":{"1":{"key":"a149939e1","sub":true}}}}""").asJsonObject
        assertEquals(210, EnglishEditions.malFor(149939, null, "TV", 143))
        assertFalse(EnglishProvider.canUseMalRoute(ep))
        assertTrue(EnglishRouteCheck.valid(boot, ep, true))
        assertFalse(EnglishRouteCheck.valid(boot, ep.copy(aniId = 210), true))
        boot.remove("packages")
        assertFalse(EnglishRouteCheck.valid(boot, ep, true))
        assertEquals(246223, id(149939, 210, 1, 143))
        assertNull(EnglishEditions.playback(EnglishEpisode(210, 210, 19)))
    }

    @Test fun seasonOneNeverReplacesTheFirstEpisodeOfAnotherSeason() {
        for ((ani, parent, count) in listOf(
            Triple(20985, 23135, 51), Triple(21559, 23135, 51), Triple(20181, 15061, 51),
            Triple(20794, 15061, 51), Triple(21307, 15061, 26), Triple(146310, 2043, 37))) {
            val ep = EnglishEpisode(ani, parent, 1)
            assertEquals(parent, EnglishEditions.malFor(ani, null, "TV", count))
            assertNull(EnglishEditions.malFor(ani, null, "TV", count + 1))
            assertNull(EnglishEditions.malFor(ani, parent, "OVA", count))
            assertNull(EnglishEditions.malFor(ani, 1, "TV", count))
            assertEquals(ep, EnglishEditions.playback(ep))
            assertFalse(EnglishProvider.canUseMalRoute(ep))
            assertNull(EnglishEditions.playback(ep.copy(malId = 1)))
            assertNotNull(EnglishEditions.playback(ep.copy(number = count)))
            assertNull(EnglishEditions.playback(ep.copy(number = count + 1)))
            val boot = JsonParser.parseString("""{"episode":1,"core":{"anilistId":$ani,"malId":null},
                "packages":{"episodes":{"1":{"key":"a${ani}e1","sub":true}}}}""").asJsonObject
            assertTrue(EnglishRouteCheck.valid(boot, ep, true))
            boot.getAsJsonObject("packages").getAsJsonObject("episodes").getAsJsonObject("1")
                .addProperty("key", "a${parent}e1")
            assertFalse(EnglishRouteCheck.valid(boot, ep, true))
        }
        assertNull(EnglishEditions.playback(EnglishEpisode(20742, 23135, 39)))
        assertNull(EnglishEditions.playback(EnglishEpisode(15061, 15061, 51)))
        assertNull(EnglishEditions.playback(EnglishEpisode(2043, 2043, 37)))
    }

    @Test fun combinedStreamsTranslateOnlyTheRequestAndKeepCanonicalPartNumbers() {
        fun check(ani: Int, mal: Int, size: Int, format: String, parent: Int, offset: Int) {
            assertEquals(mal, EnglishEditions.malFor(ani, null, format, size))
            val selected = EnglishEpisode(ani, mal, 1, server = 2)
            val route = EnglishEpisode(parent, mal, offset + 1, server = 2)
            assertEquals(route, EnglishEditions.playback(selected))
            assertEquals(selected, EnglishEditions.standalone(route))
            assertEquals(route.copy(number = offset + size), EnglishEditions.playback(selected.copy(number = size)))
            assertNull(EnglishEditions.playback(selected.copy(number = size + 1)))
            assertNull(EnglishEditions.playback(route))
            assertNull(EnglishEditions.standalone(route.copy(number = offset)))
            assertFalse(EnglishProvider.canUseMalRoute(route))
            assertFalse(EnglishProvider.canUseMalRoute(selected))
            assertNotNull(EnglishEditions.playback(route.copy(number = offset)))
            assertEquals(1, selected.number)
        }
        check(148179, 48624, 1, "MOVIE", 132232, 1)
        check(171099, 55357, 1, "MOVIE", 165253, 1)
        check(114721, 40438, 6, "ONA", 111964, 6)
        check(108339, 1520, 2, "OVA", 1520, 10)
        check(98542, 32717, 50, "TV", 21648, 50)
        check(129608, 567, 13, "TV", 567, 13)
        check(118168, 37980, 12, "ONA", 104187, 24)
        val stage = EnglishEpisode(210482, 61469, 1)
        assertEquals(stage, EnglishEditions.playback(stage))
        assertFalse(EnglishProvider.canUseMalRoute(stage))
    }

    @Test fun chronologicalHaruhiContainsEachOfTheTwoBroadcastsExactlyOnce() {
        val order = listOf(2, 3, 5, 10, 13, 14, 4, -1, 7, 6, 8, -2, -3, -4, -5, -6, -7,
            -8, -9, -10, -11, -12, -13, -14, 1, 12, 11, 9)
        for (server in 1..2) {
            val requests = (1..28).map { n ->
                val saved = EnglishEpisode(4382, 4382, n, server = server)
                val target = requireNotNull(EnglishEditions.playback(saved))
                val show = if (order[n - 1] < 0) 4382 else 849
                assertEquals(EnglishEpisode(show, show, kotlin.math.abs(order[n - 1]), server = server), target)
                assertFalse(EnglishProvider.canUseMalRoute(target))
                assertEquals(n, EnglishStream.decode(saved.id)?.number)
                target
            }
            assertEquals(28, requests.distinct().size)
        }
        assertNull(EnglishEditions.playback(EnglishEpisode(4382, 849, 1)))
        assertNull(EnglishEditions.playback(EnglishEpisode(4382, 4382, 29)))
        assertNull(EnglishEditions.playback(EnglishEpisode(849, 849, 15)))
        assertEquals(14735, id(4382, 4382, 28, 28))
    }

    @Test fun tvSkipsTheFourOvasAndDoesNotLoseTheFinalFourEpisodes() {
        assertEquals(setOf(1577 to 1577, 1372 to 1372), editions.matches("逮捕令"))
        assertEquals(11545, id(1577, 1577, 1, 4))
        assertEquals(11549, id(1372, 1372, 1, 47))
        assertEquals(129064, id(1372, 1372, 47, 47))
        for (server in 1..2) {
            val pilot = EnglishEpisode(1577, 1577, 1, server = server)
            assertEquals(pilot, EnglishEditions.playback(pilot))
            val tv = EnglishEpisode(1372, 1372, 1, server = server)
            assertEquals(tv.copy(number = 5), EnglishEditions.playback(tv))
            assertEquals(tv.copy(number = 51), EnglishEditions.playback(tv.copy(number = 47)))
            assertNull(EnglishEditions.playback(tv.copy(number = 48)))
            assertNull(EnglishEditions.playback(tv.copy(malId = 1577)))
            assertNull(EnglishEditions.playback(pilot.copy(number = 5)))
        }
    }

    @Test fun multipleSequelsCanShareOneTransportWithoutTakingOneAnothersSlot() {
        val two = EnglishEpisode(129595, 1935, 1, server = 2)
        val three = EnglishEpisode(129591, 1935, 1, server = 2)
        val movie = EnglishEpisode(1935, 1935, 1, server = 2)
        val parts = listOf(movie, two, three, three.copy(number = 2))
        parts.forEachIndexed { i, saved ->
            val route = movie.copy(number = i + 1)
            assertEquals(route, EnglishEditions.playback(saved))
            assertEquals(saved.takeUnless { it == movie }, EnglishEditions.standalone(route))
        }
        assertNull(EnglishEditions.playback(movie.copy(number = 2)))
        assertNull(EnglishEditions.playback(two.copy(number = 2)))
        assertNull(EnglishEditions.playback(three.copy(number = 3)))
        assertNull(EnglishEditions.standalone(movie.copy(number = 5)))
        assertNull(EnglishEditions.standalone(movie.copy(malId = 1577, number = 2)))
    }

    @Test fun moviePartsAndCombinedEpisodesGetDistinctLabelsAndNoForeignTimelines() {
        fun list(ani: Int, mal: Int, count: Int) = EnglishSource.detail(JsonParser.parseString(
            """{"id":$ani,"idMal":$mal,"format":"MOVIE","status":"FINISHED","episodes":$count,"title":{"english":"Film"}}"""
        ).asJsonObject, "en:$ani:$mal").playLists
        for ((ani, mal, size) in listOf(Triple(20978, 23293, 2), Triple(182158, 59957, 4))) {
            for (line in list(ani, mal, 1)) {
                assertEquals((1..size).map { "Part $it" }, line.episodeList.map { it.episode })
                for (part in line.episodeList) {
                    val ep = requireNotNull(EnglishStream.decode(part.episodeId))
                    assertEquals(ep, EnglishEditions.playback(ep))
                    assertFalse(EnglishEditions.sharesTimeline(ep))
                }
            }
            assertNull(EnglishEditions.playback(EnglishEpisode(ani, mal, size + 1)))
        }
        assertEquals(listOf("Part 1 · Death", "Part 2 · Rebirth"),
            list(31, 31, 1).first().episodeList.map { it.episode })
        assertEquals(listOf("Ep 1–2", "Ep 3–4"),
            list(9055, 9055, 4).last().episodeList.map { it.episode })
        assertEquals(1, list(2182, 2182, 9).first().episodeList.size)
        assertEquals(1, list(101231, 37396, 3).last().episodeList.size)
        assertEquals(1560532, id(182158, 59957, 1, 4))
        assertEquals(1402977, id(182158, 59957, 4, 4))
        assertEquals("Ep 0–1", list(21126, 30485, 13).first().episodeList.first().episode)
        assertFalse(EnglishEditions.sharesTimeline(EnglishEpisode(21126, 30485, 1)))
        assertTrue(EnglishEditions.sharesTimeline(EnglishEpisode(21126, 30485, 2)))
        val special = EnglishEpisode(185992, 61271, 1)
        assertEquals(EnglishEpisode(174654, 58082, 13), EnglishEditions.playback(special))
        assertFalse(EnglishEditions.sharesTimeline(special))
        assertNull(EnglishEditions.playback(EnglishEpisode(174654, 58082, 13)))
        assertEquals(12, EnglishEditions.streamCount(174654, 58082, 24))
    }

    @Test fun aMissingSecondaryIdNeedsIndependentEpisodeEvidenceAndCannotHideAConflict() {
        val ep = EnglishEpisode(20826, 26123, 1)
        val boot = JsonParser.parseString("""{"episode":1,"core":{"anilistId":20826,"malId":null},
            "packages":{"anilistId":20826,"episodes":{"1":{"key":"a20826e1","sub":true}}}}""").asJsonObject
        assertFalse(EnglishRouteCheck.valid(boot, ep, true))
        assertTrue(EnglishRouteCheck.valid(boot, ep, true, editions))
        assertFalse(EnglishRouteCheck.valid(boot, ep.copy(malId = 1), true, editions))
        assertFalse(EnglishRouteCheck.valid(boot, ep.copy(number = 11), true, editions))
        boot.getAsJsonObject("core").addProperty("malId", 1)
        assertFalse(EnglishRouteCheck.valid(boot, ep, true, editions))
        boot.getAsJsonObject("core").add("malId", com.google.gson.JsonNull.INSTANCE)
        boot.getAsJsonObject("packages").getAsJsonObject("episodes").getAsJsonObject("1").remove("key")
        assertFalse(EnglishRouteCheck.valid(boot, ep, true, editions))
    }

    @Test fun packedFilesNeverUseOneHalfAsTheFullEpisodeTimeline() {
        val short = EnglishEpisode(2206, 2206, 1, server = 2)
        assertEquals(EnglishEpisode(652, 652, 10, server = 2), EnglishEditions.playback(short))
        assertNull(EnglishEditions.playback(short.copy(number = 2)))
        assertNull(EnglishEditions.playback(EnglishEpisode(652, 652, 10)))
        assertTrue(EnglishEditions.acceptsCut(short, 818_000L))
        for (ani in listOf(248, 470, 652, 655, 2131)) {
            val episode = EnglishEpisode(ani, ani, 1)
            assertFalse(EnglishEditions.sharesTimeline(episode))
            assertFalse(EnglishEditions.acceptsCut(episode, 720_000L))
            assertTrue(EnglishEditions.acceptsCut(episode, 1_426_000L))
            assertFalse(EnglishProvider.canUseMalRoute(episode))
            assertFalse(editions.indexed(episode))
        }
        val first = EnglishEpisode(146921, 51473, 1)
        val second = first.copy(number = 2)
        assertTrue(EnglishEditions.splitMovie(first))
        assertEquals(2, EnglishEditions.streamCount(146921, 51473, 1))
        assertTrue(EnglishEditions.acceptsCut(first, 1_146_488L))
        assertTrue(EnglishEditions.acceptsCut(second, 1_567_245L))
        assertFalse(EnglishEditions.acceptsCut(second, 1_146_488L))
        assertFalse(EnglishEditions.acceptsCut(first, 2_530_000L))
    }

    @Test fun episodeZeroIsNotTheFirstNumberedEpisode() {
        for ((ani, mal, size) in listOf(Triple(9656, 9656, 12), Triple(146065, 51179, 12),
            Triple(134623, 49040, 24), Triple(177697, 58883, 17), Triple(21452, 32032, 12),
            Triple(173335, 57820, 12), Triple(195153, 61917, 12),
            Triple(20657, 23277, 12), Triple(21180, 30727, 11), Triple(3077, 3077, 103))) {
            assertEquals(size, EnglishEditions.streamCount(ani, mal, size + 1))
            assertEquals(size + 1, EnglishEditions.streamCount(ani, mal + 1, size + 1))
            assertNull(EnglishEditions.playback(EnglishEpisode(ani, mal, 0)))
            assertNull(EnglishEditions.playback(EnglishEpisode(ani, mal, size + 1)))
        }
        assertEquals(64124, id(9656, 9656, 1, 12))
        assertEquals(1212095, id(146065, 51179, 1, 12))
        assertEquals(1347309, id(177697, 58883, 1, 17))
        assertEquals(1476776, id(173335, 57820, 1, 12))
        assertEquals(1562531, id(195153, 61917, 1, 12))
        assertEquals(1562539, id(195153, 61917, 9, 12))
        assertEquals(1570228, id(195153, 61917, 12, 12))
        assertEquals(453607, id(20657, 23277, 1, 12))
        assertEquals(699532, id(21180, 30727, 1, 11))
        assertEquals(153536, id(3077, 3077, 1, 103))
        assertEquals(884415, id(3077, 3077, 103, 103))
        assertEquals(117215, id(10087, 10087, 13, 13))
        assertEquals(117216, id(11741, 11741, 1, 12))
        assertEquals(62098, id(10020, 10020, 1, 4))
        assertEquals(53829, id(9734, 9734, 1, 1))
        assertEquals(334342, id(12069, 12069, 1, 1))
        assertEquals(1688128, id(203490, 63061, 13, 24))
        assertEquals(1688139, id(203490, 63061, 24, 24))
    }

    private fun tvLines(ani: Int, mal: Int, count: Int) = EnglishSource.detail(JsonParser.parseString(
        """{"id":$ani,"idMal":$mal,"format":"TV","status":"FINISHED","episodes":$count,"title":{"english":"TV"}}"""
    ).asJsonObject, "en:$ani:$mal").playLists

    @Test fun pairedShortsRemainOnTheirOwnPlaylistEvenAfterAResumeOrAutomaticFallback() {
        for ((ani, mal, pairs) in listOf(Triple(750, 750, 6), Triple(127149, 44248, 2), Triple(18661, 18661, 1))) {
            val lines = tvLines(ani, mal, pairs * 2)
            assertEquals(pairs * 2, lines.first().episodeList.size)
            assertEquals(pairs, lines.last().episodeList.size)
            for (n in 1..pairs) {
                val joined = lines.last().episodeList[n - 1]
                val ep = requireNotNull(EnglishStream.decode(joined.episodeId))
                assertEquals("Ep ${n * 2 - 1}–${n * 2}", joined.episode)
                assertEquals(ep, EnglishEditions.playback(ep))
                assertTrue(PlaybackSourceFallbackPolicy.candidates(lines, 1, joined).isEmpty())
                assertNull(PlaybackSourceFallbackPolicy.subtitleSelection(lines, ep, 0))
                assertNull(ep.copy(server = 1).subtitleOn(2))
                assertEquals(n - 1, PlaybackSourceFallbackPolicy.subtitleSelection(lines, ep)?.episodeIndex)
                assertTrue(EnglishEditions.acceptsCut(ep, 1_443_000L))
                assertFalse(EnglishEditions.acceptsCut(ep, 720_000L))
                assertFalse(EnglishEditions.sharesTimeline(ep))
                assertTrue(EnglishEditions.canRequestSegments(ep))
                assertFalse(EnglishProvider.canUseMalRoute(ep))
            }
            assertNull(EnglishEditions.playback(EnglishEpisode(ani, mal, pairs + 1, server = 2)))
        }
    }

    @Test fun rejectTruncatedOrUnrelatedCutsEvenIfTheCatalogueIdsMatch() {
        for ((ani, good, bad) in listOf(Triple(268, 1770L, 1520L), Triple(11341, 1421L, 1216L), Triple(13411, 706L, 1303L))) {
            val ep = EnglishEpisode(ani, ani, 1, server = 2)
            assertTrue(EnglishEditions.acceptsCut(ep, good * 1_000))
            assertFalse(EnglishEditions.acceptsCut(ep, bad * 1_000))
        }
        assertFalse(EnglishEditions.canRequestSegments(EnglishEpisode(20562, 973, 17)))
        assertTrue(EnglishEditions.canRequestSegments(EnglishEpisode(20562, 973, 18)))
        assertFalse(EnglishEditions.canRequestSegments(EnglishEpisode(124132, 42894, 1)))
        assertTrue(EnglishEditions.canRequestSegments(EnglishEpisode(146921, 51473, 2)))
    }

    @Test fun twoSeparateNatsumeStoriesNeverInheritTheWholeMovieOrAnAbsentBackup() {
        val detail = EnglishSource.detail(JsonParser.parseString(
            """{"id":124132,"idMal":42894,"format":"MOVIE","status":"FINISHED","episodes":1,"title":{"english":"Natsume"}}"""
        ).asJsonObject, "en:124132:42894")
        val lines = detail.playLists
        assertEquals(listOf("Part 1", "Part 2"), lines.first().episodeList.map { it.episode })
        assertEquals(listOf("Part 1"), lines.last().episodeList.map { it.episode })
        val last = lines.first().episodeList.last()
        assertTrue(PlaybackSourceFallbackPolicy.candidates(lines, 0, last).isEmpty())
        val second = requireNotNull(EnglishStream.decode(last.episodeId))
        assertEquals(second, EnglishEditions.playback(second))
        assertNull(EnglishEditions.playback(second.copy(server = 2)))
        assertFalse(EnglishEditions.sharesTimeline(second))
        assertFalse(EnglishEditions.acceptsCut(second, 3_093_430L))
        assertTrue(EnglishEditions.acceptsCut(second, 1_427_000L))
        assertEquals(1, EnglishEditions.streamCount(124132, 1234, 1))
    }

    @Test fun diesIraeHasElevenRegularStreamsAfterTheSeparatePrologue() {
        val lines = tvLines(21555, 32271, 12)
        assertTrue(lines.isNotEmpty())
        for (line in lines) assertEquals((1..11).map { "Ep $it" }, line.episodeList.map { it.episode })
        assertNull(EnglishEditions.playback(EnglishEpisode(21555, 32271, 12)))
    }

    @Test fun aPrologueOnTheBackupOnlyNeverReplacesTheRegularPremiere() {
        val lines = tvLines(97767, 34281, 13)
        val main = lines.first().episodeList
        val backup = lines.last().episodeList
        assertEquals((1..12).map { "Ep $it" }, main.map { it.episode })
        assertEquals((0..12).map { "Ep $it" }, backup.map { it.episode })
        val pilot = requireNotNull(EnglishStream.decode(backup[0].episodeId))
        assertNull(pilot.subtitleOn(1))
        assertEquals(786872, editions.catalogueEpisodeId(pilot, 13))
        assertTrue(PlaybackSourceFallbackPolicy.candidates(lines, 1, backup[0]).isEmpty())
        assertNull(PlaybackSourceFallbackPolicy.subtitleSelection(lines, pilot, 0))
        for (n in 1..12) {
            val one = EnglishEpisode(97767, 34281, n)
            val two = EnglishEpisode(97767, 34281, n + 1, server = 2)
            assertEquals(one.id, main[n - 1].episodeId)
            assertEquals(two.id, backup[n].episodeId)
            assertEquals(two, one.subtitleOn(2))
            assertEquals(one, two.subtitleOn(1))
            assertEquals(n, PlaybackSourceFallbackPolicy.candidates(lines, 0, main[n - 1]).single().episodeIndex)
            assertEquals(n - 1, PlaybackSourceFallbackPolicy.candidates(lines, 1, backup[n]).single().episodeIndex)
            assertEquals(n, PlaybackSourceFallbackPolicy.subtitleSelection(lines, one.copy(dub = true), 1)?.episodeIndex)
            assertEquals(n - 1, PlaybackSourceFallbackPolicy.subtitleSelection(lines, two, 0)?.episodeIndex)
            assertEquals(editions.catalogueEpisodeId(one, 13), editions.catalogueEpisodeId(two, 13))
            assertFalse(EnglishProvider.canUseMalRoute(one))
            assertFalse(EnglishEditions.sharesTimeline(two))
            assertTrue(EnglishEditions.canRequestSegments(one))
            assertTrue(EnglishEditions.canRequestSegments(two))
        }
        assertNull(EnglishEditions.playback(EnglishEpisode(97767, 34281, 13)))
        assertNull(EnglishEditions.playback(EnglishEpisode(97767, 34282, 1)))
        assertNull(EnglishEditions.playback(EnglishEpisode(97767, 34281, 14, server = 2)))
        assertEquals(786873, id(97767, 34281, 1, 13))
        assertEquals(789525, id(97767, 34281, 12, 13))
    }

    @Test fun theSubtitleEditionDecidesTheFirstAndLastPlayableEpisodes() {
        for ((ani, mal, listed) in listOf(Triple(21221, 30911, 13), Triple(68, 68, 23), Triple(20562, 973, 24))) {
            val playable = when (ani) { 68 -> 24; 20562 -> 26; else -> 12 }
            for (line in tvLines(ani, mal, listed)) {
                assertEquals((1..playable).map { "Ep $it" }, line.episodeList.map { it.episode })
                val last = requireNotNull(EnglishStream.decode(line.episodeList.last().episodeId))
                assertEquals(last, EnglishEditions.playback(last))
                assertNull(EnglishEditions.playback(last.copy(number = playable + 1)))
                assertFalse(EnglishProvider.canUseMalRoute(last))
            }
        }
        assertEquals(640807, id(21221, 30911, 1, 12))
        assertEquals(645505, id(21221, 30911, 12, 12))
        assertNull(id(21221, 30911, 13, 13))
        assertTrue(EnglishEditions.sharesTimeline(EnglishEpisode(20562, 973, 16)))
        assertFalse(EnglishEditions.sharesTimeline(EnglishEpisode(20562, 973, 17)))
        assertFalse(EnglishEditions.sharesTimeline(EnglishEpisode(68, 68, 15)))
    }

    @Test fun zeroAndFractionalEpisodesHaveDistinctLabelsOnBothLines() {
        assertTrue(editions.matches("葬送的芙莉蓮").containsAll(listOf(154587 to 52991, 170068 to 56885)))
        assertEquals(editions.matches("葬送的芙莉蓮"), editions.matches("葬送的芙莉莲"))
        assertTrue(editions.matches("輕音少女 第二季").containsAll(listOf(7791 to 7791, 9734 to 9734, 9203 to 9203)))
        fun lists(ani: Int, mal: Int, count: Int) = EnglishSource.detail(JsonParser.parseString(
            """{"id":$ani,"idMal":$mal,"format":"ONA","status":"FINISHED","episodes":$count,"title":{"english":"Shorts"}}"""
        ).asJsonObject, "en:$ani:$mal").playLists.also { assertTrue(it.size >= 2) }
        for ((ani, mal, size) in listOf(Triple(10464, 10464, 10), Triple(5042, 5042, 12))) {
            for (line in lists(ani, mal, size)) {
                assertEquals((0 until size).map { "Ep $it" }, line.episodeList.map { it.episode })
                val first = requireNotNull(EnglishStream.decode(line.episodeList.first().episodeId))
                assertEquals(1, first.number)
                assertFalse(EnglishEditions.sharesTimeline(first))
                assertFalse(EnglishProvider.canUseMalRoute(first))
            }
        }
        assertFalse(EnglishEditions.sharesTimeline(EnglishEpisode(918, 918, 1)))
        assertTrue(EnglishEditions.sharesTimeline(EnglishEpisode(918, 918, 2)))
        for (line in lists(170068, 56885, 12)) {
            assertEquals(listOf("Ep 4", "Special 4.5", "Ep 5"), line.episodeList.subList(3, 6).map { it.episode })
            assertEquals("Ep 11", line.episodeList.last().episode)
        }
        val special = EnglishEpisode(170068, 56885, 5)
        assertFalse(EnglishEditions.sharesTimeline(special))
        assertTrue(EnglishEditions.acceptsCut(special, 100_080L))
        assertFalse(EnglishEditions.acceptsCut(special, 1_420_000L))
        assertNull(EnglishEditions.playback(special.copy(number = 13)))
        assertEquals(1269719, id(170068, 56885, 5, 12))
        assertEquals(1275532, id(170068, 56885, 6, 12))
    }

    @Test fun rejectIncompatibleRuntimesEvenWhenTheMovieIdIsIdentical() {
        for ((ep, expected, other) in listOf(
            Triple(EnglishEpisode(31, 31, 1), 4_159_945L, 1_620_000L),
            Triple(EnglishEpisode(31, 31, 2), 1_620_000L, 4_159_945L),
            Triple(EnglishEpisode(182158, 59957, 2), 1_049_000L, 1_396_400L),
            Triple(EnglishEpisode(182158, 59957, 4), 1_392_400L, 4_955_000L),
            Triple(EnglishEpisode(20978, 23293, 1), 1_584_732L, 3_155_000L),
            Triple(EnglishEpisode(21126, 30485, 1), 2_840_092L, 1_420_000L),
            Triple(EnglishEpisode(98576, 35315, 1), 2_958_000L, 1_480_000L),
            Triple(EnglishEpisode(9055, 9055, 2), 1_921_000L, 960_000L)
        )) {
            assertTrue(EnglishEditions.acceptsCut(ep, expected))
            assertFalse(EnglishEditions.acceptsCut(ep, other))
            assertFalse(EnglishEditions.acceptsCut(ep, null))
            assertFalse(EnglishEditions.sharesTimeline(ep))
            assertNull(EnglishEditions.playbackError(ep.id, true, expected))
            assertNotNull(EnglishEditions.playbackError(ep.id, true, other))
            assertNotNull(EnglishEditions.playbackError(ep.id, false, expected))
        }
        assertTrue(EnglishEditions.acceptsCut(EnglishEpisode(113415, 40748, 19), null))
    }

    @Test fun subtitleBackupCannotUseSignsOnlyOrAnEmptyTrack() {
        val track = """#EXTM3U
            |#EXT-X-MEDIA:TYPE=SUBTITLES,LANGUAGE="en",NAME="English",URI="captions.m3u8"
        """.trimMargin()
        assertTrue(EnglishProvider.hasEnglishSubtitles(track))
        assertFalse(EnglishProvider.hasEnglishSubtitles(track.replace("English", "English Signs Only")))
        assertFalse(EnglishProvider.hasEnglishSubtitles(track.substringBefore(",URI")))
    }

    @Test fun legacyOverridesDoNotRewriteNewMappings() {
        val fixes = EnglishCatalog.read("""{"2441":{"aniId":940,"malId":940},
            "3452":{"aniId":15061,"malId":15061},"3600":{"aniId":9213,"malId":9213}}""".reader())
        assertEquals(2132, fixes.lookup("2441")?.aniId)
        assertEquals(21307, fixes.lookup("3452")?.aniId)
        assertEquals(10918, fixes.lookup("3600")?.aniId)
        assertNull(fixes.matched(15061, 15061))
        val cat = EnglishCatalog.read("""{"2254":{"aniId":15963,"malId":15963,"year":2013},
            "4050":{"aniId":178754,"malId":59177},"gg:GV24951":{"aniId":209018,"malId":22839}}""".reader())
        assertEquals(10464, cat.lookup("2254")?.aniId)
        assertEquals(179999, cat.lookup("4050")?.aniId)
        assertEquals(20831, cat.lookup("gg:GV24951")?.aniId)
        assertNull(cat.matched(15963, 15963))
        assertEquals(123, EnglishCatalog.read("""{"2254":{"aniId":123,"malId":456}}""".reader()).lookup("2254")?.aniId)
    }

}
