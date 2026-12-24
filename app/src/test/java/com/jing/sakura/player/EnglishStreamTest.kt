package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.data.EnglishCatalog
import com.jing.sakura.data.EnglishEntry
import com.jing.sakura.compose.common.englishLabel
import org.junit.Assert.*
import org.junit.Test

class EnglishStreamTest {
    private val series = EnglishEntry(malId = 52991, aniId = 154587, episodes = 28)
    private fun playlist(vararg labels: String) = AnimePlayList("CYC", labels.mapIndexed { i, name ->
        AnimePlayListEpisode(name, "ep-$i")
    })

    @Test fun matchesOnlyRegularEpisodesAndPreservesOriginalIds() {
        val list = playlist("第02集", "SP 01", "第1話", "第1.5集")
        val stream = requireNotNull(EnglishStream.match(series, listOf(list)))
        assertEquals(listOf("ep-2", "ep-0"), stream.line.episodeList.map { it.episodeId })
        assertEquals("https://megaplay.buzz/stream/mal/52991/2/sub", stream.url(list.episodeList.first()))
        assertNull(stream.url(list.episodeList[1]))
        assertNull(stream.url(AnimePlayListEpisode("3", "fake")))
    }

    @Test fun rejectsAmbiguityAndUntrustedNumbers() {
        for (list in listOf(playlist("第0集"), playlist("1", "Ep 1"), playlist("13", "14"),
            playlist("1", "3"), playlist("第1集 OVA"), playlist("1?test"), playlist("Part 2"))) {
            assertNull(EnglishStream.match(series, listOf(list)))
        }
        assertNull(EnglishStream.match(series.copy(episodes = 1), listOf(playlist("1", "2"))))
        assertNull(EnglishStream.match(EnglishEntry(title = "Same name"), listOf(playlist("1"))))
        assertNull(EnglishStream.match(null, listOf(playlist("1"))))
    }

    @Test fun fallsBackToAnilistOnlyWithAnExplicitId() {
        val list = playlist("Episode 01")
        val stream = requireNotNull(EnglishStream.match(EnglishEntry(aniId = 154587), listOf(list)))
        assertEquals("https://megaplay.buzz/stream/ani/154587/1/sub", stream.url(list.episodeList.single()))
    }

    @Test fun lookupUsesStableIdsAndRejectsYearMismatch() {
        val catalog = EnglishCatalog.read("""{
            "cw:1":{"original":"葬送的芙莉蓮","title":"Frieren: Beyond Journey’s End",
                    "alias":"Sousou no Frieren","year":2023,"summary":"A mage sets out."},
            "gg:2":{"original":"甲","title":"The Guardian"},
            "3":{"original":"乙","title":"The Guardian"}
        }""".reader())
        assertEquals("葬送的芙莉蓮", catalog.searchName("frieren beyond journey's end"))
        assertEquals("葬送的芙莉蓮", catalog.searchName("Sousou no Frieren"))
        assertEquals("葬送的芙莉蓮", catalog.searchName("Frieren"))
        assertEquals("The Guardian", catalog.searchName("The Guardian"))
        assertEquals("Unknown", catalog.searchName("Unknown"))
        assertEquals("A mage sets out.", catalog.lookup("cw:1", "2023")?.summary)
        assertNull(catalog.lookup("cw:1", "2026"))
        assertNull(catalog.lookup("1"))
    }

    @Test fun convertsCatalogTagsButKeepsUnrecognizedNames() {
        assertEquals("Japan, Fantasy, Manga, Feel-good", englishLabel("日本、奇幻、漫畫改、治癒"))
        assertEquals("Wed 24:30", englishLabel("週三24:30後"))
        assertEquals("Original title", englishLabel("Original title"))
        assertEquals("未譯片名", englishLabel("未譯片名"))
    }
}
