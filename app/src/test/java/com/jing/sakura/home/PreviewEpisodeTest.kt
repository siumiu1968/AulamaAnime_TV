package com.jing.sakura.home

import com.jing.sakura.auth.TvHistoryItem
import com.jing.sakura.auth.SharedEpisodeRoute
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.history.matchingRecord
import com.jing.sakura.history.toPreviewHistory
import com.jing.sakura.history.toVideoHistoryEntity
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.room.VideoHistoryEntity
import com.jing.sakura.player.PlaybackLinePreference
import org.junit.Assert.*
import org.junit.Test

class PreviewEpisodeTest {
    private val detail = AnimeDetailPageData("1", "show", "", "", playLists = listOf(
        AnimePlayList("A", listOf("特別篇", "第01集", "第02集", "第03集").mapIndexed { i, title -> AnimePlayListEpisode(title, "a$i") }),
        AnimePlayList("B", listOf(AnimePlayListEpisode("第02集", "b2")))
    ))
    private val local = VideoHistoryEntity("old3", "source", "show", "1", "第3集", 200L, 11290L)
    private val remote = HeroPreviewHistory("1", "source", "b2", 1, 22000L, 100L, "第02集")

    private fun unequalLines(pair: String = "205907:59637", shortServer: Int = 1): AnimeDetailPageData {
        fun line(server: Int, size: Int) = AnimePlayList("English $server", (1..size).map {
            AnimePlayListEpisode("Ep $it", "en$server:$pair:$it")
        }, defaultPlayList = server != shortServer)
        return detail.copy(animeId = "en:$pair", defaultPlayListIndex = 1,
            playLists = listOf(line(shortServer, 2), line(if (shortServer == 1) 2 else 1, 6)))
    }

    @Test fun autoContinuesFromCompletedA2AtB3OnALongerVerifiedDefaultLine() {
        val show = unequalLines()
        val watched = HeroPreviewHistory(show.animeId, "english", "en1:205907:59637:2", 1,
            120_000L, 200L, "Ep 2", completed = true)
        val record = local.copy(animeId = show.animeId, sourceId = "english", episodeId = watched.episodeId,
            lastEpisodeName = "Ep 2", lastPlayTime = 120_000L, videoDuration = 120_000L)
        for (next in listOf(previewEpisode(show, watched, null)!!, previewEpisode(show, null, record)!!)) {
            assertEquals("en2:205907:59637:3", next.episode.episodeId)
            assertEquals(1, next.playlistIndex)
            assertEquals(0L, next.startPositionMs)
            assertNull(next.resumeSourceEpisodeId)
            assertEquals(listOf(next.episode), previewCandidates(show, next).map { it.episode })
        }
        val paused = previewEpisode(show, watched.copy(completed = false, positionMs = 42_000L), null)!!
        assertEquals(watched.episodeId, paused.episode.episodeId)
        assertEquals(42_000L, paused.startPositionMs)
        assertEquals(watched.episodeId, previewEpisode(show, watched, null, chosenLine = 0)!!.episode.episodeId)
        assertEquals(watched.episodeId,
            previewEpisode(show, watched, null, PlaybackLinePreference.ENGLISH_SUB)!!.episode.episodeId)
        assertEquals(watched.episodeId, previewEpisode(show, watched.copy(guardedNext = true), null)!!.episode.episodeId)
        assertEquals(watched.episodeId, previewEpisode(show, watched.copy(episodeLabel = "Special 2.5"), null)!!.episode.episodeId)
        assertEquals(watched.episodeId, previewEpisode(show, watched.copy(episodeId = "en1d:205907:59637:2"), null)!!.episode.episodeId)
        val pinned = previewEpisode(show, watched.copy(route = SharedEpisodeRoute("en1", 1, "2")), null)!!
        assertTrue(pinned.pinned)
        assertEquals(watched.episodeId, pinned.episode.episodeId)
        val first = watched.copy(episodeId = "en1:205907:59637:1", episodeIndex = 0, episodeLabel = "Ep 1")
        assertEquals(watched.episodeId, previewEpisode(show, first, null)!!.episode.episodeId)
        assertEquals("en1:205907:59637:3",
            previewEpisode(unequalLines(shortServer = 2), watched.copy(episodeId = "en2:205907:59637:2"),
                null)!!.episode.episodeId)
    }

