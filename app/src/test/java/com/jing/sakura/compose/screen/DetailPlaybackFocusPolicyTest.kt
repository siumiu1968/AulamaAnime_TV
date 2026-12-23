package com.jing.sakura.compose.screen

import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import org.junit.Assert.assertEquals
import org.junit.Test

class DetailPlaybackFocusPolicyTest {
    @Test
    fun focusStopsAtLineHeaderBetweenHeroAndEpisodes() {
        assertEquals(
            DetailPlaybackFocusTarget.LINE,
            DetailPlaybackFocusPolicy.downFromHero(hasEpisodes = true)
        )
        assertEquals(DetailPlaybackFocusTarget.LINE, DetailPlaybackFocusPolicy.upFromEpisode())
        assertEquals(DetailPlaybackFocusTarget.EPISODE, DetailPlaybackFocusPolicy.downFromHeader())
    }

    @Test
    fun unavailableLinesAreOmittedWithoutRenumberingPlayback() {
        val empty = AnimePlayList("後備", emptyList())
        val main = AnimePlayList("主線路", listOf(AnimePlayListEpisode("第1集", "1")))
        assertEquals(listOf(IndexedValue(1, main)), playableLines(listOf(empty, main, empty)))
        assertEquals(emptyList<IndexedValue<AnimePlayList>>(), playableLines(listOf(empty, empty)))
    }
}
