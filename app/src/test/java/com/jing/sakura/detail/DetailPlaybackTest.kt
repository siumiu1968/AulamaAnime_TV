package com.jing.sakura.detail

import com.jing.sakura.auth.SharedEpisodeRoute
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.home.HeroPreviewHistory
import com.jing.sakura.home.previewCandidates
import com.jing.sakura.home.previewEpisode
import com.jing.sakura.player.NavigateToPlayerArg
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.room.VideoHistoryEntity
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Test

class DetailPlaybackTest {
    private val source = CycaniSource.SOURCE_ID
    private val auto = PlaybackLinePreference.AUTO
    private val main = AnimePlayList("cyc線路", listOf("第01集", "第02集", "第03集", "第3.5集", "OVA", "第04集")
        .mapIndexed { i, label -> AnimePlayListEpisode(label, "a$i") })
    private val other = AnimePlayList("後備 B", (1..4).map { AnimePlayListEpisode("$it", "b$it") })
    private val show = AnimeDetailPageData("17", "作品", "", "", playLists = listOf(main, other),
        lastPlayEpisodePosition = 1 to 0)
    private val older = HeroPreviewHistory("17", source, "b4", 3, 52_000L, 100L, "4")
    private val pause = VideoHistoryEntity("retired", source, "作品", "cycani:17", "第3集", 200L, 600_000L, 1_200_000L)
    private val finished = pause.copy(lastPlayTime = pause.videoDuration)

    @Test fun newestRewatchWinsAcrossIdChangesAndIgnoresTheCachedFirstEpisode() {
        val watch = DetailWatchState(pause, older)
        val pick = watch.selection(show, auto, initialEpisode = "第01集")!!
        assertEquals(previewEpisode(show, older, pause), pick)
        assertEquals("第03集", pick.episode.episode)
        assertEquals(600_000L, pick.startPositionMs)
        val arg = pick.detailPlayerArg(show, source, "cover", pick.playIndex)
        assertEquals(pick.episode, arg.playlists[arg.playlistIndex].episodeList[arg.playIndex])
        assertEquals(600_000L, arg.resumePositionMs)
        assertEquals(NavigateToPlayerArg.NO_REMOTE_RESUME_POSITION,
            pick.detailPlayerArg(show, source, "", 0).resumePositionMs)
        assertEquals("b4", watch.copy(remote = older.copy(updatedAtMs = 300)).selection(show, auto)!!.episode.episodeId)
    }

    @Test fun completedStartsTheNextReleasedEpisodeAtZeroAcrossRecapAndOva() {
        val pick = DetailWatchState(finished, older).selection(show, auto)!!
        assertEquals("第04集", pick.episode.episode)
        assertEquals(5, pick.playIndex)
        assertEquals(0L, pick.detailPlayerArg(show, source, "", pick.playIndex).resumePositionMs)
        assertEquals(listOf("a5", "b4"), previewCandidates(show, pick).map { it.episode.episodeId })
    }

    @Test fun absentSuccessorAndFinalEpisodeStayOnTheWatchedEpisodeWithoutItsEndPosition() {
        for (remaining in listOf(emptyList(), listOf("OVA", "第3.5集"), listOf("第05集"), listOf("第二季 第04集"))) {
            val partial = main.copy(episodeList = main.episodeList.take(3) + remaining.map { AnimePlayListEpisode(it, it) })
            val pick = DetailWatchState(finished).selection(show.copy(playLists = listOf(partial)), auto)!!
            assertEquals("第03集", pick.episode.episode)
            assertEquals(0L, pick.startPositionMs)
        }
        assertNull(DetailWatchState().selection(show.copy(playLists = emptyList()), auto))
        assertEquals("a0", DetailWatchState().selection(show, auto)!!.episode.episodeId)
        assertEquals("a2", DetailWatchState().selection(show, auto, initialEpisode = "03")!!.episode.episodeId)
    }

    @Test fun preferenceAndExplicitLineMatchTheEpisodeEvenAtDifferentSlots() {
        val watch = DetailWatchState(pause)
        for (pick in listOf(watch.selection(show, PlaybackLinePreference.BACKUP_B)!!,
            watch.selection(show, auto, chosen = 1)!!)) {
            assertEquals("b3", pick.episode.episodeId)
            assertEquals(600_000L, pick.startPositionMs)
        }
        val next = DetailWatchState(finished).selection(show, auto, chosen = 1)!!
        assertEquals("b4", next.episode.episodeId)
        assertEquals(0L, next.startPositionMs)
        val wrong = other.copy(episodeList = listOf(AnimePlayListEpisode("OVA", "bonus")))
        val missing = show.copy(playLists = listOf(main, wrong))
        assertEquals(0L, watch.selection(missing, auto, chosen = 1)!!.startPositionMs)
        assertEquals(listOf("a2"), previewCandidates(missing, watch.selection(missing, auto)!!).map { it.episode.episodeId })
    }

