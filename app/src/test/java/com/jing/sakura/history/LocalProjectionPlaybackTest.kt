package com.jing.sakura.history

import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.detail.detailPlayerArg
import com.jing.sakura.home.previewCandidates
import com.jing.sakura.home.previewEpisode
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.player.PlaybackSourceFallback
import com.jing.sakura.room.VideoHistoryEntity
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Test

class LocalProjectionPlaybackTest {
    private val english = VideoHistoryEntity("en1:200:300:13", "english", "Show", "en:200:300",
        "Ep 13", 250L, 80_000L, 125_000L, episodeIndex = 12)
    private fun encoded(data: String) = "cycapi:" + data.encodeUtf8().base64()
    private fun ggId(id: String, slot: Int) =
        encoded("""{"xp":"girigiri_cht","xa":"$id","xi":$slot}""")
    private val chinese = english.copy(animeId = "cycani:gg:gv765", sourceId = "cycani",
        episodeId = ggId("gg:GV765", 2), episodeIndex = 2, lastEpisodeName = "第03集")
    private val primary = AnimePlayList("cyc線路", (1..15).map { n ->
        AnimePlayListEpisode("第${n}集", encoded("""{"ws":"$n"}"""))
    })
    private val shifted = AnimePlayList("gg線路（繁中）", (0..15).map { slot ->
        val number = when {
            slot < 12 -> (slot + 1).toString()
            slot == 12 -> "12.5"
            else -> slot.toString()
        }
        AnimePlayListEpisode("第${number}集", ggId("77", slot))
    })
    private val detail = AnimeDetailPageData("77", "動畫", "", "", playLists = listOf(primary, shifted))
    private fun links(extra: String = "") = LocalEpisodeLinks(null) {
        """{"ok":true,"animeId":"77","provider":"girigiri_cht","episodeIndex":13$extra}"""
    }

    @Test fun shiftedEpisodeResumesOnlyOnItsVerifiedProviderEvenWhenThePreferredLineHasTheSameLabel() = runBlocking {
        val saved = links(""","pairedNumber":"13" """).project(english, "77")!!.displayed
        assertEquals("第13集", saved.lastEpisodeName)
        val result = previewEpisode(detail, null, saved, PlaybackLinePreference.CYC)!!
        assertTrue(result.pinned)
        assertEquals(1, result.playlistIndex)
        assertEquals(13, result.playIndex)
        assertEquals("第13集", result.episode.episode)
        assertEquals(80_000L, result.startPositionMs)
        assertEquals(listOf(result), previewCandidates(detail, result))
        assertEquals(result, previewEpisode(detail, null, saved, chosenLine = 0))
        val completed = previewEpisode(detail, null, saved.copy(lastPlayTime = saved.videoDuration))!!
        assertEquals("第14集", completed.episode.episode)
        assertEquals(0L, completed.startPositionMs)
    }

    @Test fun thePlayerBlocksTransfersAcrossThePinnedEpisodeInBothDirectionsOnly() = runBlocking {
        val saved = links(""","pairedNumber":13""").project(english, "77")!!.displayed
        val pick = previewEpisode(detail, null, saved)!!
        val arg = pick.detailPlayerArg(detail, "cycani", "", pick.playIndex)
        val cy = PlaybackSourceFallback(0, primary.name, 12)
        val gg = PlaybackSourceFallback(1, shifted.name, 13)
        assertFalse(arg.allowsLineTransfer(1, 13, cy))
        assertFalse(arg.allowsLineTransfer(0, 12, gg))
        assertTrue(arg.allowsLineTransfer(1, 14, cy.copy(episodeIndex = 13)))
        assertTrue(arg.allowsLineTransfer(1, 11, cy.copy(episodeIndex = 11)))
        assertFalse(pick.detailPlayerArg(detail, "cycani", "", 14).pinResumeLine)
        assertTrue(arg.copy(pinResumeLine = false).allowsLineTransfer(1, 13, cy))
    }

    @Test fun aMissingDuplicatedOrChangedProviderCannotFallBackToAnUnverifiedLabelMatch() = runBlocking {
        val saved = links(""","pairedNumber":13""").project(english, "77")!!.displayed
        assertNull(previewEpisode(detail.copy(playLists = listOf(primary)), null, saved))
        assertNull(previewEpisode(detail.copy(playLists = listOf(primary, shifted, shifted)), null, saved))
        assertNull(previewEpisode(detail, null, saved.copy(episodeIndex = 12)))
        assertNull(previewEpisode(detail, null, saved.copy(episodeId = "local-pair:girigiri_cht:12")))
        assertNull(previewEpisode(detail, null, saved.copy(lastEpisodeName = "第14集")))
        assertNull(previewEpisode(detail, null, saved.copy(lastEpisodeName = "第12.5集")))
        assertNull(previewEpisode(detail, null, saved.copy(episodeId = "local-pair:age:13")))
        assertNull(previewEpisode(detail, null, saved.copy(episodeId = "local-pair:en1:13")))
    }

    @Test fun anOlderServerCannotCertifyShiftedNumbersAndExplicitTimelineDenialsAlwaysWin() = runBlocking {
        assertNull(links().project(english, "77"))
        assertNull(links(""","pairedNumber":"12.5" """).project(english, "77"))
        assertNull(links(""","pairedNumber":13,"transferTime":false""").project(english, "77"))
        assertNull(links(""","pairedNumber":13,"pairedSection":"1234" """).project(english, "77"))
        val same = LocalEpisodeLinks(null) {
            """{"ok":true,"animeId":"77","provider":"cycani","episodeIndex":12}"""
        }.project(english, "77")!!.displayed
        assertEquals(12, previewEpisode(detail, null, same)!!.playIndex)
    }

