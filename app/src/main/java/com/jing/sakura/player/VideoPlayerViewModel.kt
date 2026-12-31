package com.jing.sakura.player

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jing.sakura.auth.AnimeRatingPayload
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.historyKey
import com.jing.sakura.auth.CloudTimestamp
import com.jing.sakura.auth.PlaybackHistoryPayload
import com.jing.sakura.auth.PlaybackHistorySyncQueue
import com.jing.sakura.auth.PlaybackHistorySyncScheduler
import com.jing.sakura.auth.PlaybackSegments
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.data.AnimePlayListEpisode
import com.jing.sakura.data.Resource
import com.jing.sakura.http.preferredPosterUrl
import com.jing.sakura.repo.EnglishSegments
import com.jing.sakura.repo.WebPageRepository
import com.jing.sakura.history.webIndex
import com.jing.sakura.room.VideoHistoryDao
import com.jing.sakura.room.VideoHistoryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID


class VideoPlayerViewModel(
    val anime: NavigateToPlayerArg,
    private val repository: WebPageRepository,
    private val videoHistoryDao: VideoHistoryDao,
    private val authRepository: AulamaAuthRepository,
    private val historySyncQueue: PlaybackHistorySyncQueue,
    restored: Bundle
) : ViewModel() {

    private val TAG = VideoPlayerViewModel::class.java.simpleName
    // An in-flight write always belongs to the player that started it, even after logout.
    private val playbackAccount = authRepository.session.value
    private val historyOwner = playbackAccount.historyKey
    internal val ownerChanged = restored.containsKey("owner") && restored.getString("owner") != historyOwner

    private val englishPlayback = anime.sourceId == com.jing.sakura.repo.EnglishSource.ID
    internal val allowComments get() = authRepository.session.value != null || authRepository.trialActive
    internal fun commentEpisode(index: Int): EnglishEpisode? {
        if (!englishPlayback || !allowComments) return null
        val episode = _playList.getOrNull(index) ?: return null
        return EnglishStream.decode(episode.episodeId)?.takeIf { !it.dub && it.showId == anime.animeId }
    }

    internal suspend fun translationCandidates(episode: EnglishEpisode): List<Cue>? {
        if (!allowComments || commentEpisode(playIndex) != episode) return null
        val index = episode.webIndex() ?: return null
        val knownDurationMs = videoDuration.takeIf { it >= 60_000L } ?: activeEnglishSegments?.episodeLengthMs
        val body = authRepository.chineseDanmakuForTranslation(episode.showId, index, "en${episode.server}", knownDurationMs) ?: return null
        // Keep raw comments out of the renderer. The backend already applied this line's offset.
        return withContext(Dispatchers.Default) { parseTranslationCandidates(body) }
    }

    internal suspend fun comments(index: Int, language: TvLanguage): List<Cue>? {
        if (!allowComments) return null
        val episode = _playList.getOrNull(index) ?: return null
        if (englishPlayback) {
            val selected = EnglishStream.decode(episode.episodeId)?.takeIf { it.showId == anime.animeId }
                ?: return emptyList()
            // Use the selected edition, even when its video is served from a combined season.
            return EnglishDanmaku.load(selected)
        }
        // Older history and external links can still point at a Chinese provider.
        if (language == TvLanguage.English) return emptyList()
        val track = (_videoUrl.value as? Resource.Success)?.data
            ?.takeIf { it.episode.episodeId == episode.episodeId }?.danmakuTrack
        return withContext(Dispatchers.IO) {
            val source = repository.requireAnimationSource(repository.resolveAnimationSourceId(anime.sourceId))
            val route = (source as? com.jing.sakura.repo.CycaniSource)?.danmakuRoute(episode.episodeId)
            val knownDurationMs = videoDuration.takeIf { it >= 60_000L } ?: _playbackSegments.value?.episodeLengthMs
            authRepository.episodeDanmaku(anime.animeId, index, language == TvLanguage.Simplified,
                route?.first ?: "cycani", route?.second, track, knownDurationMs)?.let { parseDanmaku(it, language) }
        }
    }

    private var _playList = emptyList<AnimePlayListEpisode>()
    private val playbackPlaylists = anime.playlists
    private var currentPlaylistIndex = anime.playlistIndex

    private var _saveHistoryJob: Job? = null
    private var exiting = false
    private var lastSnapshotTime = 0L
    private var playingIndex = 0
    private var playingPlaylistIndex = 0
    private var playingCount = 1

    @Volatile
    private var lastRemoteSyncAt = 0L
    private var lastLinkedEpisode: String? = null

    private var playSessionId = UUID.randomUUID().toString()

    @Volatile
    private var currentPlayPosition: Long = 0L

    @Volatile
    private var videoDuration: Long = 0L

    val playList: List<AnimePlayListEpisode>
        get() = _playList

    private val _playIndex = MutableStateFlow(-1)
    val playIndex: Int
        get() = _playIndex.value

    private val _playerSubTitle = MutableStateFlow("")

    val playerSubTitle: MutableStateFlow<String>
        get() = _playerSubTitle

    private val _videoUrl = MutableStateFlow<Resource<EpisodeUrlAndHistory>>(Resource.Loading)
    val videoUrl: StateFlow<Resource<EpisodeUrlAndHistory>>
        get() = _videoUrl

    private val _playbackSegments = MutableStateFlow<PlaybackSegments?>(null)
    val playbackSegments: StateFlow<PlaybackSegments?>
        get() = _playbackSegments

    @Volatile
    private var playingEpisode: AnimePlayListEpisode? = null

    @Volatile
    private var forcedCompletedEpisodeId: String? = null

    private var loadVideoJob: Pair<AnimePlayListEpisode, Job>? = null
    private var playbackSegmentsJob: Job? = null

    // Keep the actual playing line's timing even when skip prompts are disabled.
    private var activeEnglishSegments: PlaybackSegments? = null

    private fun updateEnglishTiming(segments: PlaybackSegments?) {
        activeEnglishSegments = segments
        _playbackSegments.value = segments.takeIf { TvOptions.introPrompt || TvOptions.outroPrompt }
    }

    internal fun onActualVideoDuration(durationMs: Long) {
        if (durationMs < 60_000L) return
        videoDuration = durationMs
        if (englishPlayback) {
            val current = activeEnglishSegments ?: return
            val aligned = EnglishSegments.alignByDurationDelta(current, durationMs)
            if (aligned !== current) {
                _playList.getOrNull(playIndex)?.episodeId?.let { id ->
                    EnglishStream.decode(id)?.copy(dub = false)?.let { selected ->
                        EnglishPlaybackTiming.remember(selected.id, aligned)
                    }
                }
                updateEnglishTiming(aligned)
            }
            return
        }
        val current = _playbackSegments.value ?: return
        val aligned = EnglishSegments.alignByDurationDelta(current, durationMs)
        if (aligned !== current) {
            _playbackSegments.value = aligned
        }
    }

    // An uncached shared timeline can arrive after the video is ready. Retry once
    // in the background without restarting playback or moving the current frame.
    private fun applyEnglishTiming(id: String, native: PlaybackSegments?) {
        playbackSegmentsJob?.cancel()
        updateEnglishTiming(native)
        if (native?.pendingCanonical != true) return
        val selected = EnglishStream.decode(id)?.copy(dub = false) ?: return
        playbackSegmentsJob = viewModelScope.launch {
            val base = try {
                authRepository.fetchPlaybackSegments(anime.animeId, selected.id, selected.number - 1)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            } ?: return@launch
            ensureActive()
            if (_playList.getOrNull(playIndex)?.episodeId != id ||
                authRepository.session.value.historyKey != historyOwner || activeEnglishSegments !== native) return@launch
            val timing = EnglishSegments.resolve(native, base, native.episodeLengthMs)
            EnglishPlaybackTiming.remember(selected.id, timing)
            updateEnglishTiming(timing)
        }
    }

    private data class PendingStart(
        val episodeId: String,
        val positionMs: Long,
        val playWhenReady: Boolean? = null,
        val sourceOffsetMs: Long? = null,
        val sourceEpisodeId: String? = null,
        val sourceEpisodeIndex: Int? = null,
        val sourceEnglishSegments: PlaybackSegments? = null,
        // A restored playhead already belongs to the target stream, even if its offset is non-zero.
        val restoredMac: Boolean? = null
    )
    private var pendingStart: PendingStart? = null
    private var previewSourceConsumed = false

    private class Ahead(val line: Int, val index: Int, val readyAtMs: Long, val data: EpisodeUrlAndHistory)
    private var ahead: Ahead? = null

    internal suspend fun resolveNext(): EpisodeUrlAndHistory? {
        val line = currentPlaylistIndex
        val index = findNextEpisodeIndex() ?: return null
        val episode = _playList[index]
        if (authRepository.session.value.historyKey != historyOwner) return null
        val result = repository.resolveEpisode(videoHistoryDao, historyOwner, anime.sourceId, anime.animeId, episode)
            .getOrNull() ?: return null
        if (line != currentPlaylistIndex || index != findNextEpisodeIndex() ||
            authRepository.session.value.historyKey != historyOwner) return null
        ahead = Ahead(line, index, SystemClock.elapsedRealtime(), result)
        return result
    }

    internal fun clearNext() { ahead = null }

    internal suspend fun refreshExpiredSource(current: EpisodeUrlAndHistory): EpisodeUrlAndHistory? {
        val line = currentPlaylistIndex
        val index = playIndex
        val owner = authRepository.session.value?.accessToken
        val initialResult = _videoUrl.value
        fun stillCurrent() = line == currentPlaylistIndex && index == playIndex &&
            (!englishPlayback || _videoUrl.value === initialResult) &&
            _playList.getOrNull(index) == current.episode &&
            authRepository.session.value?.accessToken == owner && authRepository.session.value?.isExpired() != true &&
            authRepository.session.value.historyKey == historyOwner
        if (!stillCurrent()) return null
        val source = repository.requireAnimationSource(anime.sourceId)
        val fresh = withContext(Dispatchers.IO) {
            when (source) {
                is com.jing.sakura.repo.CycaniSource -> source.refreshVideoUrl(current.episode.episodeId).getOrNull()
                is com.jing.sakura.repo.EnglishSource -> source.fetchVideoUrl(anime.animeId, current.episode.episodeId).getOrNull()
                else -> null
            }
        } ?: return null
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!stillCurrent()) return null
        if (englishPlayback) applyEnglishTiming(current.episode.episodeId, fresh.englishSegments)
        return current.copy(videoUrl = fresh.url, headers = fresh.headers, previewHandoffId = null,
            fallbackUrls = fresh.fallbackUrls, danmakuTrack = fresh.danmakuTrack,
            englishCaptions = fresh.englishCaptions, englishSegments = fresh.englishSegments,
            subtitleTracks = fresh.subtitleTracks)
    }

    @Volatile
    private var seasonFinale: SeasonFinaleContent? = null
    private var seasonFinaleJob: Job? = null
    private var englishFinaleEpisodeId: String? = null
    private var seasonFinaleShownEpisodeId: String? = null


    init {
        viewModelScope.launch {
            _playIndex.collectLatest { index ->
                if (index >= 0) {
                    val episode = _playList[index]
                    _playerSubTitle.emit(episode.episode)
                    _playbackSegments.emit(null)
                    fetchVideoUrl(episode, episodeIndex = index)
                    fetchPlaybackSegments(episode, index)
                    prepareSeasonFinale(index)
                }
            }
        }
        if (!ownerChanged) initPlayback(restored)
    }

    fun changePlayingEpisode(episode: AnimePlayListEpisode) {
        if (playingEpisode?.episodeId != episode.episodeId) {
            playSessionId = UUID.randomUUID().toString()
            lastRemoteSyncAt = 0L
            forcedCompletedEpisodeId = null
        }
        // The selected index may change before the next stream actually takes over.
        playingIndex = playIndex.coerceAtLeast(0)
        playingPlaylistIndex = currentPlaylistIndex
        playingCount = playList.size.coerceAtLeast(1)
        this.playingEpisode = episode
    }

    private fun canResume(source: EpisodeUrlAndHistory) =
        !exiting && playingIndex == playIndex && playingPlaylistIndex == currentPlaylistIndex &&
            source.episode == playingEpisode && _videoUrl.value.getOrNull()?.episode == source.episode &&
            forcedCompletedEpisodeId != source.episode.episodeId && authRepository.session.value.historyKey == historyOwner

    // An Android task can outlive the process. Keep only coordinates into its immutable launch
    // playlists, never a signed media URL, headers, preview token or decoder state.
    internal fun playbackCheckpoint(play: Boolean?, resumeMac: Boolean?): Bundle? {
        val source = _videoUrl.value.getOrNull()?.takeIf(::canResume) ?: return null
        val playing = play ?: source.sourceSwitchPlaying ?: return null
        return Bundle().apply {
            putString("owner", historyOwner)
            putString("anime", anime.animeId)
            putString("source", anime.sourceId)
            putInt("line", playingPlaylistIndex)
            putInt("slot", playingIndex)
            putString("label", source.episode.episode)
            putLong("position", if (play == null) source.lastPlayPosition else currentPlayPosition)
            putBoolean("playing", playing)
            putBoolean("mac", resumeMac ?: source.resumeMac)
        }
    }

    // The STARTED collector replays this value after the decoder has been released.
    // Resume the actual stream (including refreshed URLs) without claiming a preview twice.
    internal fun rememberInterruptedPlayback(
        source: EpisodeUrlAndHistory, playWhenReady: Boolean, resumeMac: Boolean = false
    ): EpisodeUrlAndHistory? {
        if (!canResume(source)) return null
        _videoUrl.value = Resource.Success(source.copy(
            lastPlayPosition = currentPlayPosition,
            videoDuration = videoDuration.takeIf { it > 0L } ?: source.videoDuration,
            sourceSwitchPlaying = playWhenReady,
            previewHandoffId = null,
            resumeMac = resumeMac
        ))
        // StateFlow keeps the previous instance when the checkpoint is equal.
        return _videoUrl.value.getOrNull()
    }

    private fun initPlayback(restored: Bundle) {
        viewModelScope.launch {
            if (restored.getString("anime") == anime.animeId && restored.getString("source") == anime.sourceId) {
                val line = restored.getInt("line", -2)
                val slot = restored.getInt("slot", -1)
                val position = restored.getLong("position", -1L)
                val list = if (line == -1) anime.playlist else playbackPlaylists.getOrNull(line)?.episodeList
                val episode = list?.getOrNull(slot)
                if (list != null && episode != null && position >= 0L && episode.episode == restored.getString("label")) {
                    _playList = list
                    currentPlaylistIndex = line
                    previewSourceConsumed = true
                    pendingStart = PendingStart(episode.episodeId, position, restored.getBoolean("playing"),
                        sourceEpisodeId = episode.episodeId, sourceEpisodeIndex = slot, restoredMac = restored.getBoolean("mac"))
                    _playIndex.emit(slot)
                    return@launch
                }
            }
            val initialPlaylist = playbackPlaylists.getOrNull(anime.playlistIndex)
                ?.episodeList
                ?.takeIf { it.isNotEmpty() }
            this@VideoPlayerViewModel._playList = initialPlaylist ?: anime.playlist
            if (initialPlaylist == null) currentPlaylistIndex = -1
            val start = anime.playIndex.coerceIn(_playList.indices)
            if (anime.resumePositionMs >= 0) {
                val episodeId = _playList[start].episodeId
                // A claimed or expired preview already reports the target player's media time.
                val sourceId = if (englishPlayback) {
                    anime.resumeSourceEpisodeId?.takeIf { anime.previewHandoffId == null } ?: episodeId
                } else null
                pendingStart = PendingStart(episodeId, anime.resumePositionMs,
                    sourceEpisodeId = sourceId, sourceEnglishSegments = EnglishPlaybackTiming.cached(sourceId))
            }
            _playIndex.emit(start)
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun fetchVideoUrl(
        episode: AnimePlayListEpisode,
        force: Boolean = false,
        episodeIndex: Int = _playIndex.value
    ) {
        val job = loadVideoJob
        if (!force && job != null && job.first == episode) {
            return
        }
        job?.second?.cancel()
        if (englishPlayback) playbackSegmentsJob?.cancel()
        // Keep a switch (including a paused position) through a failed lookup. A
        // different episode must never inherit its position or its play state.
        pendingStart = pendingStart?.takeIf { it.episodeId == episode.episodeId }
        val start = pendingStart
        val nextJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            _videoUrl.value = Resource.Loading
            try {
                val preview = if (!previewSourceConsumed) {
                    previewSourceConsumed = true
                    PreviewPlaybackHandoff.source(anime, episode.episodeId)
                } else null
                val next = ahead?.takeIf {
                    !force && start == null && it.line == currentPlaylistIndex && it.index == playIndex &&
                        it.data.episode == episode && SystemClock.elapsedRealtime() - it.readyAtMs <= 90_000 &&
                        authRepository.session.value.historyKey == historyOwner
                }
                ahead = null
                var switchedTargetSegments: PlaybackSegments? = null
                val result = when {
                    preview != null -> Resource.Success(EpisodeUrlAndHistory(
                        videoUrl = preview.url,
                        videoDuration = preview.durationMs,
                        lastPlayPosition = preview.positionMs,
                        headers = preview.headers,
                        episode = episode,
                        previewHandoffId = anime.previewHandoffId,
                        danmakuTrack = preview.danmakuTrack,
                        englishCaptions = preview.englishCaptions,
                        englishSegments = preview.englishSegments,
                        subtitleTracks = preview.subtitleTracks
                    ))
                    next != null -> Resource.Success(next.data)
                    else -> {
                        val needsLineOffsetAlign = start != null && start.playWhenReady != null &&
                            !englishPlayback && episodeIndex >= 0 && start.restoredMac == null
                        if (needsLineOffsetAlign && start != null) {
                            coroutineScope {
                                val resolvedDeferred = async {
                                    repository.resolveEpisode(videoHistoryDao, historyOwner,
                                        anime.sourceId, anime.animeId, episode)
                                }
                                val targetSegmentsDeferred = async(Dispatchers.IO) {
                                    withTimeoutOrNull(2_000L) {
                                        runCatching {
                                            authRepository.fetchPlaybackSegments(
                                                animeId = anime.animeId,
                                                episodeId = episode.episodeId,
                                                episodeIndex = episodeIndex
                                            )
                                        }.getOrNull()
                                    }
                                }
                                val sourceSegmentsDeferred = if (
                                    start.sourceOffsetMs == null &&
                                    !start.sourceEpisodeId.isNullOrBlank() &&
                                    (start.sourceEpisodeIndex ?: -1) >= 0
                                ) {
                                    async(Dispatchers.IO) {
                                        withTimeoutOrNull(1_500L) {
                                            runCatching {
                                                authRepository.fetchPlaybackSegments(
                                                    animeId = anime.animeId,
                                                    episodeId = start.sourceEpisodeId,
                                                    episodeIndex = start.sourceEpisodeIndex!!
                                                )
                                            }.getOrNull()
                                        }
                                    }
                                } else null
                                val resolved = resolvedDeferred.await()
                                val targetSegments = targetSegmentsDeferred.await()
                                val sourceSegments = sourceSegmentsDeferred?.await()
                                switchedTargetSegments = targetSegments
                                if (resolved is Resource.Success) {
                                    val fromOffsetMs = start.sourceOffsetMs ?: sourceSegments?.offsetMs ?: 0L
                                    val toOffsetMs = targetSegments?.offsetMs ?: 0L
                                    val adjustedPositionMs = PlaybackLineOffsetPolicy.shiftPositionMs(
                                        positionMs = start.positionMs,
                                        fromOffsetMs = fromOffsetMs,
                                        toOffsetMs = toOffsetMs,
                                        targetDurationMs = resolved.data.videoDuration
                                    )
                                    Resource.Success(
                                        resolved.data.copy(
                                            lastPlayPosition = adjustedPositionMs,
                                            sourceSwitchPlaying = start.playWhenReady
                                        )
                                    )
                                } else resolved
                            }
                        } else {
                            val resolved = repository.resolveEpisode(videoHistoryDao, historyOwner,
                                anime.sourceId, anime.animeId, episode)
                            if (start != null && resolved is Resource.Success) {
                                val data = if (englishPlayback) EnglishPlaybackTiming.resume(
                                    resolved.data, start.positionMs, start.playWhenReady,
                                    start.sourceEpisodeId, start.sourceEnglishSegments
                                ) else resolved.data.copy(lastPlayPosition = start.positionMs,
                                    sourceSwitchPlaying = start.playWhenReady)
                                Resource.Success(data.copy(resumeMac = start.restoredMac == true))
                            } else resolved
                        }
                    }
                }
                coroutineContext.ensureActive()
                if (result is Resource.Success) pendingStart = null
                if (englishPlayback) {
                    applyEnglishTiming(episode.episodeId, result.getOrNull()?.englishSegments)
                } else if (switchedTargetSegments != null && (TvOptions.introPrompt || TvOptions.outroPrompt)) {
                    val activeEpisodeId = _playList.getOrNull(_playIndex.value)?.episodeId
                    if (activeEpisodeId == episode.episodeId) {
                        _playbackSegments.value = switchedTargetSegments
                    }
                }
                _videoUrl.value = result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                Log.e(TAG, "Episode lookup failed: ${e.javaClass.simpleName}")
                _videoUrl.value = Resource.Error(e.message.orEmpty())
            } finally {
                if (loadVideoJob?.second === coroutineContext[Job]) loadVideoJob = null
            }
        }
        loadVideoJob = episode to nextJob
        nextJob.start()
    }

    private fun fetchPlaybackSegments(episode: AnimePlayListEpisode, index: Int) {
        if (englishPlayback) return
        playbackSegmentsJob?.cancel()
        if (!TvOptions.introPrompt && !TvOptions.outroPrompt) return
        val episodeId = episode.episodeId
        playbackSegmentsJob = viewModelScope.launch(Dispatchers.IO) {
            var segments: PlaybackSegments? = null
            for (attempt in 1..PlaybackSegmentsRetryPolicy.MAX_ATTEMPTS) {
                val result = runCatching {
                    authRepository.fetchPlaybackSegments(
                        animeId = anime.animeId,
                        episodeId = episodeId,
                        episodeIndex = index
                    )
                }.onFailure { error ->
                    if (error !is CancellationException) {
                        Log.w(TAG, "Playback segments request failed (attempt $attempt/${PlaybackSegmentsRetryPolicy.MAX_ATTEMPTS})", error)
                    }
                }
                result.exceptionOrNull()?.let { error ->
                    if (error is CancellationException) throw error
                }
                segments = result.getOrNull()
                if (segments != null) break

                val retryDelayMs = PlaybackSegmentsRetryPolicy.retryDelayAfter(attempt) ?: break
                Log.w(TAG, "Playback segments unavailable; retrying attempt ${attempt + 1}/${PlaybackSegmentsRetryPolicy.MAX_ATTEMPTS}")
                delay(retryDelayMs)
            }
            val activeEpisodeId = _playList.getOrNull(_playIndex.value)?.episodeId
            if (PlaybackSegmentsRetryPolicy.belongsToActiveEpisode(
                    activeIndex = _playIndex.value,
                    activeEpisodeId = activeEpisodeId,
                    requestIndex = index,
                    requestEpisodeId = episodeId
                )
            ) {
                _playbackSegments.emit(segments)
            } else {
                Log.w(TAG, "Ignoring stale playback segments response")
            }
        }
    }

    internal fun finalePosterUrl(): String? {
        val content = seasonFinale ?: return null
        return content.posterUrl.takeIf { it.isNotBlank() && playIndex == _playList.lastIndex &&
            SeasonFinalePolicy.seriesHasFinished(content.completion) }
    }

    private fun prepareSeasonFinale(index: Int) {
        val viewer = authRepository.session.value ?: return
        if (index != _playList.lastIndex || viewer.historyKey != historyOwner) return
        val episodeId = _playList.getOrNull(index)?.episodeId ?: return
        if (englishPlayback && englishFinaleEpisodeId != episodeId) {
            seasonFinaleJob?.cancel()
            seasonFinale = null
            englishFinaleEpisodeId = episodeId
        }
        if (seasonFinale != null || seasonFinaleJob?.isActive == true) return
        seasonFinaleJob = viewModelScope.launch {
            val detail = withContext(Dispatchers.IO) {
                runCatching {
                    if (englishPlayback) authRepository.fetchEnglishRelated(anime.animeId, episodeId)
                    else authRepository.fetchTvAnimeDetail(anime.animeId)
                }.onFailure { if (it is CancellationException) throw it }.getOrNull()
            } ?: return@launch
            if (authRepository.session.value != viewer ||
                (englishPlayback && _playList.lastOrNull()?.episodeId != episodeId)) return@launch
            val catalogItem = detail.catalogItem
            val prepared = SeasonFinaleContent(
                animeId = anime.animeId,
                title = anime.animeName.ifBlank { catalogItem?.title.orEmpty() },
                posterUrl = preferredPosterUrl(anime.coverUrl, catalogItem?.imageUrl.orEmpty()),
                completion = detail.completion,
                savedRating = null,
                nextWatch = SeasonFinalePolicy.nextWatchCandidates(
                    selfId = anime.animeId,
                    related = detail.related,
                    recommendations = detail.recommendations
                ),
                catalogItem = catalogItem
            )
            seasonFinale = prepared
            // Some detail responses contain only this show or no usable artwork.
            // Prepare the same recommendations as Home without holding up the end event.
            if (prepared.nextWatch.isEmpty() && SeasonFinalePolicy.seriesHasFinished(detail.completion)) {
                val picks = withContext(Dispatchers.IO) {
                    runCatching {
                        if (englishPlayback) authRepository.fetchEnglishRecommendations()
                        else authRepository.fetchRecommendations()
                    }.onFailure { if (it is CancellationException) throw it }.getOrNull()
                }.orEmpty()
                if (seasonFinale === prepared && authRepository.session.value == viewer &&
                    _playList.lastOrNull()?.episodeId == episodeId && picks.isNotEmpty()) {
                    seasonFinale = prepared.copy(nextWatch = SeasonFinalePolicy.nextWatchCandidates(
                        anime.animeId, emptyList(), picks
                    ))
                }
            }
        }
    }

    /** Only a real end event can ask for a rating. Never reuse an unrated snapshot from playback start. */
    suspend fun resolveSeasonFinale(playbackEnded: Boolean): SeasonFinaleContent? {
        val episodeId = playingEpisode?.episodeId ?: return null
        val index = playIndex
        fun stillCurrent() = authRepository.session.value?.historyKey == historyOwner &&
            playingEpisode?.episodeId == episodeId && playIndex == index && seasonFinaleShownEpisodeId != episodeId
        if (!playbackEnded || index != _playList.lastIndex || !stillCurrent()) return null
        prepareSeasonFinale(index)
        withTimeoutOrNull(3_000L) { seasonFinaleJob?.join() }
        val content = seasonFinale ?: return null
        if (!stillCurrent()) return null
        if (englishPlayback) {
            // The server matched this exact final cut. Provider lists can omit a prologue.
            if (englishFinaleEpisodeId != episodeId || !SeasonFinalePolicy.seriesHasFinished(content.completion)) return null
        } else if (!SeasonFinalePolicy.shouldOffer(content.completion, index, _playList.size, playbackEnded)) return null
        val rating = withTimeoutOrNull(3_500L) {
            try {
                authRepository.fetchMyRating(content.animeId, refresh = true)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
        if (!stillCurrent()) return null
        seasonFinaleShownEpisodeId = episodeId
        val ready = seasonFinale?.takeIf { it.animeId == content.animeId } ?: content
        return ready.copy(savedRating = rating).also { seasonFinale = it }
    }

    suspend fun saveSeasonRating(score: Int): Boolean {
        val content = seasonFinale?.takeIf { it.savedRating == 0 } ?: return false
        val item = content.catalogItem
        val saved = withContext(Dispatchers.IO) {
            authRepository.saveRating(
                AnimeRatingPayload(
                    animeId = content.animeId,
                    animeTitle = content.title,
                    poster = content.posterUrl,
                    rating = score,
                    tags = item?.tags.orEmpty()
                        .split('、', ',', '，', '/', '|')
                        .map(String::trim)
                        .filter(String::isNotEmpty),
                    year = item?.year.orEmpty(),
                    sourceRating = item?.rating?.toDoubleOrNull() ?: 0.0,
                    sourceTypeId = anime.sourceId,
                    summary = item?.description.orEmpty()
                ),
                expectedOwner = historyOwner
            )
        }
        if (saved) seasonFinale = content.copy(savedRating = score)
        return saved
    }

    fun playEpisodeOfIndex(index: Int) {
        viewModelScope.launch {
            _playIndex.emit(index)
        }
    }

    internal fun sourceFallbackCandidates(
        excludedPlaylistIndexes: Set<Int> = emptySet()
    ): List<PlaybackSourceFallback> {
        val index = _playIndex.value
        val episode = _playList.getOrNull(index) ?: return emptyList()
        val candidates = PlaybackSourceFallbackPolicy.candidates(
            playlists = playbackPlaylists,
            currentPlaylistIndex = currentPlaylistIndex,
            currentEpisode = episode,
            excludedPlaylistIndexes = excludedPlaylistIndexes
        ).filter { anime.allowsLineTransfer(currentPlaylistIndex, index, it) }
        return TvOptions.playbackLineFor(anime.sourceId).order(candidates, playbackPlaylists) { it.playlistIndex }
    }

    internal fun switchToSourceFallback(
        fallback: PlaybackSourceFallback,
        resumePositionMs: Long?,
        resumePlaying: Boolean = true
    ): Boolean {
        val targetPlaylist = playbackPlaylists.getOrNull(fallback.playlistIndex) ?: return false
        val targetEpisode = targetPlaylist.episodeList.getOrNull(fallback.episodeIndex) ?: return false
        val previousIndex = _playIndex.value
        val previousEpisode = _playList.getOrNull(previousIndex)
        val previousOffsetMs = _playbackSegments.value?.offsetMs
        val pending = pendingStart?.takeIf { it.episodeId == previousEpisode?.episodeId }
        pendingStart = when {
            resumePositionMs == null -> null
            // Manual changes remain available, without transplanting the verified playhead to another cut.
            !anime.allowsLineTransfer(currentPlaylistIndex, previousIndex, fallback) ->
                PendingStart(targetEpisode.episodeId, 0L, resumePlaying)
            pending != null -> pending.copy(episodeId = targetEpisode.episodeId, restoredMac = null)
            playingEpisode?.episodeId == previousEpisode?.episodeId ->
                PendingStart(
                    episodeId = targetEpisode.episodeId,
                    positionMs = resumePositionMs.coerceAtLeast(0L),
                    playWhenReady = resumePlaying,
                    sourceOffsetMs = previousOffsetMs,
                    sourceEpisodeId = previousEpisode?.episodeId,
                    sourceEpisodeIndex = previousIndex.takeIf { it >= 0 },
                    sourceEnglishSegments = activeEnglishSegments
                )
            else -> null // The failed lookup never started. The player may still hold the previous episode.
        }
        _playList = targetPlaylist.episodeList
        currentPlaylistIndex = fallback.playlistIndex
        viewModelScope.launch {
            if (previousIndex == fallback.episodeIndex) {
                _playerSubTitle.emit(targetEpisode.episode)
                _playbackSegments.emit(null)
                fetchVideoUrl(targetEpisode, force = true, episodeIndex = fallback.episodeIndex)
                fetchPlaybackSegments(targetEpisode, fallback.episodeIndex)
                prepareSeasonFinale(fallback.episodeIndex)
            } else {
                _playIndex.emit(fallback.episodeIndex)
            }
        }
        return true
    }

    internal fun currentPlaylistIndex(): Int = currentPlaylistIndex

    internal fun currentEpisodeLabel(): String =
        _playList.getOrNull(_playIndex.value)?.episode.orEmpty()

    fun startSaveHistory() {
        if (exiting || _saveHistoryJob?.isActive == true) return
        // Capture episode, position and timestamp together on the player thread.
        _saveHistoryJob = viewModelScope.launch {
            while (true) {
                com.jing.sakura.TvSession.awaitActive()
                val snapshot = buildHistorySnapshot()
                if (snapshot != null) {
                    withContext(Dispatchers.IO) { saveHistorySnapshot(snapshot, periodic = true) }
                }
                delay(if (snapshot == null) 2000L else 5000L)
            }
        }
    }

    fun stopSaveHistory(leavingPlayer: Boolean = false): Job? {
        if (exiting) return null
        exiting = leavingPlayer
        _saveHistoryJob?.cancel()
        _saveHistoryJob = null
        val snapshot = buildHistorySnapshot() ?: return null
        // Only the local transaction and offline queue must survive activity teardown.
        return viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { saveHistorySnapshot(snapshot) }
                    .onFailure { Log.w(TAG, "Unable to save playback position", it) }
            }
        }
    }

    private fun saveHistorySnapshot(snapshot: HistorySnapshot, periodic: Boolean = false) {
        if (!videoHistoryDao.savePlaybackHistory(snapshot.entity)) return
        if (snapshot.accountKey.isNotBlank()) {
            historySyncQueue.enqueue(snapshot.accountKey, snapshot.payload)
            // One uploader per account. A routine save must not cancel a slow request.
            if (!periodic || snapshot.capturedAt - lastRemoteSyncAt >= REMOTE_SYNC_INTERVAL_MS) {
                PlaybackHistorySyncScheduler.enqueue(com.jing.sakura.SakuraApplication.context, periodicSave = periodic)
                if (periodic) lastRemoteSyncAt = snapshot.capturedAt
            }
        }
        if (periodic && snapshot.entity.episodeId != lastLinkedEpisode) {
            lastLinkedEpisode = snapshot.entity.episodeId
            viewModelScope.launch(Dispatchers.IO) {
                if (authRepository.session.value.historyKey == historyOwner) {
                    repository.episodeLinks.rememberEpisode(snapshot.entity)
                }
            }
        }
    }

    private fun buildHistorySnapshot(forceCompleted: Boolean = false): HistorySnapshot? {
        val episode = playingEpisode ?: return null
        val duration = videoDuration.coerceAtLeast(0L)
        val completed = forceCompleted || forcedCompletedEpisodeId == episode.episodeId
        val position = if (completed) {
            PlaybackCompletionPolicy.completedPosition(duration)
        } else {
            currentPlayPosition.coerceAtLeast(0L)
        }
        if (!completed && duration == 0L && position == 0L) return null
        val now = maxOf(System.currentTimeMillis(), lastSnapshotTime + 1)
        lastSnapshotTime = now
        val entity = VideoHistoryEntity(
                accountKey = historyOwner,
                episodeIndex = playingIndex,
                episodeCount = playingCount,
                animeId = anime.animeId,
                animeName = anime.animeName,
                episodeId = episode.episodeId,
                lastEpisodeName = episode.episode,
                updateTime = now,
                lastPlayTime = position,
                coverUrl = anime.coverUrl,
                videoDuration = duration,
                sourceId = anime.sourceId
            )
        val payload = PlaybackHistoryPayload(
            animeId = anime.animeId,
            animeTitle = anime.animeName,
            poster = anime.coverUrl,
            episodeId = episode.episodeId,
            episodeLabel = episode.episode,
            episodeIndex = entity.episodeIndex,
            episodeCount = entity.episodeCount,
            currentTimeSeconds = position / 1000.0,
            durationSeconds = duration / 1000.0,
            completed = completed || PlaybackCompletionPolicy.isComplete(position, duration),
            sourceTypeId = anime.sourceId,
            playSessionId = playSessionId,
            updatedAt = CloudTimestamp.formatEpochMs(now)
        )
        return HistorySnapshot(
            accountKey = playbackAccount?.account?.email.orEmpty(),
            entity = entity,
            payload = payload,
            capturedAt = now
        )
    }

    fun playNextEpisodeIfExists() {
        val nextIndex = findNextEpisodeIndex()
        if (nextIndex == null || _videoUrl.value !is Resource.Success) return
        playEpisodeOfIndex(nextIndex)
    }

    fun playPreviousEpisodeIfExists() {
        findPreviousEpisodeIndex()?.let(::playEpisodeOfIndex)
    }

    fun playNextEpisodeAdjacent() {
        findNextEpisodeIndex()?.let(::playEpisodeOfIndex)
    }

    fun hasPreviousEpisode(): Boolean = findPreviousEpisodeIndex() != null
    fun hasNextEpisode(): Boolean = findNextEpisodeIndex() != null

    /** Persists a durable completed snapshot before the player leaves the current episode. */
    fun completeCurrentEpisode(onCompleted: () -> Unit = {}) {
        forcedCompletedEpisodeId = playingEpisode?.episodeId
        val snapshot = buildHistorySnapshot(forceCompleted = true)
        if (snapshot == null) {
            onCompleted()
            return
        }
        viewModelScope.launch {
            runCatching {
                withTimeoutOrNull(COMPLETION_SYNC_TIMEOUT_MS) {
                    withContext(Dispatchers.IO) {
                        saveHistorySnapshot(snapshot)
                    }
                }
            }.onFailure { error ->
                Log.w(TAG, "Unable to flush completed playback snapshot", error)
            }
            onCompleted()
        }
    }

    private fun findPreviousEpisodeIndex(): Int? =
        EpisodePlaybackSequencePolicy.previousIndex(_playIndex.value, _playList.size)

    private fun findNextEpisodeIndex(): Int? {
        return EpisodePlaybackSequencePolicy.nextIndex(_playIndex.value, _playList.size)
    }

    fun onPlayPositionChange(currentPosition: Long, duration: Long) {
        this.currentPlayPosition = currentPosition
        this.videoDuration = duration
    }

    // Missing dialogue and incompatible cuts follow the same fallback path as a failed URL.
    fun rejectEnglishSource(positionMs: Long, playWhenReady: Boolean, message: String) {
        if (!englishPlayback) return
        val payload = _videoUrl.value.getOrNull() ?: return
        val id = payload.episode.episodeId
        // The player is stopped before switching. Preserve the user's pause and position for retry too.
        pendingStart = PendingStart(id, positionMs.coerceAtLeast(0L), playWhenReady,
            sourceEpisodeId = id, sourceEnglishSegments = payload.englishSegments)
        _videoUrl.value = Resource.Error(message)
    }

    fun retryLoadEpisode() {
        fetchVideoUrl(playList[_playIndex.value], force = true)
    }

    companion object {
        private const val REMOTE_SYNC_INTERVAL_MS = 15_000L
        private const val COMPLETION_SYNC_TIMEOUT_MS = 2_000L
    }

    private data class HistorySnapshot(
        val accountKey: String,
        val entity: VideoHistoryEntity,
        val payload: PlaybackHistoryPayload,
        val capturedAt: Long
    )
}