    @Test fun autoNeverCrossesAGapSpecialAlternateCutOrAmbiguousEnglishMenu() {
        val show = unequalLines()
        val watched = HeroPreviewHistory(show.animeId, "english", "en1:205907:59637:2", 1,
            120_000L, 200L, "Ep 2", completed = true)
        val backup = show.playLists[1]
        val two = backup.episodeList[1]
        val three = backup.episodeList[2]
        val four = backup.episodeList[3]
        for (episodes in listOf(
            listOf(three, four), listOf(two, four), listOf(two, two, three), listOf(two, three, three),
            listOf(two.copy(episode = "Recap"), three), listOf(two, three.copy(episode = "Special 2.5"), four),
            listOf(two, AnimePlayListEpisode("OVA", "en2:205907:59637:7"), three),
            listOf(two, three.copy(episodeId = "en2:205907:59638:3")),
            listOf(two, three.copy(episodeId = "en2d:205907:59637:3")),
            listOf(two, three.copy(episodeId = four.episodeId))
        )) {
            val invalid = show.copy(playLists = listOf(show.playLists.first(), backup.copy(episodeList = episodes)))
            assertEquals(watched.episodeId, previewEpisode(invalid, watched, null)!!.episode.episodeId)
        }
        for (pair in listOf("750:750", "170068:56885", "20593:21855")) {
            val special = unequalLines(pair)
            val ended = watched.copy(animeId = special.animeId, episodeId = "en1:$pair:2")
            assertEquals(ended.episodeId, previewEpisode(special, ended, null)!!.episode.episodeId)
        }
    }

    @Test fun explicitPreviewPreferenceRanksOnlyTheSameEpisodeAndIgnoresExtras() {
        val cht = PlaybackLinePreference.GG_TRADITIONAL
        val chs = PlaybackLinePreference.GG_SIMPLIFIED
        val cyc = PlaybackLinePreference.CYC
        fun line(choice: PlaybackLinePreference, vararg labels: String) = AnimePlayList(choice.label,
            labels.map { AnimePlayListEpisode(it, choice.key + it) })
        fun order(choice: PlaybackLinePreference, vararg lines: AnimePlayList): List<String> {
            val show = detail.copy(playLists = lines.toList())
            val saved = PreviewEpisodeSelection(0, lines[0].episodeList, 0, 12345L)
            return previewCandidates(show, saved, choice).map {
                assertEquals(12345L, it.startPositionMs)
                assertEquals("02", it.episode.episode)
                lines[it.playlistIndex].name
            }
        }
        val a = line(cyc, "02", "03", "OVA1", "PV")
        val b = line(chs, "02", "03")
        val lag = line(chs, "02", "OVA1", "SP2", "00", "02.5")
        val preferred = line(cht, "01", "02")
        assertEquals(listOf(cht.label, chs.label, cyc.label), order(cht, a, preferred, b))
        assertEquals(listOf(cht.label, cyc.label, chs.label), order(cht, lag, preferred, a))
        assertEquals(listOf(chs.label, cyc.label), order(cht, a, b))
        assertEquals(listOf(cyc.label, chs.label), order(cht, lag, line(cht, "01"), a))
        assertEquals(listOf(chs.label), order(cht, b, line(cyc, "03", "04")))
        assertEquals(listOf(cyc.label, chs.label), order(cyc, b, a))
        assertEquals(listOf(chs.label, cyc.label), order(PlaybackLinePreference.AUTO, b, a))
        val tied = detail.copy(playLists = listOf(a, b), defaultPlayListIndex = 0)
        assertEquals(1, previewEpisode(tied, null, null, cht)!!.playlistIndex)
        assertEquals(0, previewEpisode(tied, null, null, cht, chosenLine = 0)!!.playlistIndex)
        val newer = tied.copy(playLists = listOf(lag, a))
        assertEquals(1, previewEpisode(newer, null, null, cht)!!.playlistIndex)
        val watched = remote.copy(episodeId = lag.episodeList.first().episodeId, episodeLabel = "02", completed = true)
        assertEquals("03", previewEpisode(newer, watched, null, cht)!!.episode.episode)
    }

    @Test fun preferredLineUsesTheSameEpisodeDespiteExtraSpecialsAndPreservesProgress() {
        val main = detail.playLists.first().copy(name = "cyc線路")
        val backup = AnimePlayList("後備 B", listOf(AnimePlayListEpisode("02", "backup2")))
        val title = detail.copy(playLists = listOf(main, backup))
        val preference = PlaybackLinePreference.BACKUP_B
        val record = remote.copy(episodeId = "a2")
        val pick = previewEpisode(title, record, null, preference)!!
        assertEquals("backup2", pick.episode.episodeId)
        assertEquals(22000L, pick.startPositionMs)
        assertEquals(1, pick.playlistIndex)
        assertEquals("a3", previewEpisode(title, record.copy(completed = true), null, preference)!!.episode.episodeId)
        assertEquals("a2", previewEpisode(title, record, null)!!.episode.episodeId)
        assertEquals("backup2", previewEpisode(title, null, null, preference)!!.episode.episodeId)
        assertEquals("a2", previewEpisode(title, record, null, PlaybackLinePreference.XF)!!.episode.episodeId)
    }

