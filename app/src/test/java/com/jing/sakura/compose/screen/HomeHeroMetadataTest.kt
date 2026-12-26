package com.jing.sakura.compose.screen

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeHeroMetadataTest {
    @Test
    fun keepsEnglishEpisodeLabelsAndAvoidsDuplicateMovieOrScheduleBadges() {
        assertEquals(listOf("2023", "28 eps"), buildHeroMetadata("2023", "28 eps", "Adventure, Drama"))
        assertEquals(listOf("Ep 5"), buildHeroMetadata("", "Ep 5", "Drama"))
        assertEquals(listOf("2016", "Movie"), buildHeroMetadata("2016", "Movie", "MOVIE"))
        assertEquals(listOf("2026"), buildHeroMetadata("2026", "Ep 5 · 12:30 PM", "Drama"))
    }

    @Test
    fun keepsOnlyStableMetadataInFixedOrder() {
        assertEquals(
            listOf("2004", "OVA", "第03集"),
            buildHeroMetadata(
                year = "2004",
                currentEpisode = "03|週二22:35後",
                tags = "Re: Cutie Honey / OVA / GAINAX"
            )
        )
    }

    @Test
    fun convertsSchedulePayloadToEpisodeWithoutShowingSchedule() {
        assertEquals(
            listOf("2026", "第02集"),
            buildHeroMetadata(
                year = "2026",
                currentEpisode = "02|週三25:25後",
                tags = "動作、奇幻"
            )
        )
    }

    @Test
    fun doesNotInventLabelsForUnknownData() {
        assertEquals(
            emptyList<String>(),
            buildHeroMetadata(
                year = "待定",
                currentEpisode = "更新時間未定",
                tags = "孤兒少女、殘酷、孤兒院"
            )
        )
    }

    @Test
    fun normalizesCompletionAndMovieFormat() {
        assertEquals(
            listOf("2025", "劇場版", "已完結"),
            buildHeroMetadata(
                year = "2025",
                currentEpisode = "全集已完結",
                tags = "電影 | 動作"
            )
        )
    }
    @Test fun synopsisExpandsBesidePortraitArtworkWithoutCoveringItsLeftEdge() {
        assertEquals(516.dp, artworkCopyWidth(960.dp, 320.dp))
        assertEquals(462.dp, artworkCopyWidth(960.dp, 432.dp))
        assertEquals(362.dp, artworkCopyWidth(960.dp, 532.dp))
    }
}
