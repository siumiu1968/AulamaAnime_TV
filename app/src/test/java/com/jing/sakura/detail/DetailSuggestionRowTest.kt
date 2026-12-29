package com.jing.sakura.detail

import com.jing.sakura.data.AnimeData
import org.junit.Assert.*
import org.junit.Test

class DetailSuggestionRowTest {
    private val picks = listOf("1", "2").map { AnimeData(it, "", "Pick $it", sourceId = "cycani") }
    private val related = listOf(AnimeData("3", "", "Sequel", sourceId = "cycani"))

    @Test fun lateSeriesReplacesPicksOnlyAfterLeavingTheFocusedRail() {
        val initial = detailSuggestionRow(emptyList(), picks, null)
        assertTrue(initial.forYou)
        val browsing = initial.copy(selected = picks.last())
        assertSame(browsing, detailSuggestionRow(related, picks, browsing))
        val refreshed = detailSuggestionRow(related, picks, null)
        assertFalse(refreshed.forYou)
        assertEquals(related, refreshed.items)
        assertNull(refreshed.selected)
    }

    @Test fun changingViewerDropsBothTheSelectedPosterAndItsRailImmediately() {
        val browsing = DetailSuggestionRow(picks, forYou = true, selected = picks.first())
        val empty = detailSuggestionRow(emptyList(), emptyList(), browsing)
        assertTrue(empty.items.isEmpty())
        assertNull(empty.selected)
        val shared = detailSuggestionRow(related, emptyList(), browsing)
        assertEquals(related, shared.items)
        assertNull(shared.selected)
    }
}
