package com.jing.sakura.player

import com.jing.sakura.data.AnimePlayListEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpisodePlaybackSequencePolicyTest {
    private val canonicalEpisodes = listOf(
        AnimePlayListEpisode("第1集", "one"),
        AnimePlayListEpisode("第2集", "two"),
        AnimePlayListEpisode("第3集", "three")
    )

    @Test
    fun reversedDisplaySelectionResolvesBackToCanonicalPlaybackIndex() {
        assertEquals(2, EpisodePlaybackSequencePolicy.indexOfEpisode(canonicalEpisodes, "three"))
        assertNull(EpisodePlaybackSequencePolicy.nextIndex(2, canonicalEpisodes.size))
    }

    @Test
    fun nextEpisodeNeverWrapsToAnEarlierEpisode() {
        assertEquals(1, EpisodePlaybackSequencePolicy.nextIndex(0, canonicalEpisodes.size))
        assertNull(EpisodePlaybackSequencePolicy.nextIndex(2, canonicalEpisodes.size))
    }

    @Test fun controlsUseOnlyTheCurrentLineAndRejectStaleSelections() {
        assertNull(EpisodePlaybackSequencePolicy.previousIndex(0, 3))
        assertEquals(0, EpisodePlaybackSequencePolicy.previousIndex(1, 3))
        assertEquals(2, EpisodePlaybackSequencePolicy.nextIndex(1, 3))
        assertEquals(0, EpisodePlaybackSequencePolicy.previousIndex(1, 2))
        assertNull(EpisodePlaybackSequencePolicy.nextIndex(1, 2))
        for ((index, size) in listOf(0 to 1, -1 to 3, 0 to 0, 2 to 2)) {
            assertNull(EpisodePlaybackSequencePolicy.previousIndex(index, size))
            assertNull(EpisodePlaybackSequencePolicy.nextIndex(index, size))
        }
    }
}