    @Test fun lineChoiceSurvivesReorderingMissingProvidersAndScriptVariants() {
        val lines = listOf("gg線路（簡中）", "後備 B", "cyc線路", "gg線路（繁中）", "後備 A", "xf線路")
            .map { name -> AnimePlayList(name, listOf(AnimePlayListEpisode("第1集", name))) }
        for (preference in PlaybackLinePreference.chineseChoices.drop(1)) {
            assertEquals(preference, PlaybackLinePreference.fromKey(preference.key))
            assertEquals(preference.label, preference.pick(lines)?.sourceName)
            assertNull(preference.pick(lines.map { it.copy(episodeList = emptyList()) }))
            assertNull(preference.pick(lines, AnimePlayListEpisode("SP1", "special")))
        }
        assertEquals(PlaybackLinePreference.AUTO, PlaybackLinePreference.fromKey("old"))
        assertNull(PlaybackLinePreference.AUTO.pick(lines))
    }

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

    @Test fun fallbackKeepsTheTimelineOfTheNewestRecordUntilItsUrlIsResolved() {
        val lines = listOf("en1", "en2").map { prefix ->
            AnimePlayList(prefix, (1..2).map { AnimePlayListEpisode("Ep $it", "$prefix:123:456:$it") })
        }
        val show = detail.copy(animeId = "en:123:456", playLists = lines)
        val cloud = remote.copy(animeId = show.animeId, episodeId = "en1:123:456:1", positionMs = 44_000L)
        val saved = local.copy(animeId = show.animeId, episodeId = "en2:123:456:1")
        val pick = previewEpisode(show, cloud, saved)!!
        val candidates = previewCandidates(show, pick)
        assertEquals(listOf("en2:123:456:1", "en1:123:456:1"), candidates.map { it.episode.episodeId })
        assertTrue(candidates.all { it.resumeSourceEpisodeId == saved.episodeId && it.startPositionMs == saved.lastPlayTime })
        val switched = previewEpisode(show.copy(playLists = lines.take(1)), cloud, saved)!!
        assertEquals(cloud.episodeId, switched.episode.episodeId)
        assertEquals(saved.episodeId, switched.resumeSourceEpisodeId)
        val next = previewEpisode(show, cloud.copy(updatedAtMs = 300L, completed = true), saved)!!
        assertEquals(0L, next.startPositionMs)
        assertNull(next.resumeSourceEpisodeId)
    }

    @Test fun oldDubHistoryMapsToSameSubtitledEpisodeAndNeverPreviewsDub() {
        val lines = listOf("en1", "en2", "en1d", "en2d").map { prefix ->
            AnimePlayList(prefix, (1..4).map { n -> AnimePlayListEpisode("Ep $n", "$prefix:154587:52991:$n") })
        }
        val recorded = remote.copy(animeId = "en:154587:52991", sourceId = "english",
            episodeId = "en2d:154587:52991:3", episodeLabel = "", episodeIndex = 0, positionMs = 102_000L)
        for (playlists in listOf(lines, lines.take(2))) {
            val show = detail.copy(animeId = recorded.animeId, playLists = playlists)
            val pick = previewEpisode(show, recorded, null)!!
            assertEquals("en2:154587:52991:3", pick.episode.episodeId)
            assertEquals(102_000L, pick.startPositionMs)
            val options = previewCandidates(show, pick)
            assertEquals(listOf("en2:154587:52991:3", "en1:154587:52991:3"), options.map { it.episode.episodeId })
            assertTrue(options.all { it.startPositionMs == 102_000L })
            assertEquals("en2:154587:52991:4", previewEpisode(show, recorded.copy(completed = true), null)!!.episode.episodeId)
            assertNull(previewEpisode(show, recorded.copy(episodeId = "en2d:154587:52992:3"), null))
            assertNull(previewEpisode(show, recorded.copy(episodeId = "en2d:154587:52991:5"), null))
        }
        val stale = detail.copy(animeId = recorded.animeId, playLists = lines)
        val dub = PreviewEpisodeSelection(3, lines[3].episodeList, 2, 102_000L)
        assertEquals(listOf(1, 0), previewCandidates(stale, dub).map { it.playlistIndex })
        assertTrue(previewCandidates(stale.copy(playLists = lines.drop(2)), dub).isEmpty())
    }

    @Test fun localDubRecordResumesByIdEvenWhenItsLabelIsMissing() {
        val episode = AnimePlayListEpisode("Movie", "en1:123:456:1")
        val movie = detail.copy(animeId = "en:123:456", playLists = listOf(AnimePlayList("English Sub", listOf(episode))))
        val guest = local.copy(animeId = movie.animeId, sourceId = "english", episodeId = "en2d:123:456:1", lastEpisodeName = "")
        val pick = previewEpisode(movie, null, guest)!!
        assertEquals(episode, pick.episode)
        assertEquals(guest.lastPlayTime, pick.startPositionMs)
    }
}
