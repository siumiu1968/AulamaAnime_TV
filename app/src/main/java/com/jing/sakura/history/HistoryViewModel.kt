package com.jing.sakura.history

import com.jing.sakura.TvOptions
import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jing.sakura.SakuraApplication
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.historyKey
import com.jing.sakura.auth.LibraryPage
import com.jing.sakura.auth.GuestLibraryStore
import com.jing.sakura.auth.TvLibraryPayload
import com.jing.sakura.auth.applyFavoriteNewEpisodeBadges
import com.jing.sakura.auth.toAnimeData
import com.jing.sakura.data.AnimeData
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.home.HomeSynopsisCache
import com.jing.sakura.home.HeroPreviewState
import com.jing.sakura.home.PreviewEpisodeSelection
import com.jing.sakura.home.animeIdentity
import com.jing.sakura.home.previewEpisode
import com.jing.sakura.home.previewSpec
import com.jing.sakura.home.preparePreviewWithRetry
import com.jing.sakura.home.resolveHeroDescription
import com.jing.sakura.detail.withCardPoster
import com.jing.sakura.http.posterBackups
import com.jing.sakura.http.preferredPosterUrl
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.player.NavigateToPlayerArg
import com.jing.sakura.room.GUEST_HISTORY
import com.jing.sakura.room.VideoHistoryDao
import com.jing.sakura.room.VideoHistoryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong

internal data class LibraryContent(
    val library: TvLibraryPayload = TvLibraryPayload(),
    val records: List<VideoHistoryEntity> = emptyList()
)

