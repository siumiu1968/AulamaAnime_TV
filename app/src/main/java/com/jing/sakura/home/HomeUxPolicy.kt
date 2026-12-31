package com.jing.sakura.home

import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.EnglishCatalog
import com.jing.sakura.data.NamedValue
import com.jing.sakura.repo.EnglishSource
import kotlin.random.Random

internal const val HERO_ROTATION_INTERVAL_MS = 8_000L
internal const val HERO_MANUAL_RESUME_DELAY_MS = 12_000L
internal const val HERO_TITLE_END_PAUSE_MS = 1_250L
internal const val HERO_TITLE_MAX_SCROLL_MS = 30_000

/**
 * Pick the largest readable single-line title size that avoids awkward tiny scrolls.
 * When a title still overflows even at [minFitSp], fall back to [scrollSp] so a genuinely
 * long scrolling title stays comfortable to read from TV distance.
 */
internal fun resolveArtworkTitleSizeSp(
    measuredAtLargePx: Int,
    availablePx: Float,
    largeSp: Int,
    minFitSp: Int,
    scrollSp: Int = minFitSp
): Int {
    if (measuredAtLargePx <= 0 || !availablePx.isFinite() || availablePx <= 0f) return largeSp
    if (measuredAtLargePx <= availablePx) return largeSp
    val fit = kotlin.math.floor(largeSp * availablePx / measuredAtLargePx).toInt()
    if (fit >= minFitSp) return fit.coerceIn(minFitSp, largeSp)
    return scrollSp.coerceIn(minFitSp, largeSp)
}

/** Only the distance still off screen needs to move. Long titles accelerate smoothly so they never crawl. */
internal fun featuredTitleScrollMillis(textPx: Int, viewportPx: Int, density: Float): Int {
    if (viewportPx <= 0 || textPx <= viewportPx || !density.isFinite() || density <= 0f) return 0
    val distanceDp = (textPx - viewportPx) / density
    val speedDpPerSecond = (46f + distanceDp / 6.5f).coerceAtMost(118f)
    return kotlin.math.ceil(distanceDp * 1_000f / speedDpPerSecond).toInt().coerceIn(1, HERO_TITLE_MAX_SCROLL_MS)
}

internal fun loopingMarqueeVelocityDp(baseVelocityDp: Float, overflowDp: Float): Float {
    if (!overflowDp.isFinite() || overflowDp <= 0f) return baseVelocityDp
    return (baseVelocityDp + overflowDp / 8f).coerceAtMost(96f)
}
internal const val HOME_ROW_LOOP_MIN_ITEMS = 6
internal const val WELCOME_CONTENT_REFRESH_INTERVAL_MS = 6 * 60 * 60 * 1_000L
private const val WELCOME_RECENT_ROW_LIMIT = 8

internal fun shouldBlockForInitialHomeLoad(
    isLoading: Boolean,
    hasDisplayData: Boolean
): Boolean = isLoading && !hasDisplayData

internal fun shouldSkipHomeContentEntrance(
    reducedMotion: Boolean,
    contentEntranceVersion: Int
): Boolean = reducedMotion || contentEntranceVersion == 0

internal fun shouldPublishHomeLoadResult(
    requestGeneration: Long,
    activeGeneration: Long,
    requestSourceId: String,
    currentSourceId: String
): Boolean = requestGeneration == activeGeneration && requestSourceId == currentSourceId

internal fun shouldPublishProgressiveHomePayload(
    hasDisplayDataAtRequestStart: Boolean,
    hasRenderableRows: Boolean,
    requestGeneration: Long,
    activeGeneration: Long,
    requestSourceId: String,
    currentSourceId: String
): Boolean = !hasDisplayDataAtRequestStart &&
    hasRenderableRows &&
    shouldPublishHomeLoadResult(
        requestGeneration = requestGeneration,
        activeGeneration = activeGeneration,
        requestSourceId = requestSourceId,
        currentSourceId = currentSourceId
    )

internal fun nextHeroIndex(currentIndex: Int, delta: Int, itemCount: Int): Int {
    if (itemCount <= 0) return 0
    return (currentIndex + delta).floorMod(itemCount)
}

internal fun nextHomeRowIndex(currentIndex: Int, delta: Int, rowCount: Int): Int? {
    if (rowCount <= 0) return null
    return (currentIndex + delta).takeIf { it in 0 until rowCount }
}

