package com.jing.sakura.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.NamedValue

class HomeUxPolicyTest {
    @Test fun featuredTitlesOnlyMoveForActualOverflowAtEveryResolution() {
        assertEquals(0, featuredTitleScrollMillis(370, 396, 1f))
        assertEquals(0, featuredTitleScrollMillis(396, 396, 1f))
        assertEquals(0, featuredTitleScrollMillis(575, 0, 1f))
        assertEquals(0, featuredTitleScrollMillis(575, 396, Float.NaN))
        val duration = featuredTitleScrollMillis(1_398, 396, 1f)
        assertEquals(duration, featuredTitleScrollMillis(1_864, 528, 4f / 3f))
        assertEquals(duration, featuredTitleScrollMillis(2_796, 792, 2f))
        assertEquals(duration, featuredTitleScrollMillis(1_290, 288, 1f))
        assertTrue(duration > HERO_ROTATION_INTERVAL_MS)
        assertTrue(featuredTitleScrollMillis(430, 396, 1f) < 1_000)
    }

    @Test fun veryLongTitlesPickUpSpeedAndCannotStallTheCarousel() {
        val medium = featuredTitleScrollMillis(620, 320, 1f)
        val long = featuredTitleScrollMillis(1_120, 320, 1f)
        assertTrue(long > medium)
        assertTrue(long < medium * 2.5)
        assertTrue(long in 6_500..7_500)
        assertEquals(HERO_TITLE_MAX_SCROLL_MS, featuredTitleScrollMillis(Int.MAX_VALUE, 320, 1f))
    }

    @Test fun englishHeroTitlesShrinkToAvoidMicroScrollAndUseReadableScrollSizeWhenVeryLong() {
        // Short title keeps full 35sp display size
        assertEquals(35, resolveArtworkTitleSizeSp(300, 410f, largeSp = 35, minFitSp = 21, scrollSp = 27))
        // Medium English title shrinks cleanly between 21..34sp so it fits statically without micro-scrolling
        assertEquals(26, resolveArtworkTitleSizeSp(540, 410f, largeSp = 35, minFitSp = 21, scrollSp = 27))
        assertEquals(21, resolveArtworkTitleSizeSp(675, 410f, largeSp = 35, minFitSp = 21, scrollSp = 27))
        // Very long light-novel title overflows even 21sp -> uses comfortable 27sp for brisk scrolling
        assertEquals(27, resolveArtworkTitleSizeSp(1_100, 410f, largeSp = 35, minFitSp = 21, scrollSp = 27))
        // Chinese keeps 29sp floor identically
        assertEquals(29, resolveArtworkTitleSizeSp(700, 410f, largeSp = 35, minFitSp = 29, scrollSp = 29))
        // Looping marquee accelerates for longer overflows
        assertEquals(40f, loopingMarqueeVelocityDp(40f, 0f), 0.01f)
        assertTrue(loopingMarqueeVelocityDp(40f, 320f) > 75f)
        assertEquals(96f, loopingMarqueeVelocityDp(40f, 2_000f), 0.01f)
    }

    @Test fun focusedEnglishCardDoesNotTreatPlaceholderAsPlotOrMaskFetchedSynopsis() {
        val pending = AnimeData("en:209709:63901", "", "Sirotan", sourceId = "english")
        val missing = "No English synopsis available."
        val old = pending.copy(description = missing)
        val ready = pending.copy(description = "Sirotan heads out with friends.")
        assertTrue(pending.needsHeroSynopsis())
        assertTrue(old.needsHeroSynopsis())
        assertFalse(ready.needsHeroSynopsis())
        assertEquals(ready.description, pending.homeSynopsis(ready.description, missing))
        assertEquals(ready.description, old.homeSynopsis(ready.description, missing))
        assertEquals(ready.description, ready.homeSynopsis("Older version"))
        assertEquals("", old.homeSynopsis(missing, missing))
        assertEquals("", old.homeSynopsis("中文故事", missing))
        val chinese = pending.copy(sourceId = "cycani", description = "中文故事")
        assertEquals("中文故事", chinese.homeSynopsis(null))
        assertEquals("中文新版本", chinese.homeSynopsis("中文新版本"))
        assertEquals(ready.description, chinese.homeSynopsis("中文故事", ready.description))
    }