class HistoryViewModel(
    private val videoHistoryDao: VideoHistoryDao,
    private val repository: WebPageRepository,
    private val authRepository: AulamaAuthRepository,
    private val guestLibraryStore: GuestLibraryStore
) :
    ViewModel() {

    private val historyOwner = authRepository.session.value.historyKey
    private val activeSource = repository.activeSourceId
    @Volatile private var guestLinks: List<LinkedWatch> = emptyList()

    private fun section(library: TvLibraryPayload, records: List<VideoHistoryEntity>) = LibraryContent(
        library.copy(
            favorites = library.favorites.filter { it.sourceId == activeSource },
            continueWatching = library.continueWatching.filter { it.sourceId == activeSource },
            completedWatching = library.completedWatching.filter { it.sourceId == activeSource },
            historyItems = library.historyItems.filter { it.playbackSourceId == activeSource }
                .flatMap { listOf(it) + it.calendarEpisodes }
        ), records.filter { it.sourceId == activeSource }
    )
    private val _content = MutableStateFlow(LibraryContent())
    internal val content: StateFlow<LibraryContent> = _content

    private val _libraryLoading = MutableStateFlow(true)
    val libraryLoading: StateFlow<Boolean> = _libraryLoading

    private val _libraryError = MutableStateFlow<String?>(null)
    val libraryError: StateFlow<String?> = _libraryError

    private val _guestMode = MutableStateFlow(authRepository.session.value == null)
    val guestMode: StateFlow<Boolean> = _guestMode

    private val _animeDetails = MutableStateFlow<Map<String, AnimeData>>(emptyMap())
    val animeDetails: StateFlow<Map<String, AnimeData>> = _animeDetails

    private val refreshLock = Any()
    private val refreshGeneration = AtomicLong(0L)
    private var refreshJob: Job? = null
    private val detailRequestLock = Any()
    private val focusedDetailGeneration = AtomicLong(0L)
    private var focusedDetailKey: String? = null
    private var focusedDetailJob: Job? = null
    private val detailCache = object : LinkedHashMap<String, AnimeDetailPageData>(
        DETAIL_CACHE_LIMIT,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, AnimeDetailPageData>?
        ): Boolean = size > DETAIL_CACHE_LIMIT
    }
    private val synopsisCache = HomeSynopsisCache(
        SakuraApplication.context.getSharedPreferences(
            "home_synopsis_cache",
            Context.MODE_PRIVATE
        ),
        SakuraApplication.context.getSharedPreferences(
            "timeline_synopsis_cache",
            Context.MODE_PRIVATE
        )
    )

    fun refreshLibrary(favoritesOnly: Boolean, returning: Boolean = false, scheduleChanged: Boolean = false): Job {
        val job = synchronized(refreshLock) {
            refreshJob?.let {
                // A request started before playback holds a snapshot from before the exit save.
                if (!scheduleChanged && (!returning || favoritesOnly)) return it
                it.cancel()
            }
            val generation = refreshGeneration.incrementAndGet()
            viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                try {
                    publishRefreshState(generation) {
                        _libraryLoading.value = true
                        _libraryError.value = null
                    }
                    if (authRepository.session.value.historyKey != historyOwner) return@launch
                    val isGuest = historyOwner == GUEST_HISTORY
                    publishRefreshState(generation) { _guestMode.value = isGuest }
                    val payload = coroutineScope {
                        val localHistoryRequest = async {
                            videoHistoryDao.queryAllHistoryRecords(historyOwner)
                        }
                        val libraryRequest = async {
                            if (isGuest) guestLibraryPayload(localHistoryRequest.await(), favoritesOnly)
                            else authRepository.fetchTvLibrary(if (favoritesOnly) LibraryPage.Favorites else LibraryPage.History, activeSource)
                        }
                        val scheduleRequest = async {
                            if (favoritesOnly) kotlinx.coroutines.withTimeoutOrNull(2_500) {
                                try { if (activeSource == EnglishSource.ID) authRepository.fetchEnglishSchedule() else authRepository.fetchPublicSchedule() }
                                catch (cancel: CancellationException) { throw cancel }
                                catch (_: Exception) { null }
                            } else null
                        }
                        val localHistory = localHistoryRequest.await()
                        if (!favoritesOnly) publishRefreshState(generation) {
                            // Update the playhead without waiting for artwork, ratings or cloud history.
                            val rows = localHistory.filter { it.sourceId == activeSource }
                            _content.update { it.copy(records = rows + guestLinks.map { link -> link.displayed }) }
                        }
                        val library = libraryRequest.await()
                        val updated = library.copy(
                            favorites = applyFavoriteNewEpisodeBadges(
                                favorites = library.favorites,
                                schedule = scheduleRequest.await(),
                                remoteHistory = library.historyItems,
                                localHistory = localHistory
                            )
                        )
                        // A single emission prevents a flash of old cloud data with new local progress.
                        section(updated, localHistory)
                    }
                    publishRefreshState(generation) {
                        guestLinks = emptyList()
                        _content.value = payload
                        if (payload.records.isNotEmpty() || payload.library.historyItems.isNotEmpty()) _libraryLoading.value = false
                    }
                    if (isGuest && !favoritesOnly) {
                        val records = videoHistoryDao.queryAllHistoryRecords(historyOwner)
                        repository.episodeLinks.resolve(records, historyOwner, activeSource) { links ->
                            publishRefreshState(generation) {
                                guestLinks = links
                                _content.value = payload.copy(records = payload.records + links.map { it.displayed })
                                _libraryLoading.value = false
                            }
                        }
                    }
                    if (isGuest && activeSource == EnglishSource.ID) {
                        // Paint local rows first, then refresh the visible shelf in one batched pass.
                        // Include translated history without rewriting any Room or favourite entries.
                        val cards = if (favoritesOnly) payload.library.favorites else
                            (payload.library.continueWatching + guestLinks.map { it.displayed.toGuestAnimeData() })
                                .distinctBy { it.id }
                        val refreshed = authRepository.withCatalogRatings(cards, refreshPosters = true)
                        val library = if (favoritesOnly) payload.library.copy(favorites = refreshed)
                            else payload.library.copy(continueWatching = refreshed)
                        publishRefreshState(generation) {
                            _content.value = _content.value.copy(library = library)
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    publishRefreshState(generation) {
                        _libraryError.value = error.message ?: "未能同步片庫"
                    }
                } finally {
                    publishRefreshState(generation) { _libraryLoading.value = false }
                    synchronized(refreshLock) {
                        if (refreshGeneration.get() == generation) refreshJob = null
                    }
                }
            }.also { refreshJob = it }
        }
        job.start()
        return job
    }


    fun deleteAllHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            if (historyOwner != GUEST_HISTORY || authRepository.session.value != null) return@launch
            videoHistoryDao.deleteAll(GUEST_HISTORY)
            if (authRepository.session.value == null) loadGuestLibrary()
        }
    }

    fun getSourceName(sourceId: String): String = repository.requireAnimationSource(sourceId).name

    fun deleteHistoryByAnimeId(animeId: String, sourceId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (historyOwner != GUEST_HISTORY || authRepository.session.value != null || sourceId != activeSource) return@launch
            // A combined season may only own a subset of another playlist. Delete exactly the
            // guest checkpoints displayed here, preserving unpaired extras and newer saves.
            guestLinks.filter { it.displayed.animeId == animeId }.forEach { link ->
                with(link.original) {
                    videoHistoryDao.removeImportedGuest(this.animeId, episodeId, this.sourceId, updateTime)
                }
            }
            videoHistoryDao.deleteHistoryByAnimeId(GUEST_HISTORY, animeId, sourceId)
            if (authRepository.session.value == null) loadGuestLibrary()
        }
    }

    private var previewJob: Job? = null
    private var previewGeneration = 0L
    private val _preview = MutableStateFlow<HeroPreviewState>(HeroPreviewState.Idle)
    val preview: StateFlow<HeroPreviewState> = _preview

    init {
        viewModelScope.launch {
            authRepository.session.collect { session ->
                if (session.historyKey == historyOwner) return@collect
                synchronized(refreshLock) {
                    refreshGeneration.incrementAndGet()
                    refreshJob?.cancel()
                    refreshJob = null
                    guestLinks = emptyList()
                    _content.value = LibraryContent()
                    _libraryLoading.value = false
                    _libraryError.value = null
                }
                synchronized(detailRequestLock) {
                    focusedDetailGeneration.incrementAndGet()
                    focusedDetailJob?.cancel()
                    focusedDetailJob = null
                    focusedDetailKey = null
                    _animeDetails.value = emptyMap()
                }
                cancelPreview()
            }
        }
    }

    fun cancelPreview() {
        previewJob?.cancel()
        previewJob = null
        _preview.value = HeroPreviewState.Idle
    }

    private suspend fun playbackDetails(anime: AnimeData): AnimeDetailPageData {
        val key = libraryKey(anime.id, anime.sourceId)
        // Share the detail request already running for the focused poster.
        synchronized(detailRequestLock) { focusedDetailJob?.takeIf { focusedDetailKey == key } }?.join()
        val detail = synchronized(detailCache) { detailCache[key] }
            ?: repository.fetchDetailPage(anime.id, anime.sourceId).also { synchronized(detailCache) { detailCache[key] = it } }
        return if (anime.sourceId == EnglishSource.ID && anime.id == detail.animeId)
            detail.withCardPoster(anime.imageUrl) else detail
    }

    private fun selection(detail: AnimeDetailPageData, record: VideoHistoryEntity?, day: Int?): PreviewEpisodeSelection? {
        // The button can still hold an older row while the shelf reloads. A rewind is newer too.
        val id = animeIdentity(detail.animeId)
        val latest = record?.let {
            if (animeIdentity(it.animeId) != id) return null
            videoHistoryDao.queryLatestForPreview(historyOwner, id, "cycani:$id", activeSource)
                ?.takeIf { saved -> saved.updateTime >= it.updateTime &&
                    (day == null || WatchCalendar(saved.updateTime).today == day) }
        }
        val remote = record?.let { content.value.library.historyItems.matchingRecord(it) }?.toPreviewHistory()
        return previewEpisode(detail, remote, latest ?: record, TvOptions.playbackLineFor(activeSource))
    }

    private fun canPlayHistory(anime: AnimeData, record: VideoHistoryEntity?): Boolean {
        if (authRepository.session.value.historyKey != historyOwner || repository.activeSourceId != activeSource ||
            anime.sourceId != activeSource) return false
        if (record == null) return true
        // Cloud calendar rows have no Room owner. Only accept one from this library snapshot.
        return record.sourceId == activeSource && (record.accountKey == historyOwner ||
            record.accountKey == GUEST_HISTORY && content.value.library.historyItems.matchingRecord(record) != null)
    }

    fun preparePreview(anime: AnimeData, record: VideoHistoryEntity?, day: Int? = null) {
        cancelPreview()
        if (!canPlayHistory(anime, record)) return
        val key = libraryKey(anime.id, anime.sourceId)
        val generation = ++previewGeneration
        _preview.value = HeroPreviewState.Loading(key)
        previewJob = viewModelScope.launch {
            try {
                val spec = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    preparePreviewWithRetry {
                        if (!canPlayHistory(anime, record)) return@preparePreviewWithRetry null
                        val detail = playbackDetails(anime)
                        if (!canPlayHistory(anime, record)) return@preparePreviewWithRetry null
                        val pick = selection(detail, record, day) ?: error("未有可預覽集數")
                        repository.previewSpec(anime, detail, pick, key, generation)
                    }
                }
                if (previewGeneration == generation) _preview.value =
                    if (spec != null && canPlayHistory(anime, record)) HeroPreviewState.Ready(spec) else HeroPreviewState.Idle
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (previewGeneration == generation) _preview.value =
                    if (canPlayHistory(anime, record)) HeroPreviewState.Error(key, "暫時無法預覽") else HeroPreviewState.Idle
            }
        }
    }

    suspend fun resume(anime: AnimeData, record: VideoHistoryEntity, day: Int? = null): NavigateToPlayerArg? =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            if (!canPlayHistory(anime, record)) return@withContext null
            val detail = playbackDetails(anime)
            val pick = selection(detail, record, day) ?: return@withContext null
            NavigateToPlayerArg(detail.animeName, detail.animeId, preferredPosterUrl(detail.imageUrl, anime.imageUrl),
                pick.playIndex, pick.playlist, anime.sourceId, pick.startPositionMs, detail.playLists, pick.playlistIndex,
                resumeSourceEpisodeId = pick.resumeSourceEpisodeId, pinResumeLine = pick.pinned)
        }?.takeIf { canPlayHistory(anime, record) }

    fun loadAnimeDetail(anime: AnimeData) {
        if (anime.id.isBlank() || anime.sourceId.isBlank()) return
        val key = libraryKey(anime.id, anime.sourceId)
        val (generation, previousJob) = synchronized(detailRequestLock) {
            if (focusedDetailKey == key && focusedDetailJob?.isActive == true) return
            val nextGeneration = focusedDetailGeneration.incrementAndGet()
            val jobToCancel = focusedDetailJob
            focusedDetailKey = key
            focusedDetailJob = null
            nextGeneration to jobToCancel
        }
        previousJob?.cancel()
        val cachedDescription = resolveHeroDescription(
            original = anime.description,
            cachedLocalized = synopsisCache.get(anime.sourceId, anime.id)
        )
        if (cachedDescription.isNotBlank()) {
            publishAnimeDescription(anime, cachedDescription, generation)
        }
        synchronized(detailCache) { detailCache[key] }?.let { detail ->
            publishAnimeDetail(anime, detail, generation)
            return
        }
        val job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                val source = repository.requireAnimationSource(anime.sourceId)
                if (source is CycaniSource && cachedDescription.isBlank()) {
                    try {
                        val synopsis = source.fetchTimelineSynopsis(anime.id).trim()
                        if (synopsis.isNotBlank() && isFocusedDetailRequest(key, generation)) {
                            synopsisCache.put(anime.sourceId, anime.id, synopsis)
                            publishAnimeDescription(anime, synopsis, generation)
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.d("library-detail", "片庫簡介快取載入失敗：$key", error)
                    }
                }
                val detail = repository.fetchDetailPage(anime.id, anime.sourceId)
                synchronized(detailRequestLock) {
                    if (!isFocusedDetailRequest(key, generation)) return@launch
                    synchronized(detailCache) { detailCache[key] = detail }
                }
                publishAnimeDetail(anime, detail, generation)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.d("library-detail", "片庫詳情載入失敗：$key", error)
            } finally {
                synchronized(detailRequestLock) {
                    if (isFocusedDetailRequest(key, generation)) focusedDetailJob = null
                }
            }
        }
        synchronized(detailRequestLock) {
            if (isFocusedDetailRequest(key, generation)) {
                focusedDetailJob = job
            } else {
                job.cancel()
            }
        }
        job.start()
    }

    fun cancelAnimeDetailLoad(key: String) {
        val job = synchronized(detailRequestLock) {
            if (focusedDetailKey != key) return
            focusedDetailGeneration.incrementAndGet()
            focusedDetailKey = null
            focusedDetailJob.also { focusedDetailJob = null }
        }
        job?.cancel()
    }

    private fun publishAnimeDetail(
        anime: AnimeData,
        detail: AnimeDetailPageData,
        generation: Long
    ) {
        val key = libraryKey(anime.id, anime.sourceId)
        val detailTags = detail.infoList.joinToString("、")
        val description = resolveHeroDescription(
            original = detail.description.ifBlank { anime.description },
            cachedLocalized = synopsisCache.get(anime.sourceId, anime.id)
        )
        val art = if (anime.sourceId == EnglishSource.ID && anime.id == detail.animeId)
            detail.withCardPoster(anime.imageUrl) else null
        val enriched = anime.copy(
            title = detail.animeName.ifBlank { anime.title },
            imageUrl = art?.imageUrl ?: preferredPosterUrl(detail.imageUrl, anime.imageUrl),
            posterAlternates = if (art == null) anime.posterAlternates else
                posterBackups(art.imageUrl, art.posterAlternates.orEmpty() + anime.posterAlternates.orEmpty()),
            description = description,
            tags = anime.tags.ifBlank { detailTags }
        )
        synchronized(detailRequestLock) {
            if (!isFocusedDetailRequest(key, generation)) return
            if (description.isNotBlank()) {
                synopsisCache.put(anime.sourceId, anime.id, description)
            }
            publishBoundedAnimeDetail(key, enriched)
        }
    }

    private fun publishAnimeDescription(
        anime: AnimeData,
        description: String,
        generation: Long
    ) {
        val localized = resolveHeroDescription(
            original = description,
            cachedLocalized = description
        )
        if (localized.isBlank()) return
        val key = libraryKey(anime.id, anime.sourceId)
        synchronized(detailRequestLock) {
            if (!isFocusedDetailRequest(key, generation)) return
            val existing = _animeDetails.value[key] ?: anime
            publishBoundedAnimeDetail(key, existing.copy(description = localized))
        }
    }

    private fun publishBoundedAnimeDetail(key: String, anime: AnimeData) {
        _animeDetails.update { current ->
            LinkedHashMap(current).apply {
                remove(key)
                put(key, anime)
                while (size > DETAIL_CACHE_LIMIT) remove(keys.first())
            }
        }
    }

    private fun isFocusedDetailRequest(key: String, generation: Long): Boolean =
        focusedDetailKey == key && focusedDetailGeneration.get() == generation

    private inline fun publishRefreshState(generation: Long, publish: () -> Unit) {
        synchronized(refreshLock) {
            if (refreshGeneration.get() == generation && authRepository.session.value.historyKey == historyOwner &&
                repository.activeSourceId == activeSource) publish()
        }
    }

    private suspend fun loadGuestLibrary() {
        synchronized(refreshLock) {
            refreshGeneration.incrementAndGet()
            refreshJob?.cancel()
            refreshJob = null
        }
        refreshLibrary(favoritesOnly = false).join()
    }

    private suspend fun guestLibraryPayload(records: List<VideoHistoryEntity>, favoritesOnly: Boolean): TvLibraryPayload {
        val continueWatching = records.filter { it.sourceId == activeSource }.sortedByDescending { it.updateTime }
            .distinctBy { it.sourceId to it.animeId }
            .map(VideoHistoryEntity::toGuestAnimeData)
        val favorites = guestLibraryStore.favorites.value.map { it.toAnimeData() }.filter { it.sourceId == activeSource }
        if (activeSource == EnglishSource.ID) return TvLibraryPayload(continueWatching, favorites)
        return TvLibraryPayload(
            continueWatching = if (favoritesOnly) continueWatching else authRepository.withCatalogRatings(continueWatching, refreshPosters = true),
            favorites = if (favoritesOnly) authRepository.withCatalogRatings(favorites, refreshPosters = true) else favorites
        )
    }

    private companion object {
        const val DETAIL_CACHE_LIMIT = 24
    }

}

private fun libraryKey(animeId: String, sourceId: String): String = "$sourceId:$animeId"

internal fun VideoHistoryEntity.toGuestAnimeData(): AnimeData = AnimeData(
    id = animeId,
    url = "",
    title = animeName,
    currentEpisode = lastEpisodeName,
    imageUrl = coverUrl,
    sourceId = sourceId
)
