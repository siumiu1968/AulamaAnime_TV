package com.jing.sakura.home

// Keep a brief guard against key repeats even with the shortest dwell.
internal const val PREVIEW_PREPARE_DELAY_MS = 120L
internal const val PREVIEW_DIM_DELAY_MS = 4_400L
internal const val PREVIEW_START_AFTER_DIM_DELAY_MS = 600L

// Allow for source lookup, buffering and the first decoded frame on slower connections.
internal const val PREVIEW_PRELOAD_WINDOW_MS = 7_000L

internal enum class PreviewTimer(val key: String, val defaultMs: Long, val values: LongProgression) {
    Focus("preview_focus_ms", PREVIEW_DIM_DELAY_MS + PREVIEW_START_AFTER_DIM_DELAY_MS, 3_000L..30_000L step 1_000L),
    // Leave room for the dwell and buffering before even the shortest TV idle timeout (5 min).
    AutoEnter("preview_auto_enter_ms", 60_000L, 15_000L..180_000L step 5_000L);

    fun adjust(currentMs: Long, steps: Int): Long =
        (currentMs + values.step * steps).coerceIn(values.first, values.last)
}

internal fun previewDimDelayMs(dwellMs: Long): Long =
    (dwellMs - PREVIEW_START_AFTER_DIM_DELAY_MS).coerceAtLeast(PREVIEW_PREPARE_DELAY_MS)

internal suspend fun runPreviewFocusDwell(
    prepare: () -> Unit,
    dim: () -> Unit,
    arm: () -> Unit,
    dwellMs: Long = PreviewTimer.Focus.defaultMs,
    wait: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }
) {
    // Cap preloading on longer waits and avoid network calls while the remote is repeating.
    val prepareAt = (dwellMs - PREVIEW_PRELOAD_WINDOW_MS).coerceAtLeast(PREVIEW_PREPARE_DELAY_MS)
    val dimAt = previewDimDelayMs(dwellMs)
    wait(prepareAt)
    prepare()
    wait(dimAt - prepareAt)
    dim()
    wait(dwellMs - dimAt)
    arm()
}

internal fun shouldStartPreview(
    scheduledSession: Int,
    currentSession: Int,
    isScreenResumed: Boolean,
    hasFocusedContent: Boolean,
    previewEnabled: Boolean
): Boolean = previewEnabled &&
    scheduledSession == currentSession &&
    isScreenResumed &&
    hasFocusedContent

internal fun isHomePreviewPlaybackActive(
    previewEnabled: Boolean,
    isScreenResumed: Boolean,
    hasFocusedRow: Boolean,
    previewArmed: Boolean,
    firstFrameReady: Boolean,
    readyAnimeId: String?,
    readySourceId: String?,
    focusedAnimeId: String?,
    focusedSourceId: String?
): Boolean = isPreviewPlaybackActive(
    previewEnabled = previewEnabled,
    isScreenResumed = isScreenResumed,
    hasFocusedContent = hasFocusedRow,
    previewArmed = previewArmed,
    firstFrameReady = firstFrameReady,
    readyAnimeId = readyAnimeId,
    readySourceId = readySourceId,
    focusedAnimeId = focusedAnimeId,
    focusedSourceId = focusedSourceId
)

internal fun isPreviewPlaybackActive(
    previewEnabled: Boolean,
    isScreenResumed: Boolean,
    hasFocusedContent: Boolean,
    previewArmed: Boolean,
    firstFrameReady: Boolean,
    readyAnimeId: String?,
    readySourceId: String?,
    focusedAnimeId: String?,
    focusedSourceId: String?
): Boolean = previewEnabled &&
    isScreenResumed &&
    hasFocusedContent &&
    previewArmed &&
    firstFrameReady &&
    !readyAnimeId.isNullOrBlank() &&
    !readySourceId.isNullOrBlank() &&
    readyAnimeId == focusedAnimeId &&
    readySourceId == focusedSourceId

internal fun shouldRetryPreviewLoad(
    failedKey: String?,
    currentKey: String?,
    retryCount: Int,
    maxRetryCount: Int = 1
): Boolean = !failedKey.isNullOrBlank() &&
    failedKey == currentKey &&
    retryCount < maxRetryCount

internal fun previewCardAlpha(
    rowFocused: Boolean,
    selected: Boolean,
    dimUnselected: Boolean,
    previewActive: Boolean,
    previewEnabled: Boolean,
    unfocused: Float = 1f
): Float = when {
    !rowFocused -> unfocused
    selected || !previewEnabled -> 1f
    previewActive -> 0f
    dimUnselected -> .24f
    else -> .86f
}
