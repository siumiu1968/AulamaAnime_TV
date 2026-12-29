package com.jing.sakura.detail

import com.jing.sakura.TvOptions
import android.util.Log
import androidx.annotation.MainThread
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jing.sakura.auth.AnimeRatingPayload
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.historyKey
import com.jing.sakura.auth.FavoritePayload
import com.jing.sakura.auth.GuestLibraryStore
import com.jing.sakura.auth.TvHistoryItem
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.Resource
import com.jing.sakura.home.HeroPreviewSpec
import com.jing.sakura.home.HeroPreviewState
import com.jing.sakura.home.previewEpisode
import com.jing.sakura.home.previewSpec
import com.jing.sakura.history.toPreviewHistory
import com.jing.sakura.http.preferredPosterUrl
import com.jing.sakura.player.NavigateToPlayerArg
import com.jing.sakura.player.EnglishStream
import com.jing.sakura.player.PlaybackSourceFallbackPolicy
import com.jing.sakura.player.resolveEpisode
import com.jing.sakura.player.PlaybackCompletionPolicy
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.selectNonJapaneseSynopsis
import com.jing.sakura.repo.shouldFetchSynopsisEnrichment
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.room.VideoHistoryDao
import com.jing.sakura.room.VideoHistoryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

private const val DETAIL_REVISION_TIMEOUT_MS = 2_500L
private const val SERIES_STATUS_REFRESH_MS = 120_000L

