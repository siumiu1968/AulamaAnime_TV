package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSourceFallbackPolicyTest {
    private val currentEpisode = AnimePlayListEpisode("第17集", "route-a-17")
    private val playlists = listOf(
        AnimePlayList("線路 A", listOf(currentEpisode)),
        AnimePlayList("線路 B", listOf(AnimePlayListEpisode("17", "route-b-17"))),
        AnimePlayList("線路 C", listOf(AnimePlayListEpisode("第18集", "route-c-18")))
    )

    @Test
    fun onlyReturnsOtherRoutesContainingTheSameEpisode() {
        assertEquals(
            listOf(PlaybackSourceFallback(1, "線路 B", 0)),
            PlaybackSourceFallbackPolicy.candidates(playlists, 0, currentEpisode)
        )
    }

    @Test
    fun triesEveryMatchingPrimaryBeforeBackupsAndNeverLoopsOnDifferentLabels() {
        fun route(name: String, label: String) = AnimePlayList(name, listOf(
            AnimePlayListEpisode("特別篇", "special"), AnimePlayListEpisode(label, name)))
        val lines = listOf(playlists.first(), route("後備 B", "17"), route("xf線路", "EP. 017"),
            route("後備 A", "第17話"), route("gg線路（繁中）", "17"), route("gg線路（簡中）", "18"))
        var current = 0
        val tried = linkedSetOf<Int>()
        while (tried.add(current)) {
            val ep = lines[current].episodeList.last()
            assertEquals("17", PlaybackSourceFallbackPolicy.episodeKey(ep.episode))
            val next = PlaybackSourceFallbackPolicy.candidates(lines, current, ep, tried).firstOrNull() ?: break
            assertEquals(1, next.episodeIndex)
            current = next.playlistIndex
        }
        assertEquals(listOf(0, 2, 4, 3, 1), tried.toList())
        assertTrue(PlaybackSourceFallbackPolicy.candidates(lines, current, currentEpisode, tried).isEmpty())
    }

    @Test
    fun failedRoutesAreNotSuggestedAgain() {
        assertTrue(
            PlaybackSourceFallbackPolicy.candidates(
                playlists,
                currentPlaylistIndex = 0,
                currentEpisode = currentEpisode,
                excludedPlaylistIndexes = setOf(1)
            ).isEmpty()
        )
    }
}
