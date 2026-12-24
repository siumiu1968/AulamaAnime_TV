package com.jing.sakura.player

import com.jing.sakura.data.EnglishCatalog
import com.google.gson.JsonParser
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.englishLabel
import com.jing.sakura.repo.EnglishProvider
import org.junit.Assert.*
import org.junit.Test

class EnglishStreamTest {
    private val media = """{
      "id":154587,"idMal":52991,"type":"ANIME","status":"RELEASING","format":"TV",
      "title":{"english":"Frieren","romaji":"Sousou no Frieren"},
      "description":"<i>A mage</i> returns.","episodes":28,"nextAiringEpisode":{"episode":4}
    }"""

    @Test fun languageSwitchSelectsExactlyOneCatalog() {
        TvLanguage.entries.forEach {
            val expected = if (it == TvLanguage.English) EnglishSource.ID else CycaniSource.SOURCE_ID
            assertEquals(expected, WebPageRepository.sourceFor(it))
        }
        assertEquals(EnglishSource.ID, WebPageRepository.sourceFor(TvLanguage.fromSystemLanguageTag("en-GB")))
    }

    @Test fun onlyAnExactSeasonCanReplaceEnglishArtwork() {
        val poster = "https://img1.cycapp.org/pic/cover/l/13/c5/400602_ZI8Y9.jpg"
        val index = EnglishCatalog.read("""{
            "3388":{"aniId":154587,"malId":52991,"year":2023,"poster":"$poster"},
            "gg:1":{"aniId":154587,"malId":52991,"year":2023,"poster":"https://invalid.example/cover"},
            "2":{"aniId":3,"malId":4,"poster":"https://invalid.example/cover"}
        }""".reader())
        val item = JsonParser.parseString("""{"coverImage":{"large":"small","extraLarge":"full"}}""").asJsonObject
        assertEquals(poster, EnglishSource.coverUrl(item, index.matched(154587,52991,"2023")?.poster))
        assertEquals("full", EnglishSource.coverUrl(item, index.matched(154587,52991,"2024")?.poster))
        assertEquals("full", EnglishSource.coverUrl(item, index.matched(154587,1)?.poster))
        assertEquals("full", EnglishSource.coverUrl(item, index.matched(3,4)?.poster))
        item.getAsJsonObject("coverImage").remove("extraLarge")
        assertEquals("small", EnglishSource.coverUrl(item, null))
    }

    @Test fun usesTheProvidersExactTitleIncludingPunctuationAndSeason() {
        val entry = JsonParser.parseString(media).asJsonObject
        val names = entry.getAsJsonObject("title")
        val official = "Frieren: Beyond Journey’s End – Season 2"
        names.addProperty("english", official)
        val show = EnglishSource.detail(entry, "en:154587:52991")
        assertEquals(official, show.animeName)
        assertEquals(official, EnglishCatalog.empty.display("", title = show.animeName).title)
        names.remove("english")
        assertEquals("Sousou no Frieren", EnglishSource.card(entry)?.title)
    }

    @Test fun usesEnglishEpisodeCountWithoutChinesePlaylists() {
        val entry = JsonParser.parseString(media).asJsonObject
        val result = EnglishSource.detail(entry, "en:154587:52991")
        assertEquals("Frieren", result.animeName)
        assertEquals("A mage returns.", result.description)
        assertEquals(listOf("English subs", "English dub"), result.playLists.map { it.name })
        val line = result.playLists.first()
        val dub = requireNotNull(EnglishStream.decode(result.playLists.last().episodeList.first().episodeId))
        assertTrue(dub.dub)
        assertEquals("https://api.aniflow.cc/meu8/mal/52991/1/dub?server=yuri", dub.manifest("yuri"))
        assertEquals("English subs", line.name)
        assertEquals(listOf("Ep 1", "Ep 2", "Ep 3"), line.episodeList.map { it.episode })
        assertTrue(line.episodeList.all { EnglishStream.decode(it.episodeId)?.showId == result.animeId })
        entry.addProperty("status", "FINISHED")
        assertEquals(28, EnglishSource.released(entry))
        entry.addProperty("isAdult", true)
        assertNull(EnglishSource.card(entry))
    }