    @Test fun physicalSlotReusedForARecapDoesNotStealTheRegularEpisode() {
        val record = pause.copy(episodeId = "a3", lastEpisodeName = "第4集")
        val pick = DetailWatchState(record).selection(show, auto)!!
        assertEquals("a5", pick.episode.episodeId)
        assertEquals(600_000L, pick.startPositionMs)
        val reversed = pause.copy(episodeId = "a5", lastEpisodeName = "第3.5集")
        assertEquals("a3", DetailWatchState(reversed).selection(show, auto)!!.episode.episodeId)
    }

    @Test fun aManualLineCanBeOneReleaseAheadOrBehindTheSavedLine() {
        val watch = DetailWatchState(finished)
        val behind = show.copy(playLists = listOf(main, other.copy(episodeList = other.episodeList.take(3))))
        val replay = watch.selection(behind, auto, chosen = 1)!!
        assertEquals("b3", replay.episode.episodeId)
        assertEquals(0L, replay.startPositionMs)
        // A general preference can still defer to the line carrying the new episode.
        assertEquals("a5", watch.selection(behind, PlaybackLinePreference.BACKUP_B)!!.episode.episodeId)
        val ahead = show.copy(playLists = listOf(main.copy(episodeList = main.episodeList.take(3)), other))
        for (next in listOf(watch.selection(ahead, auto, chosen = 1)!!,
            watch.selection(ahead, PlaybackLinePreference.BACKUP_B)!!)) {
            assertEquals("b4", next.episode.episodeId)
            assertEquals(0L, next.startPositionMs)
        }
    }

    @Test fun pairedNextKeepsItsGuardEvenWhenTheCloudCheckpointIsAlreadyCachedInRoom() {
        val gg = main.copy(name = "gg線路（繁中）", episodeList = main.episodeList.mapIndexed { index, ep ->
            ep.copy(episodeId = "cycapi:" + """{"xp":"girigiri_cht","xa":"17","xi":$index}""".encodeUtf8().base64())
        })
        val title = show.copy(playLists = listOf(other, gg))
        val route = SharedEpisodeRoute("girigiri_cht", 2, "3")
        val point = older.copy(episodeId = "paired:2", episodeIndex = 2, updatedAtMs = finished.updateTime,
            completed = true, route = route, guardedNext = true, pairedNext = route.copy(index = 5, label = "4"))
        val state = DetailWatchState(finished.copy(episodeId = gg.episodeList[2].episodeId), point)
        val next = state.selection(title, PlaybackLinePreference.BACKUP_B)!!
        assertTrue(next.pinned)
        assertEquals(1, next.playlistIndex)
        assertEquals(5, next.playIndex)
        for (nextRoute in listOf(null, route.copy(index = 3, label = "4"))) {
            val replay = state.copy(remote = point.copy(pairedNext = nextRoute)).selection(title, auto)!!
            assertEquals(2, replay.playIndex)
            assertEquals(0L, replay.startPositionMs)
        }
        val manual = state.copy(remote = point.copy(completed = false)).selection(title, auto, chosen = 0)!!
        assertEquals(0, manual.playlistIndex)
        assertEquals(0L, manual.startPositionMs)
    }

    @Test fun englishSelectedBackupUsesItsOwnPrologueAndOriginalTimelineButNeverAnotherSeason() {
        val title = show.copy(animeId = "en:97767:34281", playLists = listOf(
            AnimePlayList("A", (1..4).map { AnimePlayListEpisode("Ep $it", "en1:97767:34281:$it") }),
            AnimePlayList("B", (0..4).map { AnimePlayListEpisode("Ep $it", "en2:97767:34281:${it+1}") })))
        val point = older.copy(animeId = title.animeId, sourceId = EnglishSource.ID, episodeId = "en1:97767:34281:3")
        val pick = DetailWatchState(remote = point).selection(title, auto, chosen = 1)!!
        val arg = pick.detailPlayerArg(title, EnglishSource.ID, "", pick.playIndex)
        assertEquals("en2:97767:34281:4", arg.playlist[arg.playIndex].episodeId)
        assertEquals(point.episodeId, arg.resumeSourceEpisodeId)
        assertEquals(point.positionMs, arg.resumePositionMs)
        val next = DetailWatchState(remote = point.copy(completed = true)).selection(title, auto, chosen = 1)!!
        assertEquals("en2:97767:34281:5", next.episode.episodeId)
        assertNull(next.resumeSourceEpisodeId)
        val stale = point.copy(episodeId = "en1:97767:34282:3", episodeLabel = "Ep 3")
        val clean = DetailWatchState(remote = stale).selection(title, auto, initialEpisode = "Ep 3")!!
        assertEquals("Ep 1", clean.episode.episode)
        assertEquals(0L, clean.startPositionMs)
        assertNull(clean.resumeSourceEpisodeId)
    }
}