    @Test fun englishPicksAreSeparateFromResumeAndCatalogEvenWhenRecommendationsAreUnavailable() {
        fun item(id: String) = AnimeData(id, "", id, sourceId = "english")
        val first = item("en:21087:30276")
        val second = item("en:97668:34134")
        val personal = listOf(NamedValue("Up next", listOf(first)))
        val catalog = listOf(NamedValue("Trending", listOf(second)), NamedValue("Movies", listOf(first)))
        fun rows(picks: List<AnimeData>) = homeShelves("For you", picks, emptyList(), emptyList(),
            personal, catalog, listOf(first, second), english = true)
        assertEquals(personal + catalog, rows(emptyList()))
        val ranked = rows(listOf(second, first, second))
        assertEquals(listOf("For you", "Up next", "Trending", "Movies"), ranked.map { it.name })
        assertEquals(listOf(second, first), ranked.first().value)
        assertEquals(personal + catalog, ranked.drop(1))
        val today = homeShelves("For you", emptyList(), listOf(first, second, first,
            first.copy(id = "195", sourceId = "cycani")), emptyList(), personal, catalog, emptyList(), english = true)
        assertEquals(listOf("Up next", "Airing today", "Trending", "Movies"), today.map { it.name })
        assertEquals(listOf(first, second), today[1].value)
    }

    @Test fun sharedTitlesDoNotEraseGuestRowsWhenListsArriveSeparately() {
        val item = AnimeData("7", "", "Series", imageUrl = "7.jpg", sourceId = "test")
        val one = listOf(item)
        val rows = homeShelves("為你推介", one + one, one, one, emptyList(), emptyList(), one)
        assertEquals(listOf("為你推介", "今日更新", "最新劇場版"), rows.map { it.name })
        assertTrue(rows.all { it.value == one })
    }

    @Test fun catalogCanFillMissingRowsWithoutLosingPersonalContent() {
        fun series(id: String) = listOf(AnimeData(id, "", id, imageUrl = "$id.jpg", sourceId = "test"))
        val rows = homeShelves("為你推介", emptyList(), emptyList(), emptyList(),
            listOf(NamedValue("繼續觀看", series("watch"))),
            listOf(NamedValue("今日更新", series("today")), NamedValue("劇場版", series("film"))), series("pick"))
        assertEquals(listOf("pick", "watch", "today", "film"), rows.map { it.value.single().id })
    }

    @Test
    fun blocksOnlyWhileTheFirstRenderableHomePayloadIsMissing() {
        assertTrue(shouldBlockForInitialHomeLoad(isLoading = true, hasDisplayData = false))
        assertFalse(shouldBlockForInitialHomeLoad(isLoading = true, hasDisplayData = true))
        assertFalse(shouldBlockForInitialHomeLoad(isLoading = false, hasDisplayData = false))
    }

    @Test
    fun firstHomePayloadAppearsWithoutAnInvisibleEntranceFrame() {
        assertTrue(shouldSkipHomeContentEntrance(reducedMotion = false, contentEntranceVersion = 0))
        assertTrue(shouldSkipHomeContentEntrance(reducedMotion = true, contentEntranceVersion = 1))
        assertFalse(shouldSkipHomeContentEntrance(reducedMotion = false, contentEntranceVersion = 1))
    }

    @Test
    fun publishesOnlyTheLatestHomeRequestForTheCurrentSource() {
        assertTrue(shouldPublishHomeLoadResult(2L, 2L, "source-b", "source-b"))
        assertFalse(shouldPublishHomeLoadResult(1L, 2L, "source-b", "source-b"))
        assertFalse(shouldPublishHomeLoadResult(2L, 2L, "source-a", "source-b"))
    }

    @Test
    fun progressivePayloadPublishesOnlyForAnEmptyCurrentRequest() {
        assertTrue(
            shouldPublishProgressiveHomePayload(
                hasDisplayDataAtRequestStart = false,
                hasRenderableRows = true,
                requestGeneration = 2L,
                activeGeneration = 2L,
                requestSourceId = "source-b",
                currentSourceId = "source-b"
            )
        )
        assertFalse(
            shouldPublishProgressiveHomePayload(
                hasDisplayDataAtRequestStart = true,
                hasRenderableRows = true,
                requestGeneration = 2L,
                activeGeneration = 2L,
                requestSourceId = "source-b",
                currentSourceId = "source-b"
            )
        )
        assertFalse(
            shouldPublishProgressiveHomePayload(
                hasDisplayDataAtRequestStart = false,
                hasRenderableRows = false,
                requestGeneration = 2L,
                activeGeneration = 2L,
                requestSourceId = "source-b",
                currentSourceId = "source-b"
            )
        )
        assertFalse(
            shouldPublishProgressiveHomePayload(
                hasDisplayDataAtRequestStart = false,
                hasRenderableRows = true,
                requestGeneration = 1L,
                activeGeneration = 2L,
                requestSourceId = "source-a",
                currentSourceId = "source-b"
            )
        )
    }

    @Test
    fun hidesJapaneseSynopsisUntilLocalizedCopyIsReady() {
        assertEquals("", resolveHeroDescription("これは日本語のあらすじです", null))
        assertEquals(
            "這是已預先載入的繁體中文簡介",
            resolveHeroDescription(
                "これは日本語のあらすじです",
                "這是已預先載入的繁體中文簡介"
            )
        )
    }

