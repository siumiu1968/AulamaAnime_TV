package com.jing.sakura.home

import com.jing.sakura.auth.TvHistoryItem
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.history.matchingRecord
import com.jing.sakura.history.toPreviewHistory
import com.jing.sakura.history.toVideoHistoryEntity
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.room.VideoHistoryEntity
import org.junit.Assert.*
import org.junit.Test

class PreviewEpisodeTest {
    private val detail = AnimeDetailPageData("1", "show", "", "", playLists = listOf(
        AnimePlayList("A", listOf("特別篇", "第01集", "第02集", "第03集").mapIndexed { i, title -> AnimePlayListEpisode(title, "a$i") }),
        AnimePlayList("B", listOf(AnimePlayListEpisode("第02集", "b2")))
    ))
    private val local = VideoHistoryEntity("old3", "source", "show", "1", "第3集", 200L, 11290L)
    private val remote = HeroPreviewHistory("1", "source", "b2", 1, 22000L, 100L, "第02集")

    @Test fun guestCanResumeAfterTheProviderChangesIds() {
        val result = previewEpisode(detail, null, local)!!
        assertEquals("a3", result.episode.episodeId)
        assertEquals(11290L, result.startPositionMs)
    }

    @Test fun newestRecordWinsAndKeepsItsSourceAndPositionTogether() {
        assertEquals("a3", previewEpisode(detail, remote, local)!!.episode.episodeId)
        val result = previewEpisode(detail, remote.copy(updatedAtMs = 300), local)!!
        assertEquals(1, result.playlistIndex)
        assertEquals("b2", result.episode.episodeId)
        assertEquals(22000L, result.startPositionMs)
    }

    @Test fun avoidsResumingACompletelyDifferentEpisode() {
        assertNull(previewEpisode(detail, null, local.copy(lastEpisodeName = "第17集")))
        assertNull(previewEpisode(detail, remote.copy(episodeId = "", episodeLabel = "", episodeIndex = 25), null))
        assertEquals(0, previewEpisode(detail, null, null)!!.playIndex)
    }

    private val web = TvHistoryItem("1", AnimeData("1", "", "show", "更新至第10集", sourceId = "source"),
        episodeId = "web:opaque", episodeIndex = 2, currentTimeSeconds = 77.25,
        durationSeconds = 1400.0, updatedAtEpochMs = 500L, sourceTypeId = "20")

    @Test fun webShowsCanResumeByIndexWithoutGuessingFromTheLatestAiredEpisode() {
        for (item in listOf(web, web.copy(episodeId = ""))) {
            val record = item.toVideoHistoryEntity()
            val remote = listOf(item).matchingRecord(record)!!.toPreviewHistory()
            val pick = previewEpisode(detail, remote, record)!!
            assertEquals(2, pick.playIndex)
            assertEquals(77250L, pick.startPositionMs)
            assertEquals("source", record.sourceId)
            assertNull(listOf(item).matchingRecord(record.copy(updateTime = 200L)))
            assertNull(listOf(item).matchingRecord(record.copy(episodeId = "a1")))
            assertNull(listOf(item).matchingRecord(record.copy(sourceId = "other")))
            assertNull(listOf(item).matchingRecord(record.copy(animeId = "2")))
        }
    }

    @Test fun aFinishedEpisodeGoesToTheSameNextEpisodeForPreviewAndPlay() {
        val watched = web.copy(completed = true)
        val record = watched.toVideoHistoryEntity()
        assertEquals(record.videoDuration, record.lastPlayTime)
        val next = previewEpisode(detail, watched.toPreviewHistory(), record)!!
        assertEquals(3, next.playIndex)
        assertEquals(0L, next.startPositionMs)
        val last = previewEpisode(detail, null, local.copy(videoDuration = 12000L))!!
        assertEquals(3, last.playIndex)
        assertEquals(0L, last.startPositionMs)
        val edge = previewEpisode(detail, null, local.copy(videoDuration = local.lastPlayTime + 10000L))!!
        assertEquals(local.lastPlayTime, edge.startPositionMs)
    }

    @Test fun previewCandidatesMatchSameEpisodeAcrossFallbackLinesAndSkipMismatches() {
        val multi = AnimeDetailPageData("1", "show", "", "", playLists = listOf(
            AnimePlayList("cyc線路", listOf("特別篇", "第01集", "第02集", "第03集").mapIndexed { i, t -> AnimePlayListEpisode(t, "c$i") }),
            AnimePlayList("gg線路", listOf("01", "02").mapIndexed { i, t -> AnimePlayListEpisode(t, "g$i") }),
            AnimePlayList("xf線路", listOf("第02集", "第03集").mapIndexed { i, t -> AnimePlayListEpisode(t, "x$i") })
        ))
        // Episode 01: cyc(index 1) -> gg(index 0 via number 1); xf has only 02/03 so skipped.
        val ep1 = previewCandidates(multi, PreviewEpisodeSelection(0, multi.playLists[0].episodeList, 1, 5000L))
        assertEquals(listOf("c1", "g0"), ep1.map { it.episode.episodeId })
        assertTrue(ep1.all { it.startPositionMs == 5000L })

        // Episode 02: cyc(index 2) -> gg(index 1) -> xf(index 0).
        val ep2 = previewCandidates(multi, PreviewEpisodeSelection(0, multi.playLists[0].episodeList, 2, 0L))
        assertEquals(listOf("c2", "g1", "x0"), ep2.map { it.episode.episodeId })
    }
}
