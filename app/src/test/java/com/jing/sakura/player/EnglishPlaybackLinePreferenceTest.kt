package com.jing.sakura.player

import com.jing.sakura.auth.SharedEpisodeRoute
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.detail.DetailWatchState
import com.jing.sakura.detail.detailPlayerArg
import com.jing.sakura.home.HeroPreviewHistory
import com.jing.sakura.home.previewCandidates
import com.jing.sakura.home.previewEpisode
import com.jing.sakura.repo.EnglishSource
import org.junit.Assert.*
import org.junit.Test

class EnglishPlaybackLinePreferenceTest {
    private val auto = PlaybackLinePreference.AUTO
    private val sub = PlaybackLinePreference.ENGLISH_SUB
    private val backup = PlaybackLinePreference.ENGLISH_BACKUP
    private val showId = "en:97767:34281"
    private val main = AnimePlayList("A", (1..4).map { AnimePlayListEpisode("Ep $it", "en1:97767:34281:$it") })
    private val secondary = AnimePlayList("B", (0..4).map { AnimePlayListEpisode("Ep $it", "en2:97767:34281:${it + 1}") })
    private val detail = AnimeDetailPageData(showId, "TV", "", "", defaultPlayListIndex = 1,
        playLists = listOf(secondary, main))
    private val pause = HeroPreviewHistory(showId, EnglishSource.ID, "en1:97767:34281:3", 2, 42_000L, 90L)

    @Test fun storedKeysAreScopedToTheCatalogueAndUnknownValuesResetToAuto() {
        assertEquals(listOf(auto, sub, backup), PlaybackLinePreference.englishChoices)
        assertEquals(listOf("auto", "cycani", "girigiri_cht", "girigiri_chs", "xifan", "sakura", "age"),
            PlaybackLinePreference.chineseChoices.map { it.key })
        for (choice in PlaybackLinePreference.englishChoices) {
            assertEquals(choice, PlaybackLinePreference.fromKey(choice.key, english = true))
            assertEquals(auto, PlaybackLinePreference.fromKey(choice.key))
        }
        for (key in PlaybackLinePreference.chineseChoices.map { it.key } + listOf(null, "en2d", "stale")) {
            assertEquals(auto, PlaybackLinePreference.fromKey(key, english = true))
        }
    }

    @Test fun freshPlaybackHonoursTheSelectedServerEvenWhenItsPrologueAndLineOrderDiffer() {
        assertEquals("Ep 1", previewEpisode(detail, null, null, auto)!!.episode.episode)
        val fresh = previewEpisode(detail, null, null, backup)!!
        assertEquals("en2:97767:34281:1", fresh.episode.episodeId)
        assertEquals("Ep 0", fresh.episode.episode)
        assertEquals(0L, fresh.startPositionMs)
        assertEquals("en1:97767:34281:1",
            previewEpisode(detail.copy(defaultPlayListIndex = 0), null, null, sub)!!.episode.episodeId)
        assertEquals(1, DetailWatchState().selection(detail, backup, chosen = 1)!!.playlistIndex)
    }

    @Test fun resumeUsesTheMatchingEpisodeAndOriginalTimelineUnlessManuallyOverriddenOrPinned() {
        val watch = DetailWatchState(remote = pause)
        val match = watch.selection(detail, backup)!!
        val arg = match.detailPlayerArg(detail, EnglishSource.ID, "", match.playIndex)
        assertEquals("en2:97767:34281:4", arg.playlist[arg.playIndex].episodeId)
        assertEquals(pause.episodeId, arg.resumeSourceEpisodeId)
        assertEquals(pause.positionMs, arg.resumePositionMs)
        assertEquals(listOf(0, 1), previewCandidates(detail, match).map { it.playlistIndex })
        assertEquals(pause.episodeId, watch.selection(detail, backup, chosen = 1)!!.episode.episodeId)
        val fromBackup = pause.copy(episodeId = match.episode.episodeId)
        assertEquals(fromBackup.episodeId, previewEpisode(detail, fromBackup, null, auto)!!.episode.episodeId)
        assertEquals(pause.episodeId, previewEpisode(detail, fromBackup, null, sub)!!.episode.episodeId)
        val next = previewEpisode(detail, pause.copy(completed = true), null, backup)!!
        assertEquals("en2:97767:34281:5", next.episode.episodeId)
        assertEquals(0L, next.startPositionMs)
        assertNull(next.resumeSourceEpisodeId)
        val pinned = previewEpisode(detail, pause.copy(route = SharedEpisodeRoute("en1", 2, "3")), null, backup)!!
        assertTrue(pinned.pinned)
        assertEquals(pause.episodeId, pinned.episode.episodeId)
        assertEquals(listOf(pinned), previewCandidates(detail, pinned))
    }

    @Test fun noPositionTransfersToMissingAmbiguousDubbedOrUnrelatedReleases() {
        val wanted = secondary.episodeList[3]
        for (episodes in listOf(emptyList(), secondary.episodeList.take(3), listOf(wanted, wanted),
            listOf(wanted.copy(episodeId = "en2d:97767:34281:4")), listOf(wanted.copy(episodeId = "en2:97767:34282:4")))) {
            val missing = detail.copy(playLists = listOf(secondary.copy(episodeList = episodes), main))
            assertEquals(pause.episodeId, previewEpisode(missing, pause, null, backup)!!.episode.episodeId)
        }
        val duplicate = detail.copy(playLists = detail.playLists + secondary)
        assertEquals(pause.episodeId, previewEpisode(duplicate, pause, null, backup)!!.episode.episodeId)
        val prologue = pause.copy(episodeId = "en2:97767:34281:1")
        assertEquals(prologue.episodeId, previewEpisode(detail, prologue, null, sub)!!.episode.episodeId)
        val short = AnimePlayListEpisode("Ep 1", "en1:750:750:1")
        val double = AnimePlayListEpisode("Ep 1–2", "en2:750:750:1")
        val cuts = detail.copy(animeId = "en:750:750",
            playLists = listOf(AnimePlayList("B", listOf(double)), AnimePlayList("A", listOf(short))))
        assertEquals(double, previewEpisode(cuts, null, null, backup)!!.episode)
        val saved = pause.copy(animeId = cuts.animeId, episodeId = short.episodeId)
        assertEquals(short, previewEpisode(cuts, saved, null, backup)!!.episode)
    }

    @Test fun aSeparatePartsPlaylistIsNeverConfusedWithTheFullSpecial() {
        fun line(server: Int, numbers: IntRange) = AnimePlayList("Part", numbers.map {
            AnimePlayListEpisode("Part $it", "en$server:20593:21855:$it")
        })
        val special = detail.copy(animeId = "en:20593:21855", defaultPlayListIndex = 0,
            playLists = listOf(line(1, 1..1), line(2, 1..1), line(1, 2..5), line(2, 2..5)))
        val part = pause.copy(animeId = special.animeId, episodeId = "en1:20593:21855:3")
        assertEquals(1, previewEpisode(special, null, null, backup)!!.playlistIndex)
        val result = previewEpisode(special, part, null, backup)!!
        assertEquals(3, result.playlistIndex)
        assertEquals("en2:20593:21855:3", result.episode.episodeId)
        assertEquals(part.positionMs, result.startPositionMs)
    }
}