    @Test
    fun keepsReadyChineseSynopsisWithoutWaitingForCache() {
        assertEquals(
            "已經是中文的作品簡介",
            resolveHeroDescription("已經是中文的作品簡介", null)
        )
        assertFalse("已經是中文的作品簡介".requiresLocalizedHeroSynopsis())
        assertTrue("これは日本語のあらすじです".requiresLocalizedHeroSynopsis())
    }

    @Test
    fun wrapsHeroButDoesNotWrapVerticalRows() {
        assertEquals(0, nextHeroIndex(currentIndex = 6, delta = 1, itemCount = 7))
        assertEquals(6, nextHeroIndex(currentIndex = 0, delta = -1, itemCount = 7))
        assertEquals(2, nextHomeRowIndex(currentIndex = 1, delta = 1, rowCount = 4))
        assertNull(nextHomeRowIndex(currentIndex = 0, delta = -1, rowCount = 4))
    }

    @Test
    fun restoresEachRowsOwnValidSelection() {
        assertEquals(3, restoredHomeRowSelection(savedIndex = 3, itemCount = 6))
        assertEquals(0, restoredHomeRowSelection(savedIndex = 9, itemCount = 6))
        assertEquals(0, restoredHomeRowSelection(savedIndex = null, itemCount = 6))
    }

    @Test
    fun favoritesRowStopsAtItsRealEdgesWithoutRepeatingItems() {
        assertFalse(homeRowShouldLoop(itemCount = 2))
        assertFalse(homeRowShouldLoop(itemCount = 5))
        assertTrue(homeRowShouldLoop(itemCount = 6))

        assertEquals(0, moveFiniteHomeRowSelection(currentIndex = 0, delta = -1, itemCount = 2))
        assertEquals(1, moveFiniteHomeRowSelection(currentIndex = 0, delta = 1, itemCount = 2))
        assertEquals(1, moveFiniteHomeRowSelection(currentIndex = 1, delta = 1, itemCount = 2))
    }

    @Test
    fun virtualRowKeysStayUniqueAcrossCopiesAndSources() {
        assertEquals("12:source-a:anime", homeRowVirtualItemKey(12, "source-a", "anime"))
        assertTrue(
            homeRowVirtualItemKey(12, "source-a", "anime") !=
                homeRowVirtualItemKey(13, "source-a", "anime")
        )
        assertTrue(
            homeRowVirtualItemKey(12, "source-a", "anime") !=
                homeRowVirtualItemKey(12, "source-b", "anime")
        )
    }

    @Test
    fun staleCardFocusCannotPublishAfterLeavingItsRow() {
        assertTrue(shouldPublishFocusedHomeCard(eventRowIndex = 0, focusedRowIndex = 0))
        assertFalse(shouldPublishFocusedHomeCard(eventRowIndex = 0, focusedRowIndex = null))
        assertFalse(shouldPublishFocusedHomeCard(eventRowIndex = 0, focusedRowIndex = 1))
    }

    @Test
    fun rowFocusStillUpdatesLayoutWhenAutoPreviewIsDisabled() {
        assertEquals(
            HomeRowFocusBehavior(notifySelection = true, dimAfterDelay = false),
            homeRowFocusBehavior(rowFocused = true, previewEnabled = false)
        )
        assertEquals(
            HomeRowFocusBehavior(notifySelection = true, dimAfterDelay = true),
            homeRowFocusBehavior(rowFocused = true, previewEnabled = true)
        )
        assertEquals(
            HomeRowFocusBehavior(notifySelection = false, dimAfterDelay = false),
            homeRowFocusBehavior(rowFocused = false, previewEnabled = true)
        )
    }

    @Test
    fun resumesRotationOnlyAfterManualHeroInteractionAndOutsideRows() {
        assertTrue(shouldResumeHeroRotation(manualInteractionCount = 1, focusedRowIndex = null))
        assertFalse(shouldResumeHeroRotation(manualInteractionCount = 0, focusedRowIndex = null))
        assertFalse(shouldResumeHeroRotation(manualInteractionCount = 1, focusedRowIndex = 0))
    }

    @Test
    fun prefetchesUniquePostersWithinABoundedBudget() {
        fun anime(id: String, imageUrl: String) = AnimeData(
            id = id,
            url = "https://example.test/$id",
            title = id,
            imageUrl = imageUrl,
            sourceId = "test"
        )

        assertEquals(
            listOf("hero.jpg", "row-a.jpg", "row-b.jpg"),
            homePosterPrefetchUrls(
                featured = listOf(anime("hero", "hero.jpg")),
                rows = listOf(
                    listOf(anime("duplicate", "hero.jpg"), anime("a", "row-a.jpg")),
                    listOf(anime("b", "row-b.jpg"), anime("c", "row-c.jpg"))
                ),
                maxItems = 3
            )
        )
    }