    @Test fun englishLineProofChecksTheActualStreamWhileOrdinaryIdsStillRespectSourcePreferences() = runBlocking {
        val title = detail.copy(animeId = "en:97767:34281", playLists = listOf(
            AnimePlayList("A", (1..4).map { AnimePlayListEpisode("Ep $it", "en1:97767:34281:$it") }),
            AnimePlayList("B", (0..4).map { AnimePlayListEpisode("Ep $it", "en2:97767:34281:${it + 1}") })
        ))
        suspend fun projected(provider: String, proof: String) = LocalEpisodeLinks(null) {
            """{"ok":true,"animeId":"en:97767:34281","provider":"$provider","episodeIndex":3,
                "episodeId":"en1:97767:34281:3"$proof}"""
        }.project(chinese, title.animeId)!!.displayed
        for ((provider, proof) in listOf("en1" to ""","providerLocked":true""",
            "en2" to ""","pairedNumber":"AGE-12-3" """, "en2" to "")) {
            val row = projected(provider, proof)
            val first = provider == "en1"
            val preference = if (first) PlaybackLinePreference.ENGLISH_BACKUP else PlaybackLinePreference.ENGLISH_SUB
            val pick = previewEpisode(title, null, row, preference)!!
            assertTrue(pick.pinned)
            assertEquals(if (first) "en1:97767:34281:3" else "en2:97767:34281:4", pick.episode.episodeId)
            assertEquals(if (first) 2 else 3, pick.playIndex)
            assertEquals(row.lastPlayTime, pick.startPositionMs)
            assertEquals(listOf(pick), previewCandidates(title, pick))
            val alternateOnly = title.copy(playLists = listOf(title.playLists[1 - pick.playlistIndex]))
            assertNull(previewEpisode(alternateOnly, null, row))
            assertNull(previewEpisode(title, null, row.copy(episodeIndex = 2)))
            assertNull(previewEpisode(title, null, row.copy(lastEpisodeName = "Ep 4")))
        }
        val normal = projected("en1", "")
        val preferred = previewEpisode(title, null, normal, PlaybackLinePreference.ENGLISH_BACKUP)!!
        assertFalse(preferred.pinned)
        assertEquals("en2:97767:34281:4", preferred.episode.episodeId)
        assertEquals("en1:97767:34281:3", preferred.resumeSourceEpisodeId)
    }

    @Test fun ggUsesPublicCaseAndExactNumericLabelAndThePrologueStaysInTheWebSlot() = runBlocking {
        val links = LocalEpisodeLinks(null) { url ->
            assertEquals("gg:GV765", url.queryParameter("animeId"))
            assertEquals("girigiri_cht", url.queryParameter("provider"))
            assertEquals("03", url.queryParameter("label"))
            assertEquals(setOf("animeId", "episodeIndex", "provider", "label"), url.queryParameterNames)
            """{"ok":true,"animeId":"en:97767:34281","provider":"en1","episodeIndex":3,"episodeId":"en1:97767:34281:3"}"""
        }
        val target = links.project(chinese, "en:97767:34281")!!.displayed
        assertEquals("Ep 3", target.lastEpisodeName)
        assertEquals("en1:97767:34281:3", target.episodeId)
        assertNull(links.project(chinese.copy(episodeId = ggId("gg:GV766", 2)), "en:97767:34281"))
        val reverse = LocalEpisodeLinks(null) { url ->
            assertEquals("3", url.queryParameter("episodeIndex"))
            assertEquals(setOf("animeId", "episodeIndex", "provider", "episodeId"), url.queryParameterNames)
            """{"ok":true,"animeId":"gg:GV765","provider":"girigiri_cht","episodeIndex":2,"pairedNumber":3}"""
        }
        for (id in listOf("en1:97767:34281:3", "en2:97767:34281:4")) {
            val roundTrip = reverse.project(target.copy(episodeId = id), "gg:gv765")!!.displayed
            assertEquals("gg:GV765", roundTrip.animeId)
            assertEquals("第3集", roundTrip.lastEpisodeName)
        }
    }

    @Test fun ageRequiresTheOriginalChineseWrapperAndMustNotReceiveAPrivatePayload() = runBlocking {
        val links = LocalEpisodeLinks(null) { url ->
            assertEquals("age", url.queryParameter("provider"))
            assertEquals("第03集", url.queryParameter("label"))
            assertEquals(setOf("animeId", "episodeIndex", "provider", "label"), url.queryParameterNames)
            """{"ok":true,"animeId":"en:200:300","provider":"en1","episodeIndex":2,"episodeId":"en1:200:300:3"}"""
        }
        val row = chinese.copy(animeId = "77", episodeId = encoded("""{"xp":"age","xa":"77","xi":2,"url":"private"}"""))
        assertEquals("Ep 3", links.project(row, "en:200:300")!!.displayed.lastEpisodeName)
    }

    @Test fun inconsistentEnglishLabelsExtrasAndBundledStreamsNeverLeaveTheDevice() = runBlocking {
        val links = LocalEpisodeLinks(null) { error("Unexpected episode lookup") }
        assertNull(links.project(english.copy(lastEpisodeName = "Ep 12")))
        assertNull(links.project(english.copy(episodeId = "en1d:200:300:13")))
        assertNull(links.project(english.copy(animeId = "en:97767:34281", episodeId = "en2:97767:34281:1", lastEpisodeName = "Ep 1")))
        assertNull(links.project(english.copy(animeId = "en:170068:56885", episodeId = "en1:170068:56885:5", lastEpisodeName = "Ep 5")))
        assertNull(links.project(english.copy(animeId = "en:750:750", episodeId = "en2:750:750:1", lastEpisodeName = "Ep 1")))
    }
}
