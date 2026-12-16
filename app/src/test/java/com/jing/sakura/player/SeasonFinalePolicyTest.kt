package com.jing.sakura.player

import com.jing.sakura.auth.SeriesCompletion
import com.jing.sakura.data.AnimeData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeasonFinalePolicyTest {
    private val finished = SeriesCompletion(sourceStatus = "全12集", expectedEpisodes = 12)

    @Test
    fun requiresPlaybackToEndOnTheFinalEpisode() {
        assertTrue(SeasonFinalePolicy.shouldOffer(finished, 11, 12, playbackEnded = true))
        assertFalse(SeasonFinalePolicy.shouldOffer(finished, 11, 12, playbackEnded = false))
        assertFalse(SeasonFinalePolicy.shouldOffer(finished, 10, 12, playbackEnded = true))
        assertFalse(SeasonFinalePolicy.shouldOffer(finished, -1, 0, playbackEnded = true))
    }

    @Test
    fun neverInfersCompletionFromAnOldUpdateOrAnUpcomingFinale() {
        assertFalse(SeasonFinalePolicy.seriesHasFinished(SeriesCompletion()))
        for (status in listOf("更新至第12集", "即將完結", "連載中", "預計全12話", "11|週四20:35後")) {
            val airing = SeriesCompletion(sourceStatus = status, sourceUpdatedAtEpochMs = 1L)
            assertFalse(SeasonFinalePolicy.shouldOffer(airing, 10, 11, true))
        }
        assertFalse(SeasonFinalePolicy.seriesHasFinished(SeriesCompletion("未完結", finished = true)))
        assertFalse(SeasonFinalePolicy.seriesHasFinished(SeriesCompletion("not completed", finished = true)))
        assertTrue(SeasonFinalePolicy.seriesHasFinished(SeriesCompletion(finished = true)))
        assertTrue(SeasonFinalePolicy.seriesHasFinished(SeriesCompletion(sourceStatus = "已完結")))
    }

    @Test
    fun missingAnnouncedEpisodesBlockTheSheet() {
        assertFalse(SeasonFinalePolicy.shouldOffer(finished.copy(expectedEpisodes = 13), 11, 12, true))
        assertFalse(SeasonFinalePolicy.shouldOffer(SeriesCompletion("全13話"), 11, 12, true))
    }

    @Test
    fun nextWatchSkipsTheCurrentTitleDuplicatesAndPosterlessItems() {
        val picks = SeasonFinalePolicy.nextWatchCandidates(
            selfId = "cycani:1",
            related = listOf(anime("1"), anime("2"), anime("3", poster = "")),
            recommendations = listOf(anime("cycani:2"), anime("4"), anime("5"), anime("6"), anime("7"), anime("8"))
        )
        assertEquals(listOf("2", "4", "5", "6", "7", "8"), picks.map(AnimeData::id))
    }

    @Test
    fun alreadyRatedViewersGoStraightToRecommendations() {
        for (score in listOf(null, -1, 1, 2, 3, 4, 5, 6)) {
            assertEquals(SeasonFinaleStage.NextWatch, initialSeasonFinaleStage(score))
        }
        assertEquals(SeasonFinaleStage.Rating, initialSeasonFinaleStage(0))
    }

    private fun anime(id: String, poster: String = "https://img/$id.jpg") =
        AnimeData(id = id, url = "", title = id, imageUrl = poster, sourceId = "cycani")
}