    @Test
    fun welcomeBackdropSelectsRecentAnimeWithMatchingPostersWithinItsLimit() {
        fun anime(id: String, imageUrl: String) = AnimeData(
            id = id,
            url = "https://example.test/$id",
            title = id,
            imageUrl = imageUrl,
            sourceId = "test"
        )
        val selected = welcomeBackdropAnime(
            rows = listOf(
                listOf(
                    anime("a", "a.jpg"),
                    anime("duplicate", "a.jpg"),
                    anime("blank", "")
                ),
                (1..10).map { anime("item-$it", "item-$it.jpg") }
            ),
            randomSeed = 42,
            maxItems = 5,
            candidateLimit = 8
        )

        assertEquals(
            selected,
            welcomeBackdropAnime(
                rows = listOf(
                    listOf(
                        anime("a", "a.jpg"),
                        anime("duplicate", "a.jpg"),
                        anime("blank", "")
                    ),
                    (1..10).map { anime("item-$it", "item-$it.jpg") }
                ),
                randomSeed = 42,
                maxItems = 5,
                candidateLimit = 8
            )
        )
        assertEquals(5, selected.size)
        assertEquals(selected.map(AnimeData::imageUrl).distinct(), selected.map(AnimeData::imageUrl))
        assertTrue(selected.all { it.id == it.title })
        assertTrue(selected.all {
            it.imageUrl == "a.jpg" ||
                it.imageUrl.removePrefix("item-").removeSuffix(".jpg").toInt() <= 7
        })
    }

    @Test
    fun welcomeBackdropSamplesAcrossRecentRowsAndRefreshesEverySixHours() {
        fun anime(row: Int, item: Int) = AnimeData(
            id = "$row-$item",
            url = "https://example.test/$row/$item",
            title = "$row-$item",
            imageUrl = "$row-$item.jpg",
            sourceId = "test"
        )
        val selected = welcomeBackdropAnime(
            rows = (0..8).map { row -> (0..5).map { item -> anime(row, item) } },
            randomSeed = 7,
            maxItems = 8,
            candidateLimit = 8
        )

        assertEquals((0..7).map { "$it-0" }.toSet(), selected.map(AnimeData::id).toSet())
        assertEquals(welcomeContentSeed(0L), welcomeContentSeed(WELCOME_CONTENT_REFRESH_INTERVAL_MS - 1))
        assertTrue(
            welcomeContentSeed(0L) != welcomeContentSeed(WELCOME_CONTENT_REFRESH_INTERVAL_MS)
        )
    }

    @Test
    fun welcomeUsesTheHighestScoredScheduleItemsAcrossAllDaysWithoutRepeats() {
        val week = (1..7).map { day ->
            (1..4).map { slot ->
                val id = 4 * (day - 1) + slot
                AnimeData("$id", "", "Series $id", imageUrl = "$id.jpg", sourceId = "test", rating = (id / 3.0).toString())
            }
        }
        val first = welcomeBackdropAnime(week + listOf(week.last()), 91)
        assertEquals(6, first.map { it.id }.toSet().size)
        assertTrue(first.all { it.id.toInt() >= 22 })
        assertTrue(first != welcomeBackdropAnime(week, 92))
        val nextSeason = listOf(week.first())
        assertTrue(welcomeBackdropAnime(nextSeason, 91).all { it in week.first() })
    }

    @Test
    fun featuredHomeItemsExcludesCompletedTitlesAndFallsBackOnlyWhenAllAreCompleted() {
        fun item(id: String) = AnimeData(id, "", "Anime $id", imageUrl = "$id.jpg", sourceId = "cycani")
        val rec = listOf(item("cw:1"), item("cw:2"), item("cw:3"), item("cw:4"))
        val updates = listOf(item("cw:5"), item("cw:6"), item("cw:7"))
        val movies = listOf(item("cw:8"), item("cw:9"))
        val pool = rec + updates + movies
        val featured = featuredHomeItems(
            recommendations = rec,
            updates = updates,
            movies = movies,
            pool = pool,
            completedIds = setOf("cycani:cw:1", "cw:5", "cw:8")
        )
        assertTrue(featured.none { it.id in setOf("cw:1", "cw:5", "cw:8") })
        assertEquals(listOf("cw:2", "cw:3", "cw:4", "cw:6", "cw:7", "cw:9").take(featured.size), featured.map { it.id })

        val allCompleted = featuredHomeItems(
            recommendations = listOf(item("cw:1")),
            updates = emptyList(),
            movies = emptyList(),
            pool = listOf(item("cw:1")),
            completedIds = setOf("cw:1")
        )
        assertEquals(listOf("cw:1"), allCompleted.map { it.id })
    }
}
