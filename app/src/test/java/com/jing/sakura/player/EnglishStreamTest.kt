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
        assertEquals(listOf("English Sub", "English Sub (Backup)"), result.playLists.map { it.name })
        val line = result.playLists.first()
        val sub2 = requireNotNull(EnglishStream.decode(result.playLists[1].episodeList.first().episodeId))
        assertFalse(sub2.dub)
        assertEquals(2, sub2.server)
        assertTrue(result.playLists.flatMap { it.episodeList }.all { EnglishStream.decode(it.episodeId)?.dub == false })
        assertEquals("English Sub", line.name)
        assertEquals(listOf("Ep 1", "Ep 2", "Ep 3"), line.episodeList.map { it.episode })
        assertTrue(line.episodeList.all { EnglishStream.decode(it.episodeId)?.showId == result.animeId })
        entry.addProperty("status", "FINISHED")
        assertEquals(28, EnglishSource.released(entry))
        assertEquals("28 eps", EnglishSource.card(entry)?.currentEpisode)
        entry.addProperty("format", "MOVIE")
        entry.addProperty("episodes", 1)
        assertEquals("Movie", EnglishSource.card(entry)?.currentEpisode)
        assertEquals(listOf("Movie"), EnglishSource.detail(entry, "en:154587:52991").playLists.first().episodeList.map { it.episode })
        entry.addProperty("isAdult", true)
        assertNull(EnglishSource.card(entry))
    }

    @Test(expected = java.io.IOException::class)
    fun rejectsDifferentSeasonEvenIfTitleMatches() {
        EnglishSource.detail(JsonParser.parseString(media).asJsonObject, "en:154587:52992")
    }

    @Test fun announcedSeasonIsReadableWithoutPromotingPlannedEpisodesToPlayableStreams() {
        val entry = JsonParser.parseString(media).asJsonObject
        entry.addProperty("status", "NOT_YET_RELEASED")
        val title = EnglishSource.detail(entry, "en:154587:52991")
        assertEquals("Frieren", title.animeName)
        assertEquals("A mage returns.", title.description)
        assertTrue(title.upcoming)
        assertTrue(title.playLists.isEmpty())
        assertNull(EnglishSource.card(entry))
        entry.addProperty("status", "RELEASING")
        entry.getAsJsonObject("nextAiringEpisode").addProperty("episode", 1)
        assertTrue(EnglishSource.detail(entry, title.animeId).upcoming)
        entry.getAsJsonObject("nextAiringEpisode").addProperty("episode", 2)
        val released = EnglishSource.detail(entry, title.animeId)
        assertFalse(released.upcoming)
        assertEquals(listOf("en1:154587:52991:1", "en2:154587:52991:1"),
            released.playLists.map { it.episodeList.single().episodeId })
    }

    @Test fun forthcomingDetailsStillRejectWrongSeasonsAndUnavailableTitles() {
        val entry = JsonParser.parseString(media).asJsonObject
        entry.addProperty("status", "NOT_YET_RELEASED")
        fun rejects(id: String = "en:154587:52991") {
            assertTrue(runCatching { EnglishSource.detail(entry, id) }.exceptionOrNull() is java.io.IOException)
        }
        rejects("en:154587:52992")
        rejects("en:154588:52991")
        entry.addProperty("isAdult", true)
        rejects()
        entry.addProperty("isAdult", false)
        entry.addProperty("status", "CANCELLED")
        rejects()
        entry.addProperty("status", "NOT_YET_RELEASED")
        entry.remove("idMal")
        rejects()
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
        assertEquals(1, episode.server)
        assertFalse(episode.dub)
        assertEquals("https://vipstreams.pk/api/anime/hls?id=154587&ep=2&type=sub", episode.hlsInfo())
        val backupSub = requireNotNull(EnglishStream.decode("en2:154587:52991:2"))
        assertEquals(2, backupSub.server)
        assertFalse(backupSub.dub)
        assertEquals("en2:154587:52991:2", backupSub.id)
        val backupDub = requireNotNull(EnglishStream.decode("en2d:154587:52991:2"))
        assertEquals(2, backupDub.server)
        assertTrue(backupDub.dub)
        assertEquals(backupSub.hlsInfo(), backupDub.hlsInfo())
        assertEquals(backupSub.settlarBootstrap(), backupDub.settlarBootstrap())
        assertEquals("en2d:154587:52991:2", backupDub.id)
        for (id in listOf("en1:1:2:0", "en3:1:2:1", "en1:3:4:1?url=http", "en1:0:4:1", "en1:1:2:99999", "ep-2")) {
            assertNull(EnglishStream.decode(id))
        }
    }

    @Test fun acceptsTimedWebVttAndRejectsEmptyOrUnavailableDialogue() {
        val timing = "00:00:01.120 --> 00:00:04.240 align:center"
        assertTrue(EnglishProvider.hasWebVttCues("\uFEFFWEBVTT\r\n\r\n1\r\n$timing\r\nWelcome!"))
        assertTrue(EnglishProvider.hasWebVttCues("WEBVTT\n\n00:01.120 --> 00:04.240\nHi"))
        assertFalse(EnglishProvider.hasWebVttCues("WEBVTT\n\n$timing\n\n"))
        assertFalse(EnglishProvider.hasWebVttCues("WEBVTT\n\nNOTE empty file"))
        assertFalse(EnglishProvider.hasWebVttCues("<html>Request failed</html>"))
    }

    @Test fun detectsEmbeddedEnglishSubtitlesAndIgnoresForcedTracks() {
        val manifest = """#EXTM3U
            |#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s1",NAME="English",LANGUAGE="eng",DEFAULT=YES,AUTOSELECT=YES,URI="https://media.settlar.io/v1/object/sub"
        """.trimMargin()
        assertTrue(EnglishProvider.hasEnglishSubtitles(manifest))
        assertFalse(EnglishProvider.hasEnglishSubtitles(manifest.replace("eng", "spa")))
        assertFalse(EnglishProvider.hasEnglishSubtitles(manifest.replace("DEFAULT=YES", "FORCED=YES")))
        assertFalse(EnglishProvider.hasEnglishSubtitles("not a playlist"))
        assertFalse(EnglishProvider.hasEnglishSubtitles(manifest.replace("English", "English (Signs/Songs)")))
        assertFalse(EnglishProvider.hasEnglishSubtitles(manifest.replace("English", "English [Forced]")))
        assertFalse(EnglishProvider.hasEnglishSubtitles(manifest.replace("URI=", "IGNORED=")))
        assertTrue(EnglishProvider.hasEnglishSubtitles(manifest.replace("eng", "en-US")))
    }

    @Test fun verifiesSettlarIdentityAndSelectsPlainDialogueSubtitles() {
        val boot = JsonParser.parseString("""{
          "availability":{"sub":true,"dub":false},
          "settlarSelection":"sel-token-123",
          "core":{"anilistId":"154587","malId":52991},
          "anipmPackages":{"episodes":{"1":{"sub":true,"dub":false}}}
        }""").asJsonObject
        assertEquals("sel-token-123", EnglishProvider.verifySettlarBootstrap(boot, 154587, 52991, 1))
        boot.getAsJsonObject("availability").addProperty("sub", false)
        assertNull(EnglishProvider.verifySettlarBootstrap(boot, 154587, 52991, 1))
        boot.getAsJsonObject("availability").addProperty("sub", true)
        assertNull(EnglishProvider.verifySettlarBootstrap(boot, 154587, 99999, 1))
        assertNull(EnglishProvider.verifySettlarBootstrap(boot, 99999, 52991, 1))

        val session = JsonParser.parseString("""{"subtitles":[
          {"url":"https://media.settlar.io/v1/object/ass","label":"English [keenoe]","srclang":"en","default":false,"pick":"ass"},
          {"url":"https://media.settlar.io/v1/object/plain","label":"English","srclang":"en","default":true,"pick":"plain"},
          {"url":"https://evil.example/sub.vtt","label":"English","srclang":"en","default":true,"pick":"plain"}
        ]}""").asJsonObject
        assertEquals("https://media.settlar.io/v1/object/plain", EnglishProvider.settlarCaptions(session))
    }

    @Test fun neverAddsAnUnrelatedSubtitleFileToAPotentiallyHardSubbedVideo() {
        val source = JsonParser.parseString("""{"language":"sub","tracks":[],
          "url":"https://vipstreams.pk/api/media?url=https%3A%2F%2Fa.example%2Fmaster.m3u8"}""").asJsonObject
        assertNull(EnglishProvider.subtitledStream(source))
        val url = "https://vipstreams.pk/api/media?url=https%3A%2F%2Fa.example%2F1.vtt"
        source.add("tracks", JsonParser.parseString("""[{"label":"English","kind":"captions","file":"$url"}]"""))
        assertEquals(url, EnglishProvider.subtitledStream(source)?.englishCaptions)
        source.addProperty("language", "dub")
        assertNull(EnglishProvider.subtitledStream(source))
    }

    @Test fun rejectPartialAndNonEnglishTracksEvenWhenLabelIsMisleading() {
        assertTrue(EnglishProvider.dialogueTrack("en-GB", "English (Full)", false))
        assertFalse(EnglishProvider.dialogueTrack("eng", "English (Signs Only)", false))
        assertFalse(EnglishProvider.dialogueTrack("en", "English (Signs & Songs)", false))
        assertFalse(EnglishProvider.dialogueTrack("en", "English (Dub CC)", false))
        assertFalse(EnglishProvider.dialogueTrack("en", "English", true))
        assertFalse(EnglishProvider.dialogueTrack("fr", "English", false))
        val session = JsonParser.parseString("""{"subtitles":[
          {"url":"https://media.settlar.io/v1/object/one","label":"English","srclang":"es","pick":"plain"},
          {"url":"https://media.settlar.io/v1/object/two","label":"English","srclang":"en","pick":"ass"}
        ]}""").asJsonObject
        assertNull(EnglishProvider.settlarCaptions(session))
    }

    @Test fun dialogueClearsTransportAndSkipRowsOnAllTvResolutions() {
        for (height in listOf(720, 1080, 2160)) {
            val resting = captionBottomInset(height, null)
            assertTrue(resting in (height * .07f).toInt()..(height * .08f).toInt())
            for (rowTop in listOf(height * 3 / 4, height * 2 / 3)) {
                assertTrue(height - captionBottomInset(height, rowTop) < rowTop)
            }
            assertEquals(resting, captionBottomInset(height, 0))
        }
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
        // Real-world labels: prefer .vtt dialogue tracks over .ass and Signs Only / Forced tracks.
        val vttDialogue = "https://vipstreams.pk/api/media?url=https%3A%2F%2Fsubs.example%2Feng.vtt&format=vtt"
        val assDialogue = "https://vipstreams.pk/api/media?url=https%3A%2F%2Fsubs.example%2Feng.ass&format=vtt"
        val vttForced = "https://vipstreams.pk/api/media?url=https%3A%2F%2Fsubs.example%2Fforced.vtt&format=vtt"
        val multi = """{"language":"sub","tracks":[
          {"label":"English (Full Subtitles / English / ASS)","kind":"captions","default":true,"file":"$assDialogue"},
          {"label":"English (Signs Only [TSPlease])","kind":"captions","file":"$vttForced"},
          {"label":"English (Dialogue & Signs [TSPlease])","kind":"captions","file":"$vttDialogue"}]}"""
        assertEquals(vttDialogue, captions(multi))
        assertNull(captions("""{"language":"sub","tracks":[{"label":"English (Forced)","kind":"captions","file":"$vttForced"}]}"""))
    }

    @Test fun extractsDirectHlsStreamAndHeadersFromVipstreamsProxy() {
        val raw = """{"url":"https://vipstreams.pk/api/media?url=https%3A%2F%2Ffetch1.nexabloom.top%2Fanime%2Fabc%2Fdef%2Fmaster.m3u8%3Ft%3Dsub&referer=https%3A%2F%2Fmegaplay.buzz%2F"}"""
        val stream = requireNotNull(EnglishProvider.directStream(JsonParser.parseString(raw).asJsonObject))
        assertEquals("https://fetch1.nexabloom.top/anime/abc/def/master.m3u8?t=sub", stream.url)
        assertEquals("https://megaplay.buzz/", stream.headers["Referer"])
        assertEquals("https://megaplay.buzz", stream.headers["Origin"])
        assertNull(EnglishProvider.directStream(JsonParser.parseString(raw.replace("vipstreams.pk", "evil.example")).asJsonObject))
        assertNull(EnglishProvider.directStream(JsonParser.parseString(raw.replace("fetch1.nexabloom.top", "127.0.0.1")).asJsonObject))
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
        assertEquals("she's \"ready\"", englishLabel("she\u2019s \u201cready\u201d"))
        assertEquals("Retry", englishLabel("重試"))
        assertEquals("未譯片名", englishLabel("未譯片名"))
    }
}
