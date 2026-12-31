package com.jing.sakura.home

import com.jing.sakura.TvOptions
import com.jing.sakura.history.toPreviewHistory
import com.jing.sakura.history.toVideoHistoryEntity
import com.jing.sakura.history.latestPerShow
import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jing.sakura.SakuraApplication
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.historyKey
import com.jing.sakura.auth.GuestLibraryStore
import com.jing.sakura.auth.applyFavoriteNewEpisodeBadges
import com.jing.sakura.auth.toAnimeData
import com.jing.sakura.data.AnimeData
import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.HomePageData
import com.jing.sakura.data.NamedValue
import com.jing.sakura.data.Resource
import com.jing.sakura.data.UpdateTimeLine
import com.jing.sakura.repo.AnimationSource
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.room.GUEST_HISTORY
import com.jing.sakura.room.VideoHistoryDao
import com.jing.sakura.room.VideoHistoryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class HomeViewModel(
    private val repository: WebPageRepository,
    private val authRepository: AulamaAuthRepository,
    private val videoHistoryDao: VideoHistoryDao,
    private val guestLibraryStore: GuestLibraryStore
) : ViewModel() {

    private val _homePageData = MutableStateFlow<Resource<HomePageData>>(Resource.Loading)
    private val _recommendations = MutableStateFlow<List<AnimeData>>(emptyList())
    private val _syncedRows = MutableStateFlow<List<NamedValue<List<AnimeData>>>>(emptyList())
    private val _completedAnimeIds = MutableStateFlow<Set<String>>(emptySet())
    private val _todayUpdates = MutableStateFlow<List<AnimeData>>(emptyList())
    private val _theaterItems = MutableStateFlow<List<AnimeData>>(emptyList())
    private val _heroDescriptions = MutableStateFlow<Map<String, String>>(emptyMap())
    // Home is constructed on every cold start, including Android 5/6 (before newKeySet).
    private val requestedHeroDetails = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val heroDescriptionSemaphore = Semaphore(2)
    private val heroSynopsisCache = HomeSynopsisCache(
        SakuraApplication.context.getSharedPreferences(
            "home_synopsis_cache",
            Context.MODE_PRIVATE
        ),
        SakuraApplication.context.getSharedPreferences(
            "timeline_synopsis_cache",
            Context.MODE_PRIVATE
        )
    )
    private val _heroPreviewState = MutableStateFlow<HeroPreviewState>(HeroPreviewState.Idle)
    private val remoteHeroPreviewHistory = ConcurrentHashMap<String, HeroPreviewHistory>()
    private val guestResume = ConcurrentHashMap<String, VideoHistoryEntity>()

    private val _sp = SakuraApplication.context.getSharedPreferences("source", Context.MODE_PRIVATE)

    var currentSourceId: String = repository.activeSourceId
        private set

    private val _currentSource =
        MutableStateFlow(repository.requireAnimationSource(currentSourceId))

    val currentSource: StateFlow<AnimationSource>
        get() = _currentSource

    val homePageData: StateFlow<Resource<HomePageData>>
        get() = _homePageData

    val recommendations: StateFlow<List<AnimeData>>
        get() = _recommendations

    val syncedRows: StateFlow<List<NamedValue<List<AnimeData>>>>
        get() = _syncedRows

    val completedAnimeIds: StateFlow<Set<String>>
        get() = _completedAnimeIds

    val todayUpdates: StateFlow<List<AnimeData>>
        get() = _todayUpdates

    val theaterItems: StateFlow<List<AnimeData>>
        get() = _theaterItems

    val heroDescriptions: StateFlow<Map<String, String>>
        get() = _heroDescriptions

    val heroPreviewState: StateFlow<HeroPreviewState>
        get() = _heroPreviewState

    @Volatile
    var lastHomePageData: HomePageData? = null
        private set

    private val publicCatalog by lazy { HomeCatalogCache(SakuraApplication.context.cacheDir) }
    private var loadDataJob: Pair<String, Job>? = null
    private val homeLoadGeneration = AtomicLong(0L)
    private var syncedContentRefreshJob: Job? = null
    private val lastSyncedContentStartedAtMs = AtomicLong(0L)
    private var heroPreviewJob: Job? = null
    private var heroPreviewRequestKey: String? = null
    private val heroPreviewGeneration = AtomicLong(0L)

    init {
        loadData(false)
        viewModelScope.launch {
            var previous = authRepository.session.value
            combine(authRepository.session, guestLibraryStore.favorites) { session, favorites ->
                // Importing a guest library can remove many entries. Refresh the
                // signed-in home once on completion, not after every server receipt.
                session to if (session == null) favorites else emptyList()
            }.distinctUntilChanged().collect { (session, _) ->
                if (previous != session) {
                    cancelHeroPreview()
                    clearSyncedContent()
                }
                previous = session
                refreshSyncedContent(force = true)
            }
        }
    }

    fun changeSource(newSourceId: String) {
        if (newSourceId == currentSourceId) {
            return
        }
        val source = repository.requireAnimationSource(newSourceId)
        cancelHeroPreview()
        clearSyncedContent()
        currentSourceId = newSourceId
        _sp.edit().putString("id", newSourceId).apply()
        viewModelScope.launch {
            _currentSource.emit(source)
        }
        loadData(false, saveLastData = false)
        refreshSyncedContent(force = true)
    }

    private fun processHomePageData(data: HomePageData): HomePageData {
        val map = mutableMapOf<String, MutableList<AnimeData>>()
        data.seriesList.forEach { (name, videos) ->
            var exists = map[name]
            if (exists == null) {
                exists = mutableListOf()
                map[name] = exists
            }
            exists.addAll(videos)
        }
        return data.copy(
            seriesList = map.entries.map { (name, videos) ->
                NamedValue(
                    name = name,
                    value = videos.distinctBy { it.id }
                )
            }
        )
    }

    fun loadData(silent: Boolean = false, saveLastData: Boolean = true) {
        val sourceId = currentSourceId
        val job = loadDataJob
        if (job != null) {
            if (job.first == sourceId) {
                return
            }
            job.second.cancel()
        }
        val lastValue = _homePageData.value
        val retainedHomeData = if (saveLastData) {
            (lastValue.getOrNull() ?: lastHomePageData)
                ?.takeIf { it.sourceId == sourceId }
        } else null
        val hasDisplayDataAtRequestStart = retainedHomeData != null
        lastHomePageData = retainedHomeData
        val generation = homeLoadGeneration.incrementAndGet()
        loadDataJob = sourceId to viewModelScope.launch(Dispatchers.IO) {
            var publishedPartial = false
            try {
                _homePageData.emit(Resource.Loading(silent = silent))
                if (retainedHomeData == null) {
                    publicCatalog.read(sourceId)?.let { cached ->
                        if (homeLoadGeneration.get() == generation) {
                            _homePageData.emit(Resource.Success(cached))
                            publishedPartial = true
                        }
                    }
                }
                val homeData = repository.fetchHomePageProgressively(sourceId) { partialData ->
                    if (shouldPublishProgressiveHomePayload(
                            hasDisplayDataAtRequestStart = hasDisplayDataAtRequestStart,
                            hasRenderableRows = partialData.seriesList.any { it.value.isNotEmpty() },
                            requestGeneration = generation,
                            activeGeneration = homeLoadGeneration.get(),
                            requestSourceId = sourceId,
                            currentSourceId = currentSourceId
                        )
                    ) {
                        _homePageData.emit(Resource.Success(processHomePageData(partialData)))
                        publishedPartial = true
                    }
                }
                if (shouldPublishHomeLoadResult(
                        requestGeneration = generation,
                        activeGeneration = homeLoadGeneration.get(),
                        requestSourceId = sourceId,
                        currentSourceId = currentSourceId
                    )
                ) {
                    val page = processHomePageData(homeData)
                    _homePageData.emit(Resource.Success(page))
                    publicCatalog.save(page)
                }
            } catch (ex: Exception) {
                if (ex is CancellationException) {
                    throw ex
                }
                if (!shouldPublishHomeLoadResult(
                        requestGeneration = generation,
                        activeGeneration = homeLoadGeneration.get(),
                        requestSourceId = sourceId,
                        currentSourceId = currentSourceId
                    )
                ) {
                    return@launch
                }
                if (retainedHomeData != null) {
                    _homePageData.emit(Resource.Success(retainedHomeData))
                    return@launch
                }
                if (publishedPartial) {
                    Log.w("homepage", "完整首頁資料載入失敗，保留現有作品", ex)
                    return@launch
                }
                lastHomePageData = null
                Log.e("homepage", "请求数据失败", ex)

                val message = "請求資料失敗：" + ex.message
                _homePageData.emit(Resource.Error(message))
            } finally {
                if (homeLoadGeneration.get() == generation) {
                    loadDataJob = null
                }
            }
        }
    }

    fun getAllSources(): List<AnimationSource> = repository.animationSources

    fun prepareForRestart() {
        homeLoadGeneration.incrementAndGet()
        loadDataJob?.second?.cancel()
        syncedContentRefreshJob?.cancel()
        cancelHeroPreview()
        repository.resetSources()
    }

    fun refreshSyncedContent(force: Boolean = false) {
        if (force) {
            syncedContentRefreshJob?.cancel()
            syncedContentRefreshJob = null
            lastSyncedContentStartedAtMs.set(0)
        }
        val now = System.currentTimeMillis()
        if (
            syncedContentRefreshJob?.isActive == true ||
            now - lastSyncedContentStartedAtMs.get() < SYNCED_CONTENT_REFRESH_DEBOUNCE_MS
        ) return
        val source = currentSourceId
        val session = authRepository.session.value
        syncedContentRefreshJob = viewModelScope.launch(Dispatchers.IO) {
            // English picks must not delay resume history or enter the shared home cache.
            val englishWeek = if (source == EnglishSource.ID) async {
                val week = homeSection { authRepository.fetchEnglishSchedule() }
                if (week != null && source == currentSourceId && authRepository.session.value == session) {
                    _todayUpdates.value = week.timeline[week.current].second
                }
                week
            } else null
            if (source == EnglishSource.ID) launch recommendations@{
                lastSyncedContentStartedAtMs.set(System.currentTimeMillis())
                val picks = homeSection { authRepository.fetchEnglishRecommendations() } ?: return@recommendations
                val scheduled = englishWeek?.await()?.timeline.orEmpty().flatMap { it.second }
                withContext(Dispatchers.Main.immediate) {
                    if (source == currentSourceId && authRepository.session.value == session) {
                        _recommendations.value = withCurrentScheduleStatus(picks, scheduled)
                    }
                }
            }
            if (session == null) {
                loadGuestContent(guestLibraryStore.favorites.value, englishWeek)
            } else {
                loadSyncedContent(session.historyKey, englishWeek)
            }
        }.also { job ->
            job.invokeOnCompletion {
                if (syncedContentRefreshJob === job) syncedContentRefreshJob = null
            }
        }
    }

    fun prefetchHeroDescriptions(items: List<AnimeData>) {
        val candidates = items
            .asSequence()
            .filter { it.id.isNotBlank() && it.sourceId.isNotBlank() }
            .distinctBy(::homeDescriptionKey)
            .take(HERO_DESCRIPTION_PREFETCH_LIMIT)
            .toList()
        hydrateCachedHeroDescriptions(candidates)
        candidates.forEach(::requestHeroDescription)
    }

    fun loadHeroDescription(anime: AnimeData) {
        hydrateCachedHeroDescriptions(listOf(anime))
        requestHeroDescription(anime)
    }

    private fun hydrateCachedHeroDescriptions(items: List<AnimeData>) {
        val cached = items.mapNotNull { anime ->
            if (!anime.needsHeroSynopsis() && anime.sourceId == EnglishSource.ID) return@mapNotNull null
            val value = heroSynopsisCache.get(anime.sourceId, anime.id)
            anime.cachedHeroSynopsis(value)
                .takeIf(String::isNotBlank)
                ?.let { homeDescriptionKey(anime) to it }
        }.toMap()
        if (cached.isNotEmpty()) {
            _heroDescriptions.update { current -> current + cached }
        }
    }

    private fun requestHeroDescription(anime: AnimeData) {
        if (
            anime.id.isBlank() ||
            anime.sourceId.isBlank() ||
            !anime.needsHeroSynopsis()
        ) {
            return
        }
        val requestKey = homeDescriptionKey(anime)
        if (!_heroDescriptions.value[requestKey].isNullOrBlank()) return
        if (!requestedHeroDetails.add(requestKey)) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val source = repository.requireAnimationSource(anime.sourceId)
                val synopsis = heroDescriptionSemaphore.withPermit {
                    when (source) {
                        is CycaniSource -> source.fetchTimelineSynopsis(anime.id)
                        is EnglishSource -> source.fetchSynopsis(anime.id)
                        else -> repository.fetchDetailPage(anime.id, anime.sourceId).description
                    }
                }.trim()
                val localized = anime.homeSynopsis(synopsis)
                if (localized.isNotBlank()) {
                    heroSynopsisCache.put(anime.sourceId, anime.id, localized)
                    _heroDescriptions.update { current -> current + (requestKey to localized) }
                } else if (synopsis.isBlank()) {
                    requestedHeroDetails.remove(requestKey)
                }
            } catch (error: CancellationException) {
                requestedHeroDetails.remove(requestKey)
                throw error
            } catch (error: Exception) {
                requestedHeroDetails.remove(requestKey)
                Log.d("home-synopsis", "預取簡介失敗：$requestKey", error)
            }
        }
    }

    fun replaceRemoteHeroPreviewHistory(items: List<HeroPreviewHistory>) {
        remoteHeroPreviewHistory.clear()
        for (item in items) {
            val key = previewRequestKey(item.animeId, item.sourceId)
            val current = remoteHeroPreviewHistory[key]
            if (current == null || item.updatedAtMs > current.updatedAtMs) {
                remoteHeroPreviewHistory[key] = item
            }
        }
    }

    fun prepareHeroPreview(anime: AnimeData, force: Boolean = false) {
        if (anime.id.isBlank() || anime.sourceId.isBlank()) {
            cancelHeroPreview()
            return
        }
        val requestKey = previewRequestKey(anime.id, anime.sourceId)
        val currentState = _heroPreviewState.value
        if (!force && heroPreviewRequestKey == requestKey && heroPreviewJob?.isActive == true) {
            return
        }
        if (!force && currentState is HeroPreviewState.Ready &&
            currentState.spec.navigateToPlayerArg.animeId == anime.id &&
            currentState.spec.navigateToPlayerArg.sourceId == anime.sourceId
        ) {
            return
        }

        val generation = heroPreviewGeneration.incrementAndGet()
        heroPreviewJob?.cancel()
        heroPreviewRequestKey = requestKey
        _heroPreviewState.value = HeroPreviewState.Loading(requestKey)
        heroPreviewJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val spec = preparePreviewWithRetry {
                    val detail = repository.fetchDetailPage(anime.id, anime.sourceId)
                    val selection = selectPreviewEpisode(detail, anime.id, anime.sourceId)
                    repository.previewSpec(anime, detail, selection, requestKey, generation)
                }
                publishHeroPreview(
                    generation,
                    HeroPreviewState.Ready(spec)
                )
            } catch (exception: Exception) {
                if (exception is CancellationException) throw exception
                Log.e("hero-preview", "準備首頁預覽失敗", exception)
                publishHeroPreview(
                    generation,
                    HeroPreviewState.Error(
                        requestKey = requestKey,
                        message = exception.message ?: "預覽影片載入失敗"
                    )
                )
            } finally {
                if (heroPreviewGeneration.get() == generation) {
                    heroPreviewJob = null
                    heroPreviewRequestKey = null
                }
            }
        }
    }

    fun cancelHeroPreview() {
        heroPreviewGeneration.incrementAndGet()
        heroPreviewJob?.cancel()
        heroPreviewJob = null
        heroPreviewRequestKey = null
        _heroPreviewState.value = HeroPreviewState.Idle
    }

    private fun publishHeroPreview(generation: Long, state: HeroPreviewState) {
        if (heroPreviewGeneration.get() == generation) {
            _heroPreviewState.value = state
        }
    }

    private fun selectPreviewEpisode(
        detail: AnimeDetailPageData,
        animeId: String,
        sourceId: String
    ): PreviewEpisodeSelection {
        val id = animeIdentity(animeId)
        val owner = authRepository.session.value.historyKey
        val saved = videoHistoryDao.queryLatestForPreview(owner, id, "cycani:$id", sourceId)
        val linked = if (owner == GUEST_HISTORY) guestResume[previewRequestKey(animeId, sourceId)] else null
        val local = listOfNotNull(saved, linked).maxByOrNull { it.updateTime }
        return previewEpisode(detail, remoteHeroPreviewHistory[previewRequestKey(animeId, sourceId)], local, TvOptions.playbackLineFor(sourceId))
            ?: throw PreviewPreparationException("未有可播放集數")
    }

    private suspend fun <T> homeSection(block: suspend () -> T): T? = try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        Log.w("tv-home-sync", "暫時未能更新首頁內容", error)
        null
    }

    private suspend fun loadHomeRows() = coroutineScope {
        if (currentSourceId == EnglishSource.ID) return@coroutineScope null
        lastSyncedContentStartedAtMs.set(System.currentTimeMillis())
        val home = homeSection { authRepository.fetchTvHome() }
        // Recommendations and films can render while the daily schedule retries.
        home?.recommendations?.takeIf { it.isNotEmpty() }?.let { _recommendations.value = it }
        home?.theaterItems?.takeIf { it.isNotEmpty() }?.let { _theaterItems.value = it }
        val schedule = home?.schedule?.takeIf { it.timeline.getOrNull(it.current)?.second?.isNotEmpty() == true }
            ?: homeSection { authRepository.fetchPublicSchedule() } ?: home?.schedule
        val all = schedule?.timeline.orEmpty().flatMap { it.second }
        val today = home?.todayUpdates.orEmpty().ifEmpty {
            schedule?.let { it.timeline.getOrNull(it.current)?.second }.orEmpty()
        }
        // Publish whichever sections succeeded, retaining the last good rows on temporary errors.
        val picks = home?.recommendations.orEmpty().ifEmpty { all.distinctBy { it.id }.take(20) }
        if (picks.isNotEmpty()) _recommendations.value = withCurrentScheduleStatus(picks, all)
        if (today.isNotEmpty()) _todayUpdates.value = withCurrentScheduleStatus(today, all)
        val films = home?.theaterItems.orEmpty().ifEmpty {
            homeSection { authRepository.fetchPublicTheaterItems() }.orEmpty()
        }.ifEmpty {
            homeSection { authRepository.fetchCatalogPage(mapOf("type_id" to "21"), 1, 18) }?.animeList.orEmpty()
        }
        if (films.isNotEmpty()) _theaterItems.value = withCurrentScheduleStatus(films, all)
        schedule
    }

    private suspend fun loadSyncedContent(owner: String, englishWeek: Deferred<UpdateTimeLine?>?) {
        val source = currentSourceId
        val schedule = loadHomeRows()
        if (owner != authRepository.session.value.historyKey) return
        val localHistory = videoHistoryDao.queryAllHistoryRecords(owner)

        runCatching { authRepository.fetchTvLibrary(sourceId = source) }
            .onSuccess { payload ->
                if (owner != authRepository.session.value.historyKey || source != currentSourceId) return
                _completedAnimeIds.value = payload.completedWatching.mapTo(HashSet()) { animeIdentity(it.id) }
                replaceRemoteHeroPreviewHistory(
                    payload.historyItems.mapIndexed { index, history ->
                        history.toPreviewHistory((payload.historyItems.size - index).toLong())
                    }
                )
                val latest = payload.historyItems.map { it.toVideoHistoryEntity() }.latestPerShow()
                val inProgress = payload.continueWatching.filter { it.sourceId + ":" + it.id in latest }
                val watched = lastWatchedLookup(payload.historyItems, localHistory)
                fun publish(week: UpdateTimeLine?) {
                    if (owner != authRepository.session.value.historyKey || source != currentSourceId) return
                    val favorites = applyFavoriteNewEpisodeBadges(payload.favorites, week, payload.historyItems, localHistory)
                    val upNext = buildHomeUpNext(inProgress, favorites, watched)
                    _syncedRows.value = if (upNext.isEmpty()) emptyList() else listOf(NamedValue(HOME_UP_NEXT_TITLE, upNext))
                }
                // Do not hold back the viewer's existing resume shelf while the schedule loads.
                publish(schedule)
                if (payload.favorites.isNotEmpty()) englishWeek?.await()?.let(::publish)
            }
            .onFailure {
                if (it is CancellationException) throw it
                Log.e("tv-library-sync", "載入帳戶收藏及紀錄失敗", it)
            }
    }

    private var nextNoticeCheck = 0L
    private var pending = emptyList<TvNotice>()
    internal suspend fun nextNotice(): TvNotice? {
        val clock = android.os.SystemClock.elapsedRealtime()
        if (clock >= nextNoticeCheck) {
            pending = try { authRepository.notices() }
                catch (error: kotlinx.coroutines.CancellationException) { throw error }
                catch (_: Exception) { emptyList() }
            nextNoticeCheck = clock + 300_000L
        }
        return nextPendingNotice()
    }
    internal fun nextPendingNotice(): TvNotice? = pending.firstOrNull {
        (it.until == 0L || it.until > System.currentTimeMillis()) && !_sp.getBoolean("notice." + it.id,false)
    }
    internal fun dismissNotice(n: TvNotice) { _sp.edit().putBoolean("notice." + n.id,true).apply() }

    private suspend fun loadGuestContent(
        favorites: List<com.jing.sakura.auth.FavoritePayload>, englishWeek: Deferred<UpdateTimeLine?>?
    ) {
        val source = currentSourceId
        replaceRemoteHeroPreviewHistory(emptyList())
        guestResume.clear()
        val schedule = if (favorites.isNotEmpty() && englishWeek != null) englishWeek.await() else loadHomeRows()
        val localHistory = videoHistoryDao.queryAllHistoryRecords(GUEST_HISTORY)
        val native = localHistory.filter { it.sourceId == source }
        fun publish(records: List<VideoHistoryEntity>) {
            val recent = records.sortedByDescending { it.updateTime }.distinctBy { animeIdentity(it.animeId) }
                .take(GUEST_CONTINUE_WATCHING_LIMIT)
                .map(VideoHistoryEntity::toLocalAnimeData)
            val favoriteAnime = applyFavoriteNewEpisodeBadges(
                favorites = favorites.map { it.toAnimeData() },
                schedule = schedule,
                remoteHistory = emptyList(),
                localHistory = records
            )
            val entries = buildHomeUpNext(
                inProgress = recent,
                favorites = favoriteAnime,
                lastWatchedAt = lastWatchedLookup(emptyList(), records)
            ).filter { it.sourceId == currentSourceId }
            if (authRepository.session.value != null || source != currentSourceId) return
            _syncedRows.value = buildList {
                if (entries.isNotEmpty()) add(NamedValue(HOME_UP_NEXT_TITLE, entries))
            }
        }
        publish(native)
        repository.episodeLinks.resolve(localHistory, GUEST_HISTORY, source, latestOnly = true) { links ->
            if (authRepository.session.value != null || source != currentSourceId) return@resolve
            for (entry in links) with(entry.displayed) {
                guestResume.putIfAbsent(previewRequestKey(animeId, sourceId), this)
            }
            publish(native + links.map { it.displayed })
        }
        if (authRepository.session.value != null || source != currentSourceId) return
        val entries = _syncedRows.value.firstOrNull { it.name == HOME_UP_NEXT_TITLE }?.value ?: return
        val updated = authRepository.withCatalogRatings(entries, refreshPosters = true)
        if (authRepository.session.value == null && source == currentSourceId)
            _syncedRows.value = listOf(NamedValue(HOME_UP_NEXT_TITLE, updated))
    }

    private fun clearSyncedContent() {
        replaceRemoteHeroPreviewHistory(emptyList())
        _recommendations.value = emptyList()
        _syncedRows.value = emptyList()
        _completedAnimeIds.value = emptySet()
        _todayUpdates.value = emptyList()
        _theaterItems.value = emptyList()
    }

    private class PreviewPreparationException(message: String) : Exception(message)

    private fun previewRequestKey(animeId: String, sourceId: String): String =
        "$sourceId:${animeIdentity(animeId)}"

    private companion object {
        const val HERO_DESCRIPTION_PREFETCH_LIMIT = 12
        const val GUEST_CONTINUE_WATCHING_LIMIT = 24
        const val SYNCED_CONTENT_REFRESH_DEBOUNCE_MS = 750L
    }

}

private fun VideoHistoryEntity.toLocalAnimeData(): AnimeData = AnimeData(
    id = animeId,
    url = "",
    title = animeName,
    currentEpisode = lastEpisodeName,
    imageUrl = coverUrl,
    sourceId = sourceId
)