internal fun restoredHomeRowSelection(savedIndex: Int?, itemCount: Int): Int {
    if (itemCount <= 0) return 0
    return savedIndex?.takeIf { it in 0 until itemCount } ?: 0
}

internal fun homeRowShouldLoop(itemCount: Int): Boolean =
    itemCount >= HOME_ROW_LOOP_MIN_ITEMS

internal fun homeRowVirtualItemKey(
    virtualIndex: Int,
    sourceId: String,
    animeId: String
): String = "$virtualIndex:$sourceId:$animeId"

internal fun shouldPublishFocusedHomeCard(
    eventRowIndex: Int,
    focusedRowIndex: Int?
): Boolean = eventRowIndex == focusedRowIndex

internal data class HomeRowFocusBehavior(
    val notifySelection: Boolean,
    val dimAfterDelay: Boolean
)

internal fun homeRowFocusBehavior(
    rowFocused: Boolean,
    previewEnabled: Boolean
): HomeRowFocusBehavior = HomeRowFocusBehavior(
    notifySelection = rowFocused,
    dimAfterDelay = rowFocused && previewEnabled
)

internal fun moveFiniteHomeRowSelection(
    currentIndex: Int,
    delta: Int,
    itemCount: Int
): Int {
    if (itemCount <= 0) return 0
    return (currentIndex + delta).coerceIn(0, itemCount - 1)
}

internal fun shouldResumeHeroRotation(
    manualInteractionCount: Int,
    focusedRowIndex: Int?
): Boolean = manualInteractionCount > 0 && focusedRowIndex == null

internal fun AnimeData.cachedHeroSynopsis(value: String?): String =
    if (sourceId == EnglishSource.ID) EnglishCatalog.usableSynopsis(value).orEmpty()
    else resolveHeroDescription("", value)

internal fun AnimeData.homeSynopsis(cached: String?, translated: String? = null): String {
    if (sourceId == EnglishSource.ID) {
        return EnglishCatalog.usableSynopsis(description) ?: cachedHeroSynopsis(cached)
    }
    if (translated != null) return EnglishCatalog.usableSynopsis(translated).orEmpty()
    return resolveHeroDescription(description, cached)
}

internal fun AnimeData.needsHeroSynopsis(): Boolean =
    if (sourceId == EnglishSource.ID) EnglishCatalog.usableSynopsis(description) == null
    else description.requiresLocalizedHeroSynopsis()

internal fun resolveHeroDescription(original: String, cachedLocalized: String?): String {
    val localized = cachedLocalized.orEmpty().trim()
    if (localized.isNotBlank() && !localized.requiresLocalizedHeroSynopsis()) {
        return localized
    }
    return original.trim().takeUnless(String::requiresLocalizedHeroSynopsis).orEmpty()
}

internal fun String.requiresLocalizedHeroSynopsis(): Boolean {
    if (isBlank()) return true
    val kanaCount = count { char ->
        char in '\u3040'..'\u30ff' ||
            char in '\u31f0'..'\u31ff' ||
            char in '\uff66'..'\uff9f'
    }
    if (kanaCount == 0) return false
    val letterCount = count(Char::isLetter).coerceAtLeast(1)
    return kanaCount >= 4 && kanaCount * 5 >= letterCount
}

internal fun homeSynopsisKey(sourceId: String, animeId: String): String =
    "synopsis_${sourceId.trim()}_${animeId.trim()}"

internal fun homeDescriptionKey(anime: AnimeData): String =
    homeSynopsisKey(anime.sourceId, anime.id)

internal fun homePosterPrefetchUrls(
    featured: List<AnimeData>,
    rows: List<List<AnimeData>>,
    maxItems: Int = 28
): List<String> {
    if (maxItems <= 0) return emptyList()
    return sequence {
        yieldAll(featured)
        rows.forEach { yieldAll(it) }
    }
        .map(AnimeData::imageUrl)
        .map(String::trim)
        .filter(String::isNotBlank)
        .distinct()
        .take(maxItems)
        .toList()
}

