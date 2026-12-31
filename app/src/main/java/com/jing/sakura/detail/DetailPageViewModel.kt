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
import com.jing.sakura.auth.TvAnimeDetailPayload
import com.jing.sakura.auth.TvHistoryItem
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.Resource
import com.jing.sakura.home.animeIdentity
import com.jing.sakura.home.HeroPreviewSpec
import com.jing.sakura.home.HeroPreviewState
import com.jing.sakura.home.previewEpisode
import com.jing.sakura.home.previewSpec
import com.jing.sakura.history.toPreviewHistory
import com.jing.sakura.http.preferredPosterUrl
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

private const val DETAIL_REVISION_TIMEOUT_MS = 2_500L
private const val INITIAL_HISTORY_WAIT_MS = 1_200L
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
    private val englishSource: EnglishSource?
        get() = if (sourceId == EnglishSource.ID && repository.activeSourceId == sourceId)
            repository.requireAnimationSource(sourceId) as? EnglishSource else null

    private fun DetailPageCache.Entry.needsRefresh() =
        isBehind(expectedEpisodes, englishSource?.knownRelease(animeId))

    private var _detailPageData = MutableStateFlow<Resource<AnimeDetailPageData>>(
        detailCache.peek(sourceId, animeId)?.takeUnless { it.needsRefresh() }
            ?.let { Resource.Success(it.detail.withCardPoster(initialImageUrl)) } ?: Resource.Loading
    )

    val detailPageData: StateFlow<Resource<AnimeDetailPageData>>
        get() = _detailPageData

    // Personal progress is never copied into public details or overwritten by a catalogue response.
    private val historyId = animeIdentity(animeId)
    private val prefixedId = if (sourceId == CycaniSource.SOURCE_ID) "cycani:$historyId" else historyId
    private val remoteHistory = MutableStateFlow<Resource<TvHistoryItem?>>(Resource.Loading)
    private val otherEdition = MutableStateFlow<List<VideoHistoryEntity>>(emptyList())
    private var editionJob: Job? = null
    internal val watchState = combine(
        videoHistoryDao.observeDetailHistory(historyOwner, historyId, prefixedId, sourceId).distinctUntilChanged(),
        remoteHistory, authRepository.session, otherEdition
    ) { native, cloud, session, linked ->
        if (session.historyKey != historyOwner) return@combine DetailWatchState()
        val rows = if (linked.isEmpty()) native else (native + linked).sortedByDescending { it.updateTime }
        // Don't briefly offer episode one while an account's only checkpoint is still in flight.
        if (rows.isEmpty() && cloud.isLoading()) return@combine null
        val remote = cloud.getOrNull()
        DetailWatchState(rows.firstOrNull(), remote?.toPreviewHistory(), buildEpisodeProgress(rows, remote))
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var loadDataJob: Job? = null
    private var freshSeriesStatus = false
    private var detailWasVisible = false
    private var historyRefreshJob: Job? = null

    private val _ratingState = MutableStateFlow(DetailRatingState())
    private var ratingLoad: Job? = null
    val ratingState: StateFlow<DetailRatingState> = _ratingState

    private val _favoriteUiState = MutableStateFlow(FavoriteUiState())
    val favoriteUiState: StateFlow<FavoriteUiState> = _favoriteUiState

    private val favoriteErrorChannel = Channel<String>(Channel.BUFFERED)
    val favoriteErrors = favoriteErrorChannel.receiveAsFlow()

    private var favoriteJob: Job? = null

    // Viewer-specific picks stay out of AnimeDetailPageData and its shared disk cache.
    private var suggestionJob: Job? = null
    private val viewerPicks = MutableStateFlow<List<AnimeData>>(emptyList())
    internal val detailPicks = combine(viewerPicks, authRepository.session) { picks, session ->
        if (session.historyKey == historyOwner) picks else emptyList()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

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
        fetchHistory()
        loadRating()
        viewModelScope.launch(Dispatchers.IO) {
            // Either the playlist or the checkpoint can arrive first. Cache the watched episode only.
            combine(_detailPageData, remoteHistory) { page, history ->
                val detail = page.getOrNull() ?: return@combine null
                history.getOrNull()?.toLocalHistory(detail)
            }.distinctUntilChanged().collect { mapped ->
                if (mapped != null && authRepository.session.value.historyKey == historyOwner) {
                    videoHistoryDao.cacheDetailHistory(mapped, historyId, prefixedId)
                }
            }
        }
    }

    fun loadData() {
        loadDataJob?.cancel()
        suggestionJob?.cancel()
        // On retry, neither the screen nor the related-title loader should consume the previous failure.
        if (_detailPageData.value.isError()) {
            _detailPageData.value = Resource.Loading
            // A failed core lookup can coincide with an unavailable account service.
            // Retry only the failed reads, never an active request or a favorite change.
            if (samePlaybackOwner() && authRepository.session.value != null) fetchHistory(retryOnly = true)
        }
        freshSeriesStatus = false
        // Start only after checking the disk cache. This is a sibling of the core load so
        // even a slow ranking cannot hold up the episode menu or its release observer.
        val englishRelated = if (sourceId == EnglishSource.ID) {
            viewModelScope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                authRepository.fetchDetailRelated(animeId, sourceId)
            }
        } else null
        val core = viewModelScope.launch(Dispatchers.IO) {
            val startedAt = System.nanoTime()
            val cached = detailCache.get(sourceId, animeId)
            ensureActive()
            if (englishRelated != null && cached?.needsEnrichment(System.currentTimeMillis()) != false &&
                repository.activeSourceId == sourceId && samePlaybackOwner()) {
                englishRelated.start()
            }
            val needsCoreRefresh = cached == null || cached.needsRefresh()
            var visibleData = if (cached != null && needsCoreRefresh) null
                else cached?.detail?.withCardPoster(initialImageUrl) ?: _detailPageData.value.getOrNull()
            if (visibleData != null) _detailPageData.emit(Resource.Success(visibleData))
            else _detailPageData.emit(Resource.Loading)
            try {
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
                freshSeriesStatus = needsCoreRefresh && freshSourceData.seriesFinished != null &&
                    (sourceId == CycaniSource.SOURCE_ID || freshSourceData.englishRelease != null)
                val coreCheckedAt = if (needsCoreRefresh) System.currentTimeMillis() else checkNotNull(cached).savedAt
                val merged = cached?.mergeCore(freshSourceData, sourceId) ?: freshSourceData
                val sourceData = if (needsCoreRefresh) merged.copy(
                    imageUrl = preferredPosterUrl(merged.imageUrl, initialImageUrl)
                ) else merged.withCardPoster(initialImageUrl)
                if (needsCoreRefresh || sourceData.imageUrl != cached?.detail?.imageUrl) {
                    detailCache.put(sourceId, sourceData, cached?.enrichedAt ?: 0L, coreCheckedAt, cached?.revision)
                }
                if (visibleData == null) {
                    // Let the first artwork loading screen settle; cached visits skip it entirely.
                    delay((450L - (System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(0L))
                }
                // If the ranking arrived during loading, publish both in the first frame.
                val ready = englishRelated?.takeIf {
                    it.isCompleted && !it.isCancelled && repository.activeSourceId == sourceId && samePlaybackOwner()
                }?.await()
                visibleData = ready?.let { sourceData.withSuggestions(it, cached?.enrichedAt) } ?: sourceData
                _detailPageData.emit(Resource.Success(visibleData))
                val enrichedAt = cached?.enrichedAt ?: 0L
                val remoteRevision = revisionJob?.await()
                if (!remoteRevision.isNullOrBlank()) {
                    if (needsCoreRefresh) {
                        detailCache.put(sourceId, sourceData, enrichedAt, coreCheckedAt, remoteRevision)
                    } else if (cached?.isStaleRevision(remoteRevision) == true) {
                        val refreshedCore = runCatching { repository.fetchDetailPage(animeId, sourceId) }
                            .onFailure { if (it is CancellationException) throw it }
                            .getOrNull()
                        if (refreshedCore != null) {
                            if (refreshedCore.seriesFinished != null) freshSeriesStatus = true
                            val refreshedAt = System.currentTimeMillis()
                            val refreshed = refreshedCore.copy(
                                seriesFinished = refreshedCore.seriesFinished ?: sourceData.seriesFinished,
                                imageUrl = preferredPosterUrl(refreshedCore.imageUrl, sourceData.imageUrl),
                                otherAnimeList = mergeRelatedAnime(sourceData.otherAnimeList, refreshedCore.otherAnimeList, sourceId)
                            )
                            detailCache.put(sourceId, refreshed, enrichedAt, refreshedAt, remoteRevision)
                            visibleData = refreshed
                            _detailPageData.emit(Resource.Success(refreshed))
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
        loadDataJob = core
        suggestionJob = viewModelScope.launch(Dispatchers.IO) {
            val page = _detailPageData.first { !it.isLoading() }.getOrNull() ?: return@launch
            if (englishRelated != null && (repository.activeSourceId != sourceId || !samePlaybackOwner())) return@launch
            if (detailCache.peek(sourceId, animeId)?.needsEnrichment(System.currentTimeMillis()) == false) return@launch
            val fallback = if (page.otherAnimeList.isEmpty()) launch {
                delay(750L)
                loadDetailPicks()
            } else null
            val cloud = (if (englishRelated != null) englishRelated.await()
                else authRepository.fetchDetailRelated(animeId, sourceId)) ?: return@launch
            // Wait in this direction only. A slow ranking must not delay episode or status refreshes.
            core.join()
            if (core !== loadDataJob || repository.activeSourceId != sourceId ||
                (englishRelated != null && !samePlaybackOwner())) return@launch
            if (cloud.related.isNotEmpty()) fallback?.cancel()
            val cached = detailCache.peek(sourceId, animeId)
            val updated = _detailPageData.updateAndGet { state ->
                val current = state.getOrNull() ?: return@updateAndGet state
                Resource.Success(current.withSuggestions(cloud, cached?.enrichedAt))
            }.getOrNull() ?: return@launch
            if (cached != null) {
                val enrichedAt = if (cloud.related.isNotEmpty()) System.currentTimeMillis() else cached.enrichedAt
                detailCache.put(sourceId, updated, enrichedAt, cached.savedAt, cached.revision)
            }
            if (fallback == null && updated.otherAnimeList.isEmpty()) loadDetailPicks()
        }.also { job ->
            // Also stop an unused lazy request on a cache hit, a failed core load or a retry.
            job.invokeOnCompletion { englishRelated?.cancel() }
        }
    }

    private fun AnimeDetailPageData.withSuggestions(cloud: TvAnimeDetailPayload, enrichedAt: Long?) =
        withCatalogPoster(cloud.catalogItem).copy(
            seriesFinished = seriesFinished ?: cloud.completion.detailFinished(),
            otherAnimeList = if (sourceId == EnglishSource.ID) cloud.related.ifEmpty { otherAnimeList }
            else mergeRelatedAnime(
                cloud.related,
                if (cloud.related.isEmpty() || enrichedAt == 0L) otherAnimeList else emptyList(),
                sourceId
            )
        )

    private suspend fun loadDetailPicks() {
        if (!samePlaybackOwner() || repository.activeSourceId != sourceId ||
            _detailPageData.value.getOrNull()?.otherAnimeList?.isEmpty() != true) return
        val picks = authRepository.fetchDetailPicks(animeId, sourceId)
        if (samePlaybackOwner() && repository.activeSourceId == sourceId) viewerPicks.value = picks
    }

    /** Owned by the visible detail screen. The catalogue can end a season without changing its revision. */
    internal suspend fun observeSeriesStatus() {
        if (sourceId != CycaniSource.SOURCE_ID && sourceId != EnglishSource.ID) return
        val initialLoad = loadDataJob ?: return
        // A viewer can start playback while recommendations are still loading.
        val returning = detailWasVisible
        detailWasVisible = true
        initialLoad.join()
        var checkNow = returning || (!freshSeriesStatus && _detailPageData.value.getOrNull()?.hasEpisodes == true)
        while (initialLoad === loadDataJob) {
            val data = _detailPageData.value.getOrNull() ?: return
            if (!samePlaybackOwner() || repository.activeSourceId != sourceId) return
            val english = englishSource
            val preview = if (checkNow && english != null) withContext(Dispatchers.IO) {
                english.refreshRelease(animeId)
            } else null
            if (initialLoad !== loadDataJob || !samePlaybackOwner() || english !== englishSource) return
            val release = if (preview != null) english?.knownRelease(animeId) else null
            if (checkNow && (data.releaseChanged(release) || (!data.hasEpisodes && preview == null))) {
                // A confirmed withdrawal can clear the menu immediately. Only core supplies new episodes.
                val fresh = if (release?.count == 0) data.copy(
                    playLists = emptyList(), defaultPlayListIndex = 0, seriesFinished = false,
                    upcoming = true, englishRelease = release
                ) else withContext(Dispatchers.IO) {
                    runCatching { repository.fetchDetailPage(animeId, sourceId) }
                        .onFailure { if (it is CancellationException) throw it }.getOrNull()
                }
                if (initialLoad !== loadDataJob || repository.activeSourceId != sourceId || !samePlaybackOwner()) return
                if (fresh != null) {
                    val updated = _detailPageData.updateAndGet { state ->
                        val current = state.getOrNull() ?: return@updateAndGet state
                        Resource.Success(fresh.copy(
                            imageUrl = preferredPosterUrl(fresh.imageUrl, current.imageUrl),
                            otherAnimeList = mergeRelatedAnime(current.otherAnimeList, fresh.otherAnimeList, sourceId)
                        ))
                    }.getOrNull() ?: return
                    withContext(Dispatchers.IO) {
                        val enrichedAt = detailCache.peek(sourceId, animeId)?.enrichedAt ?: 0L
                        detailCache.put(sourceId, updated, enrichedAt)
                    }
                }
            } else if (checkNow && data.hasEpisodes) {
                val completion = if (english != null) preview else authRepository.fetchSeriesCompletion(animeId)
                val finished = completion?.detailFinished()
                if (initialLoad !== loadDataJob) return
                if (finished != null && finished != data.seriesFinished) {
                    _detailPageData.update { latest ->
                        latest.getOrNull()?.let { Resource.Success(it.copy(seriesFinished = finished)) } ?: latest
                    }
                    withContext(Dispatchers.IO) {
                        detailCache.updateSeriesFinished(sourceId, animeId, finished)
                    }
                }
            }
            val current = _detailPageData.value.getOrNull() ?: return
            if (current.hasEpisodes && current.seriesFinished == true) return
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
        val selection = previewEpisode(detail, null, null, TvOptions.playbackLineFor(relatedSourceId))
            ?: throw RelatedPreviewPreparationException("未有可播放集數")
        try {
            repository.previewSpec(anime, detail, selection, requestKey, generation, sourceId = relatedSourceId)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw RelatedPreviewPreparationException(error.message ?: "預覽影片尚未準備好")
        }
    }

    fun fetchHistory(retryOnly: Boolean = false) {
        if (favoriteJob?.isActive != true && (!retryOnly || _favoriteUiState.value.loadFailed)) loadFavoriteState()
        if (retryOnly) {
            if (historyRefreshJob?.isActive == true || !remoteHistory.value.isError()) return
            remoteHistory.value = Resource.Loading
        }
        historyRefreshJob?.cancel()
        editionJob?.cancel()
        val session = authRepository.session.value
        if (session.historyKey == historyOwner) editionJob = viewModelScope.launch(Dispatchers.IO) {
            val records = videoHistoryDao.queryAllHistoryRecords(historyOwner)
            val aliasRequest = async { repository.episodeLinks.aliasesFor(records, historyOwner, sourceId, historyId) }
            var projected = emptyList<VideoHistoryEntity>()
            repository.episodeLinks.resolve(records, historyOwner, sourceId, historyId) { links ->
                ensureActive()
                projected = links.map { it.displayed }
                if (samePlaybackOwner()) otherEdition.value = projected
            }
            val aliases = aliasRequest.await()
            if (samePlaybackOwner()) otherEdition.value = aliases + projected
        }
        if (session == null || session.historyKey != historyOwner) {
            remoteHistory.value = Resource.Success(null)
            return
        }
        historyRefreshJob = viewModelScope.launch {
            val request = async(Dispatchers.IO) {
                runCatching {
                    val id = repository.episodeLinks.canonical(historyId)
                    authRepository.fetchTvHistoryItem(id)?.let {
                        if (id == historyId) it else it.copy(animeId = historyId, anime = it.anime.copy(id = historyId))
                    }
                }
                    .onFailure { if (it is CancellationException) throw it }
            }
            // A slow sync must not block the whole page. Keep listening after the initial wait.
            if (remoteHistory.value.isLoading() &&
                withTimeoutOrNull(INITIAL_HISTORY_WAIT_MS) { request.join() } == null) {
                remoteHistory.value = Resource.Success(null)
            }
            val result = request.await()
            ensureActive()
            if (!samePlaybackOwner()) return@launch
            val previous = remoteHistory.value.getOrNull()
            val remote = result.getOrNull()
            if (previous == null || remote != null && remote.updatedAtEpochMs >= previous.updatedAtEpochMs) {
                remoteHistory.value = if (result.isFailure) Resource.Error("history") else Resource.Success(remote)
            }
        }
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
            _favoriteUiState.update { it.copy(isLoading = true, loadFailed = false) }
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
                    _favoriteUiState.update { state -> state.copy(isLoading = false, loadFailed = true) }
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
            lastEpisodeName = mappedEpisode.episode.ifBlank { episodeLabel },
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
    val isUpdating: Boolean = false,
    val loadFailed: Boolean = false
)