    @Test(expected = java.io.IOException::class)
    fun rejectsDifferentSeasonEvenIfTitleMatches() {
        EnglishSource.detail(JsonParser.parseString(media).asJsonObject, "en:154587:52992")
    }

    @Test fun rejectsUnpairedAndUnreleasedShows() {
        val entry = JsonParser.parseString(media).asJsonObject
        entry.remove("nextAiringEpisode")
        assertEquals(0, EnglishSource.released(entry))
        entry.remove("idMal")
        assertNull(EnglishSource.card(entry))
        assertNull(EnglishSource.pair("cw:52991"))
    }

    @Test fun requiresBothSourceIdsAndNeverAcceptsUrlsAsIds() {
        val episode = requireNotNull(EnglishStream.decode("en1:154587:52991:2"))
        assertEquals("https://api.aniflow.cc/meu8/mal/52991/2/sub?server=yuri", episode.manifest("yuri"))
        assertEquals("https://vipstreams.pk/api/anime/hls?id=154587&ep=2&type=sub", episode.captions)
        for (id in listOf("en1:1:2:0", "en1:3:4:1?url=http", "en1:0:4:1", "en1:1:2:99999", "ep-2")) {
            assertNull(EnglishStream.decode(id))
        }
    }

    @Test fun dubRequiresAnExplicitEnglishAudioTrack() {
        val manifest = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"track\",LANGUAGE=\"eng\",DEFAULT=YES"
        assertTrue(EnglishProvider.hasEnglishAudio(manifest))
        assertFalse(EnglishProvider.hasEnglishAudio(manifest.replace("eng", "jpn")))
        assertFalse(EnglishProvider.hasEnglishAudio(manifest.replace("AUDIO", "SUBTITLES")))
        assertFalse(EnglishProvider.hasEnglishAudio("not a playlist"))
    }

    @Test fun englishSkipTimesUseOnlyValidRangesFromTheEpisode() {
        val source = JsonParser.parseString("""{"intro":{"start":0,"end":89.5},"outro":{"start":81,"end":32}}""").asJsonObject
        assertEquals(89500L, EnglishProvider.segments(source)?.introEndMs)
        assertNull(EnglishProvider.segments(source)?.outroStartMs)
        source.remove("intro")
        assertNull(EnglishProvider.segments(source))
    }

    @Test fun selectsOnlyEnglishSubtitlesFromTheExpectedService() {
        fun captions(json: String) = EnglishProvider.captions(JsonParser.parseString(json).asJsonObject)
        val file = "https://vipstreams.pk/api/media?test=1"
        val response = """{"language":"sub","tracks":[
          {"label":"Spanish","kind":"captions","file":"https://vipstreams.pk/api/media?wrong"},
          {"label":"English","kind":"captions","file":"$file"}]}"""
        assertEquals(file, captions(response))
        assertNull(captions(response.replace("English", "Japanese")))
        assertNull(captions(response.replace("vipstreams.pk", "vipstreams.pk.invalid")))
        assertNull(captions(response.replace("https:", "http:")))
        assertNull(captions(response.replace("sub", "dub")))
        assertNull(captions("""{"language":"sub","tracks":[null,{},1]}"""))
    }

    @Test fun missingTranslationsDoNotLeakChineseOrEnablePlaybackByTitle() {
        val catalog = EnglishCatalog.read("""{
          "cw:1":{"original":"甲","year":2023,"title":"First","malId":1,"aniId":2},
          "cw:2":{"original":"甲","year":2024,"title":"Second","summary":"A sequel."}
        }""".reader())
        val known = catalog.display("cw:1", "2023", "甲", "故事")
        assertEquals("First", known.title)
        assertEquals("No English synopsis available.", known.summary)
        assertEquals("Title unavailable", catalog.display("new", title = "甲").title)
        assertEquals("Title unavailable", catalog.display("cw:1", "2024", "甲").title)
        val alternative = catalog.display("new", "2023", "甲")
        assertEquals("First", alternative.title)
        assertNull(alternative.malId)
        assertEquals("A sequel.", catalog.display("cw:2").summary)
        assertEquals("A new story.", catalog.display("new", summary = "A new story.").summary)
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
