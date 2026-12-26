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
        editions.commentId(EnglishEpisode(ani, mal, n), count)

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

    @Test fun collectionsResolveToTheCorrectPartAndComments() {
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
        assertEquals(1178723, editions.commentId(saved, 1))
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
        assertEquals(60, count(144676, 12, 60))
        assertEquals(672225, id(21804, 33255, 24, 24))
        assertNull(EnglishEditions.playback(EnglishEpisode(21804, 33255, 25)))
        assertEquals(4, editions.matches("银魂 第四季").size)
        assertEquals(751749, id(99714, 35843, 1, 13))
        assertEquals(3, editions.matches("城市猎人").size)
        assertEquals(199109, id(15489, 15489, 1, 73))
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

    @Test fun subtitleBackupCannotUseSignsOnlyOrAnEmptyTrack() {
        val track = """#EXTM3U
            |#EXT-X-MEDIA:TYPE=SUBTITLES,LANGUAGE="en",NAME="English",URI="captions.m3u8"
        """.trimMargin()
        assertTrue(EnglishProvider.hasEnglishSubtitles(track))
        assertFalse(EnglishProvider.hasEnglishSubtitles(track.replace("English", "English Signs Only")))
        assertFalse(EnglishProvider.hasEnglishSubtitles(track.substringBefore(",URI")))
    }

    @Test fun legacyOverridesDoNotRewriteNewMappings() {
        val cat = EnglishCatalog.read("""{"2254":{"aniId":15963,"malId":15963,"year":2013},
            "4050":{"aniId":178754,"malId":59177},"gg:GV24951":{"aniId":209018,"malId":22839}}""".reader())
        assertEquals(10464, cat.lookup("2254")?.aniId)
        assertEquals(179999, cat.lookup("4050")?.aniId)
        assertEquals(20831, cat.lookup("gg:GV24951")?.aniId)
        assertNull(cat.matched(15963, 15963))
        assertEquals(123, EnglishCatalog.read("""{"2254":{"aniId":123,"malId":456}}""".reader()).lookup("2254")?.aniId)
    }

    @Test fun commentsUseBothPoolsButDropOnlyNearbyMirrors() {
        val first = EnglishDanmaku.parse(JsonParser.parseString("""{"status":"READY","items":[
          {"playTime":900,"location":"NORMAL","text":"Hi","color":1},
          {"playTime":-1,"location":"NORMAL","text":"invalid"}]}""").asJsonObject)!!
        val other = listOf(first.single().copy(ms = 1400), first.single().copy(ms = 1401), first.single().copy(ms = 0))
        assertEquals(listOf(0L,900L,1401L), EnglishDanmaku.merge(first, other).map { it.ms })
        assertEquals(other.sortedBy { it.ms }, EnglishDanmaku.merge(emptyList(), other))
    }
}