class DetailPageViewModel constructor(
    val animeId: String,
    private val repository: WebPageRepository,
    private val videoHistoryDao: VideoHistoryDao,
    private val authRepository: AulamaAuthRepository,
    private val guestLibraryStore: GuestLibraryStore,
    val sourceId: String,
    private val detailCache: DetailPageCache,
    private val expectedEpisodes: Int = 0,
    private val initialImageUrl: String = ""
) : ViewModel() {

    private val historyOwner = authRepository.session.value.historyKey
    private var _detailPageData = MutableStateFlow<Resource<AnimeDetailPageData>>(
        detailCache.peek(sourceId, animeId)?.takeUnless { it.isBehind(expectedEpisodes) }
            ?.let { Resource.Success(it.detail.withCardPoster(initialImageUrl)) } ?: Resource.Loading
    )

    val detailPageData: StateFlow<Resource<AnimeDetailPageData>>
        get() = _detailPageData

    private var _latestProgress = MutableStateFlow<Resource<VideoHistoryEntity>>(Resource.Loading)

    val latestProgress: StateFlow<Resource<VideoHistoryEntity>>
        get() = _latestProgress

    private var loadDataJob: Job? = null
    private var freshSeriesStatus = false
    private var detailWasVisible = false
    private var historyRefreshJob: Job? = null

    private val _episodeProgress = MutableStateFlow<Map<Int, Float>>(emptyMap())
    /** Watched fraction per episode number, for the progress fill on each episode tile. */
    val episodeProgress: StateFlow<Map<Int, Float>> = _episodeProgress
    @Volatile
    private var remoteHistoryItem: TvHistoryItem? = null

    private val _ratingState = MutableStateFlow(DetailRatingState())
    private var ratingLoad: Job? = null
    val ratingState: StateFlow<DetailRatingState> = _ratingState

    private val _favoriteUiState = MutableStateFlow(FavoriteUiState())
    val favoriteUiState: StateFlow<FavoriteUiState> = _favoriteUiState

    private val favoriteErrorChannel = Channel<String>(Channel.BUFFERED)
    val favoriteErrors = favoriteErrorChannel.receiveAsFlow()

    private var favoriteJob: Job? = null

    private val _relatedDescriptions = MutableStateFlow<Map<String, String>>(emptyMap())
    val relatedDescriptions: StateFlow<Map<String, String>> = _relatedDescriptions
    private val requestedRelatedDescriptions =
        Collections.synchronizedSet(mutableSetOf<String>())

    private val _relatedPreviewState = MutableStateFlow<HeroPreviewState>(HeroPreviewState.Idle)
    val relatedPreviewState: StateFlow<HeroPreviewState> = _relatedPreviewState
    private var relatedPreviewJob: Job? = null
    private var relatedPreviewRequestKey: String? = null
    private val relatedPreviewOwnership = DetailRelatedPreviewRequestOwnership()

    init {
        loadData()
        loadFavoriteState()
        loadRating()
    }

    fun loadData() {
        loadDataJob?.cancel()
        freshSeriesStatus = false
        loadDataJob = viewModelScope.launch(Dispatchers.IO) {
            val startedAt = System.nanoTime()
            val cached = detailCache.get(sourceId, animeId)
            val needsCoreRefresh = cached == null || cached.isBehind(expectedEpisodes)
            var visibleData = if (cached?.isBehind(expectedEpisodes) == true) null
                else cached?.detail?.withCardPoster(initialImageUrl) ?: _detailPageData.value.getOrNull()
            if (visibleData != null) _detailPageData.emit(Resource.Success(visibleData))
            else _detailPageData.emit(Resource.Loading)
            _latestProgress.emit(Resource.Loading)
            try {
                val localHistoryJob = async {
                    videoHistoryDao.queryLastHistoryOfAnimeId(historyOwner, animeId, sourceId)
                }
                launch {
                    localHistoryJob.await()?.let {
                        _latestProgress.emit(Resource.Success(it))
                    }
                }
                val cloudHistoryJob = async {
                    if (authRepository.session.value == null) {
                        null
                    } else {
                        runCatching { authRepository.fetchTvHistoryItem(animeId) }.getOrNull()
                    }
                }
                val cloudDetailJob = async {
                    when {
                        cached?.needsEnrichment(System.currentTimeMillis()) == false -> null
                        sourceId == EnglishSource.ID -> authRepository.fetchEnglishRelated(animeId)
                        authRepository.session.value == null && !authRepository.trialActive -> null
                        else -> runCatching { authRepository.fetchTvAnimeDetail(animeId) }.getOrNull()
                            ?.takeIf { it.catalogItem != null }
                    }
                }
                val revisionJob = if (sourceId == CycaniSource.SOURCE_ID &&
                    (authRepository.session.value != null || authRepository.trialActive)
                ) {
                    async {
                        withTimeoutOrNull(DETAIL_REVISION_TIMEOUT_MS) {
                            runCatching { authRepository.fetchDetailRevision(animeId) }
                                .onFailure { if (it is CancellationException) throw it }
                                .getOrNull()
                        }
                    }
                } else null
                val freshSourceData = if (needsCoreRefresh) repository.fetchDetailPage(animeId, sourceId)
                    else checkNotNull(cached).detail
                freshSeriesStatus = needsCoreRefresh && sourceId == CycaniSource.SOURCE_ID &&
                    freshSourceData.seriesFinished != null
                val coreCheckedAt = if (needsCoreRefresh) System.currentTimeMillis() else checkNotNull(cached).savedAt
                val merged = cached?.mergeCore(freshSourceData, sourceId) ?: freshSourceData
                val sourceData = if (needsCoreRefresh) merged.copy(
                    imageUrl = preferredPosterUrl(merged.imageUrl, initialImageUrl)
                ) else merged.withCardPoster(initialImageUrl)
                val localHistory = localHistoryJob.await()
                if (needsCoreRefresh || sourceData.imageUrl != cached?.detail?.imageUrl) {
                    detailCache.put(sourceId, sourceData, cached?.enrichedAt ?: 0L, coreCheckedAt, cached?.revision)
                }
                if (visibleData == null) {
                    // Let the first artwork loading screen settle; cached visits skip it entirely.
                    delay((450L - (System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(0L))
                }
                visibleData = sourceData
                _detailPageData.emit(
                    Resource.Success(
                        sourceData.copy(lastPlayEpisodePosition = sourceData.positionFor(localHistory?.episodeId))
                    )
                )
                refreshEpisodeProgress()
                // Watch state is independent of the slower public recommendation enrichment.
                val history = applyCloudHistory(sourceData, cloudHistoryJob.await())
                val cloudDetail = cloudDetailJob.await()
                val cloudFinished = cloudDetail?.completion?.detailFinished()
                if (cloudFinished != null) freshSeriesStatus = true
                val enrichedAt = if (cloudDetail != null && cloudDetail.related.isNotEmpty()) {
                    System.currentTimeMillis()
                } else {
                    cached?.enrichedAt ?: 0L
                }
                val data = if (cloudDetail == null) sourceData else sourceData.copy(
                    seriesFinished = cloudFinished ?: sourceData.seriesFinished,
                    imageUrl = preferredPosterUrl(sourceData.imageUrl, cloudDetail.catalogItem?.imageUrl.orEmpty()),
                    otherAnimeList = if (sourceId == EnglishSource.ID) cloudDetail.related else mergeRelatedAnime(
                        cloud = cloudDetail.related,
                        source = if (cloudDetail.related.isEmpty()) sourceData.otherAnimeList
                            else if (needsCoreRefresh) freshSourceData.otherAnimeList else emptyList(),
                        fallbackSourceId = sourceId
                    )
                )
                if (cloudDetail != null) {
                    detailCache.put(sourceId, data, enrichedAt, coreCheckedAt, cached?.revision)
                }
                visibleData = data
                _detailPageData.emit(Resource.Success(data.copy(
                    lastPlayEpisodePosition = data.positionFor(history?.episodeId)
                )))
                val remoteRevision = revisionJob?.await()
                if (!remoteRevision.isNullOrBlank()) {
                    if (needsCoreRefresh) {
                        detailCache.put(sourceId, data, enrichedAt, coreCheckedAt, remoteRevision)
                    } else if (cached?.isStaleRevision(remoteRevision) == true) {
                        val refreshedCore = runCatching { repository.fetchDetailPage(animeId, sourceId) }
                            .onFailure { if (it is CancellationException) throw it }
                            .getOrNull()
                        if (refreshedCore != null) {
                            if (refreshedCore.seriesFinished != null) freshSeriesStatus = true
                            val refreshedAt = System.currentTimeMillis()
                            val refreshed = refreshedCore.copy(
                                seriesFinished = refreshedCore.seriesFinished ?: data.seriesFinished,
                                imageUrl = preferredPosterUrl(refreshedCore.imageUrl, data.imageUrl),
                                otherAnimeList = mergeRelatedAnime(data.otherAnimeList, refreshedCore.otherAnimeList, sourceId)
                            )
                            detailCache.put(sourceId, refreshed, enrichedAt, refreshedAt, remoteRevision)
                            visibleData = refreshed
                            _detailPageData.emit(Resource.Success(refreshed.copy(
                                lastPlayEpisodePosition = refreshed.positionFor(history?.episodeId)
                            )))
                            refreshEpisodeProgress()
                        }
                    }
                }
            } catch (ex: Exception) {
                if (ex is CancellationException) {
                    throw ex
                }
                Log.e("homepage", "请求数据失败", ex)

                val message = "請求資料失敗：" + ex.message
                if (visibleData == null) _detailPageData.emit(Resource.Error(message))
            }
        }
    }

    /** Owned by the visible detail screen. The catalogue can end a season without changing its revision. */
    internal suspend fun observeSeriesStatus() {
        if (sourceId != CycaniSource.SOURCE_ID && sourceId != EnglishSource.ID) return
        val initialLoad = loadDataJob ?: return
        // A viewer can start playback while recommendations are still loading.
        val returning = detailWasVisible
        detailWasVisible = true
        initialLoad.join()
        var checkNow = returning || !freshSeriesStatus
        while (initialLoad === loadDataJob) {
            val data = _detailPageData.value.getOrNull() ?: return
            if (checkNow) {
                val finished = authRepository.fetchSeriesCompletion(animeId)?.detailFinished()
                if (initialLoad !== loadDataJob) return
                if (finished != null && finished != data.seriesFinished) {
                    _detailPageData.value = Resource.Success(data.copy(seriesFinished = finished))
                    withContext(Dispatchers.IO) {
                        detailCache.updateSeriesFinished(sourceId, animeId, finished)
                    }
                }
            }
            if (_detailPageData.value.getOrNull()?.seriesFinished == true) return
            delay(SERIES_STATUS_REFRESH_MS)
            checkNow = true
        }
    }

    fun loadRelatedDescription(anime: AnimeData) {
        val key = relatedAnimeKey(anime, sourceId)
        if (
            !shouldFetchSynopsisEnrichment(anime.description) ||
            !_relatedDescriptions.value[key].isNullOrBlank() ||
            !requestedRelatedDescriptions.add(key)
        ) {
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val relatedSourceId = anime.sourceId.ifBlank { sourceId }
            val description = selectNonJapaneseSynopsis(runCatching {
                detailCache.get(relatedSourceId, anime.id)?.detail?.description
                    ?: repository.fetchDetailPage(anime.id, relatedSourceId).also {
                        detailCache.put(relatedSourceId, it)
                    }.description
            }.onFailure { if (it is CancellationException) throw it }.getOrNull())

            if (description.isNotBlank()) {
                _relatedDescriptions.value = _relatedDescriptions.value + (key to description)
            } else {
                requestedRelatedDescriptions.remove(key)
            }
        }
    }

    @MainThread
    internal fun samePlaybackOwner() = authRepository.session.value.historyKey == historyOwner

    internal suspend fun resolveForWarmup(id: String, episode: com.jing.sakura.data.AnimePlayListEpisode) =
        if (samePlaybackOwner()) repository.resolveEpisode(videoHistoryDao, historyOwner, sourceId, id, episode)
            .getOrNull()?.takeIf { samePlaybackOwner() } else null

    @MainThread
    fun prepareRelatedPreview(anime: AnimeData) {
        val relatedSourceId = anime.sourceId.ifBlank { sourceId }
        if (anime.id.isBlank() || relatedSourceId.isBlank()) {
            cancelRelatedPreview()
            return
        }
        val requestKey = "$relatedSourceId:${anime.id}"
        val currentState = _relatedPreviewState.value
        if (relatedPreviewRequestKey == requestKey && relatedPreviewJob?.isActive == true) return
        if (
            currentState is HeroPreviewState.Ready &&
            currentState.spec.navigateToPlayerArg.animeId == anime.id &&
            currentState.spec.navigateToPlayerArg.sourceId == relatedSourceId
        ) {
            return
        }

        val generation = relatedPreviewOwnership.startRequest()
        relatedPreviewJob?.cancel()
        relatedPreviewRequestKey = requestKey
        _relatedPreviewState.value = HeroPreviewState.Loading(requestKey)
        relatedPreviewJob = viewModelScope.launch {
            try {
                val spec = buildRelatedPreviewSpec(
                    anime = anime,
                    relatedSourceId = relatedSourceId,
                    requestKey = requestKey,
                    generation = generation
                )
                publishRelatedPreview(
                    generation = generation,
                    state = HeroPreviewState.Ready(spec)
                )
            } catch (exception: Exception) {
                if (exception is CancellationException) throw exception
                Log.e("related-preview", "準備相關動漫預覽失敗", exception)
                publishRelatedPreview(
                    generation = generation,
                    state = HeroPreviewState.Error(
                        requestKey = requestKey,
                        message = exception.message ?: "預覽影片載入失敗"
                    )
                )
            } finally {
                if (relatedPreviewOwnership.owns(generation)) {
                    relatedPreviewJob = null
                    relatedPreviewRequestKey = null
                }
            }
        }
    }

    @MainThread
    fun cancelRelatedPreview() {
        relatedPreviewOwnership.invalidate()
        relatedPreviewJob?.cancel()
        relatedPreviewJob = null
        relatedPreviewRequestKey = null
        _relatedPreviewState.value = HeroPreviewState.Idle
    }

    private fun publishRelatedPreview(generation: Long, state: HeroPreviewState) {
        if (relatedPreviewOwnership.owns(generation)) {
            _relatedPreviewState.value = state
        }
    }

    private suspend fun buildRelatedPreviewSpec(
        anime: AnimeData,
        relatedSourceId: String,
        requestKey: String,
        generation: Long
    ): HeroPreviewSpec = withContext(Dispatchers.IO) {
        val detail = repository.fetchDetailPage(anime.id, relatedSourceId)
        val selection = previewEpisode(detail, null, null, TvOptions.playbackLine)
            ?: throw RelatedPreviewPreparationException("未有可播放集數")
        try {
            repository.previewSpec(anime, detail, selection, requestKey, generation, sourceId = relatedSourceId)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw RelatedPreviewPreparationException(error.message ?: "預覽影片尚未準備好")
        }
    }

    fun fetchHistory() {
        if (favoriteJob?.isActive != true) loadFavoriteState()
        historyRefreshJob?.cancel()
        historyRefreshJob = viewModelScope.launch(Dispatchers.IO) {
            videoHistoryDao.queryLastHistoryOfAnimeId(historyOwner, animeId, sourceId)?.let {
                _latestProgress.emit(Resource.Success(it))
            }
            refreshEpisodeProgress()
            // Initial loading already has a parallel history request in flight.
            if (loadDataJob?.isActive == true || authRepository.session.value == null) return@launch
            val detail = _detailPageData.value.getOrNull() ?: return@launch
            val remote = runCatching { authRepository.fetchTvHistoryItem(animeId) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
            applyCloudHistory(detail, remote)
        }
    }

    private fun applyCloudHistory(detail: AnimeDetailPageData, remote: TvHistoryItem?): VideoHistoryEntity? {
        if (authRepository.session.value.historyKey != historyOwner) return null
        if (remote != null) remoteHistoryItem = remote
        val local = videoHistoryDao.queryLastHistoryOfAnimeId(historyOwner, animeId, sourceId)
        val mapped = remote?.toLocalHistory(detail)
        if (mapped != null && (local == null || mapped.updateTime >= local.updateTime && mapped != local)) {
            videoHistoryDao.saveHistory(mapped)
        }
        val latest = listOfNotNull(mapped, local).maxByOrNull(VideoHistoryEntity::updateTime)
        latest?.let { _latestProgress.value = Resource.Success(it) }
        refreshEpisodeProgress()
        return latest
    }

    private fun refreshEpisodeProgress() {
        _episodeProgress.value = buildEpisodeProgress(
            localHistory = videoHistoryDao.queryHistoryOfAnime(historyOwner, animeId, sourceId),
            remoteHistory = remoteHistoryItem
        )
    }

    internal fun loadRating(cacheOnly: Boolean = false) {
        val session = authRepository.session.value ?: return
        if (session.historyKey != historyOwner || ratingLoad?.isActive == true || _ratingState.value.saving) return
        if (!cacheOnly) _ratingState.value = DetailRatingState(available = true)
        ratingLoad = viewModelScope.launch {
            val score = runCatching {
                if (cacheOnly) {
                    val id = _detailPageData.value.getOrNull()?.animeId?.ifBlank { animeId } ?: return@launch
                    withContext(Dispatchers.IO) { detailCache.rating(session.account.email, id) }
                } else authRepository.fetchMyRating(animeId)
            }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
                ?: return@launch
            if (authRepository.session.value.historyKey == historyOwner) {
                _ratingState.value = _ratingState.value.copy(score = score)
            }
        }
    }

    /** Saves the viewer's stars to the same Aulama ID store the web and finale sheet use. */
    suspend fun saveRating(detail: AnimeDetailPageData, score: Int): Boolean {
        if (!_ratingState.value.available || _ratingState.value.saving || score !in 0..5 ||
            authRepository.session.value.historyKey != historyOwner) return false
        ratingLoad?.cancel()
        _ratingState.value = _ratingState.value.copy(saving = true)
        val favorite = detail.toFavoritePayload()
        val saved = withContext(Dispatchers.IO) {
            runCatching {
                if (score == 0) authRepository.deleteRating(detail.animeId.ifBlank { animeId }, historyOwner)
                else authRepository.saveRating(
                    AnimeRatingPayload(
                        animeId = detail.animeId.ifBlank { animeId },
                        animeTitle = detail.animeName,
                        poster = detail.imageUrl,
                        rating = score,
                        tags = favorite.tags,
                        year = favorite.year,
                        sourceRating = favorite.providerRating,
                        sourceTypeId = sourceId,
                        summary = detail.description
                    ), historyOwner
                )
            }.onFailure { if (it is CancellationException) throw it }.getOrDefault(false)
        }
        _ratingState.value = _ratingState.value.copy(
            score = if (saved) score else _ratingState.value.score,
            saving = false
        )
        return saved
    }

    fun toggleFavorite(detail: AnimeDetailPageData) {
        if (authRepository.session.value.historyKey != historyOwner) return
        val current = _favoriteUiState.value
        if (current.isLoading || current.isUpdating) return

        val shouldFavorite = !current.isFavorite
        _favoriteUiState.value = current.copy(isUpdating = true)
        favoriteJob = viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                if (historyOwner == com.jing.sakura.room.GUEST_HISTORY) {
                    if (shouldFavorite) {
                        guestLibraryStore.save(detail.toFavoritePayload())
                    } else {
                        guestLibraryStore.delete(detail.animeId, sourceId)
                    }
                } else {
                    if (shouldFavorite) {
                        authRepository.saveFavorite(detail.toFavoritePayload(), historyOwner)
                    } else {
                        authRepository.deleteFavorite(detail.animeId, historyOwner)
                    }
                }
            }
            if (authRepository.session.value.historyKey != historyOwner || repository.activeSourceId != sourceId) return@launch
            if (result.getOrDefault(false)) {
                _favoriteUiState.value = FavoriteUiState(
                    isFavorite = shouldFavorite,
                    isLoading = false,
                    isUpdating = false
                )
            } else {
                _favoriteUiState.value = current.copy(isUpdating = false)
                favoriteErrorChannel.send(
                    if (authRepository.session.value == null) {
                        "未能將收藏儲存到此裝置，請稍後再試"
                    } else {
                        "收藏更新失敗，請稍後再試"
                    }
                )
            }
        }
    }

    private fun loadFavoriteState() {
        favoriteJob?.cancel()
        favoriteJob = viewModelScope.launch(Dispatchers.IO) {
            if (authRepository.session.value.historyKey != historyOwner) return@launch
            if (authRepository.session.value == null) {
                _favoriteUiState.value = FavoriteUiState(
                    isFavorite = guestLibraryStore.contains(animeId, sourceId),
                    isLoading = false
                )
                return@launch
            }
            _favoriteUiState.value = FavoriteUiState(isLoading = true)
            runCatching { authRepository.fetchFavorites(sourceId) }
                .onSuccess { favorites ->
                    if (authRepository.session.value.historyKey != historyOwner || repository.activeSourceId != sourceId) return@launch
                    _favoriteUiState.value = FavoriteUiState(
                        isFavorite = favorites.any { it.id == animeId },
                        isLoading = false
                    )
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    if (authRepository.session.value.historyKey != historyOwner || repository.activeSourceId != sourceId) return@launch
                    _favoriteUiState.value = FavoriteUiState(isLoading = false)
                    favoriteErrorChannel.send("未能讀取收藏狀態，請稍後再試")
                }
        }
    }

    private fun AnimeDetailPageData.toFavoritePayload(): FavoritePayload {
        val tags = infoValue("類型", "类型")
            .split('、', ',', '，', '/', '|')
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
        val providerRating = infoValue("評分", "评分")
            .let { RATING_PATTERN.find(it)?.value?.toDoubleOrNull() }
            ?.coerceIn(0.0, 10.0)
            ?: 0.0
        return FavoritePayload(
            id = animeId,
            title = animeName,
            poster = imageUrl,
            tags = tags,
            year = infoValue("年份", "年"),
            summary = description,
            sourceTypeId = sourceId,
            providerRating = providerRating
        )
    }

    private fun AnimeDetailPageData.infoValue(vararg labels: String): String {
        val entry = infoList.firstOrNull { info ->
            labels.any { label ->
                info.trim().startsWith("$label：") || info.trim().startsWith("$label:")
            }
        }.orEmpty()
        return entry.substringAfter('：', entry.substringAfter(':', "")).trim()
    }

    private fun TvHistoryItem.toLocalHistory(detail: AnimeDetailPageData): VideoHistoryEntity? {
        // Persist the actual checkpoint, never a guessed index or the next episode.
        val selection = previewEpisode(detail, toPreviewHistory().copy(completed = false), null) ?: return null
        val mappedEpisode = selection.episode
        return VideoHistoryEntity(
            accountKey = historyOwner,
            episodeIndex = selection.playIndex,
            episodeCount = episodeCount,
            animeId = animeId.ifBlank { anime.id },
            animeName = anime.title.ifBlank { detail.animeName },
            // Keep the timeline that supplied the saved position even if the server disappeared.
            episodeId = if (sourceId == EnglishSource.ID) episodeId else mappedEpisode.episodeId,
            lastEpisodeName = episodeLabel.ifBlank { mappedEpisode.episode },
            updateTime = updatedAtEpochMs.coerceAtLeast(1L),
            lastPlayTime = PlaybackCompletionPolicy.mappedCloudPosition(
                currentTimeMs = currentTimeSeconds.toPositionMs(),
                durationMs = durationSeconds.toPositionMs(),
                completed = completed
            ),
            coverUrl = preferredPosterUrl(anime.imageUrl, detail.imageUrl),
            videoDuration = durationSeconds.toPositionMs(),
            sourceId = sourceId
        )
    }

    private fun AnimeDetailPageData.positionFor(episodeId: String?): Pair<Int, Int> {
        if (episodeId.isNullOrBlank()) return lastPlayEpisodePosition
        EnglishStream.decode(episodeId)?.let { saved ->
            val match = PlaybackSourceFallbackPolicy.subtitleSelection(playLists, saved) ?: return lastPlayEpisodePosition
            return match.playlistIndex to match.episodeIndex
        }
        playLists.forEachIndexed { playlistIndex, playlist ->
            val episodeIndex = playlist.episodeList.indexOfFirst { it.episodeId == episodeId }
            if (episodeIndex >= 0) return playlistIndex to episodeIndex
        }
        return lastPlayEpisodePosition
    }

    private fun Double.toPositionMs(): Long =
        takeIf { it.isFinite() && it > 0.0 }
            ?.times(1_000.0)
            ?.coerceAtMost(Long.MAX_VALUE.toDouble())
            ?.toLong()
            ?: 0L

    private class RelatedPreviewPreparationException(message: String) : Exception(message)

    companion object {
        private val RATING_PATTERN = Regex("""\d+(?:\.\d+)?""")
    }

}

internal class DetailRelatedPreviewRequestOwnership {
    private var generation = 0L

    fun startRequest(): Long = ++generation

    fun invalidate() {
        generation += 1L
    }

    fun owns(requestGeneration: Long): Boolean = requestGeneration == generation
}

/** The viewer's own star rating; only available with an Aulama ID. */
data class DetailRatingState(
    val available: Boolean = false,
    val score: Int = 0,
    val saving: Boolean = false
)

data class FavoriteUiState(
    val isFavorite: Boolean = false,
    val isLoading: Boolean = true,
    val isUpdating: Boolean = false
)