internal fun welcomeBackdropAnime(
    rows: List<List<AnimeData>>,
    randomSeed: Int,
    maxItems: Int = 6,
    candidateLimit: Int = 12
): List<AnimeData> {
    if (maxItems <= 0 || candidateLimit <= 0) return emptyList()
    // Only the current schedule is eligible. Pool the best-rated titles across all seven days.
    val rated = rows.flatten().filter { it.imageUrl.isNotBlank() && it.title.isNotBlank() }
        .sortedByDescending { it.rating.toDoubleOrNull() ?: 0.0 }
        .distinctBy { it.id }
        .distinctBy { it.imageUrl.trim() }
        .filter { (it.rating.toDoubleOrNull() ?: 0.0) > 0.0 }
    if (rated.size >= 2) {
        val poolSize = maxOf(maxItems, (rated.size + 3) / 4).coerceAtMost(candidateLimit)
        return rated.take(poolSize).shuffled(Random(randomSeed)).take(maxItems)
    }
    // New seasons may not yet have scores. Sample across the week until ratings arrive.
    val candidates = ArrayList<AnimeData>(candidateLimit)
    val seenImageUrls = HashSet<String>(candidateLimit)

    fun collectRoundRobin(sourceRows: List<List<AnimeData>>) {
        val maxRowSize = sourceRows.maxOfOrNull(List<AnimeData>::size) ?: return
        for (itemIndex in 0 until maxRowSize) {
            for (row in sourceRows) {
                val anime = row.getOrNull(itemIndex) ?: continue
                val imageUrl = anime.imageUrl.trim()
                if (imageUrl.isBlank() || !seenImageUrls.add(imageUrl)) continue
                candidates += anime.copy(imageUrl = imageUrl)
                if (candidates.size >= candidateLimit) return
            }
        }
    }

    val populatedRows = rows.filter(List<AnimeData>::isNotEmpty)
    collectRoundRobin(populatedRows.take(WELCOME_RECENT_ROW_LIMIT))
    if (candidates.size < candidateLimit) collectRoundRobin(populatedRows)
    candidates.shuffle(Random(randomSeed))
    return candidates.take(maxItems)
}

internal fun welcomeContentSeed(nowMillis: Long): Int =
    (nowMillis / WELCOME_CONTENT_REFRESH_INTERVAL_MS).hashCode()

private fun Int.floorMod(divisor: Int): Int = ((this % divisor) + divisor) % divisor

// Rows are independent. An update can also be a pick or the featured title.
internal fun featuredHomeItems(
    recommendations: List<AnimeData>,
    updates: List<AnimeData>,
    movies: List<AnimeData>,
    pool: List<AnimeData>,
    completedIds: Set<String> = emptySet()
): List<AnimeData> {
    val count = minOf(7, maxOf(1, pool.size / 2))
    val normalizedCompleted = if (completedIds.isEmpty()) emptySet()
    else completedIds.mapTo(HashSet(completedIds.size), ::animeIdentity)
    fun unwatched(list: List<AnimeData>) =
        if (normalizedCompleted.isEmpty()) list else list.filterNot { animeIdentity(it.id) in normalizedCompleted }
    val filtered = (unwatched(recommendations).take(3) + unwatched(updates).take(2) +
        unwatched(movies).take(2) + unwatched(pool)).distinctBy { it.id }
    if (filtered.isNotEmpty()) return filtered.take(count)
    return (recommendations.take(3) + updates.take(2) + movies.take(2) + pool).distinctBy { it.id }.take(count)
}

internal fun homeShelves(
    picks: String, recommendations: List<AnimeData>, updates: List<AnimeData>, films: List<AnimeData>,
    personal: List<NamedValue<List<AnimeData>>>, catalog: List<NamedValue<List<AnimeData>>>, pool: List<AnimeData>,
    english: Boolean = false
): List<NamedValue<List<AnimeData>>> = buildList {
    fun shelf(title: String, data: List<AnimeData>) {
        if (data.isNotEmpty() && none { it.name == title }) add(NamedValue(title, data.distinctBy { it.id }))
    }
    shelf(picks, if (english) recommendations else recommendations.ifEmpty { pool })
    personal.forEach { shelf(it.name, it.value) }
    if (english) {
        shelf("Airing today", updates.filter { it.sourceId == "english" })
        catalog.forEach { shelf(it.name, it.value) }
        return@buildList
    }
    shelf("今日更新", updates.ifEmpty {
        val today = (java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
        val day = "一二三四五六日"[today]
        catalog.firstOrNull { it.name in listOf("今日更新","週$day","周$day","星期$day") }?.value.orEmpty()
    })
    shelf("最新劇場版", films.ifEmpty {
        catalog.firstOrNull { row -> listOf("劇場","剧场","電影","电影").any { it in row.name } }?.value.orEmpty()
    })
}
