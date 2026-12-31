package com.jing.sakura.compose.common

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.jing.sakura.player.englishPlayback
import com.jing.sakura.player.hasEnglishDialogue
import com.jing.sakura.repo.EnglishEditions
import com.jing.sakura.player.applyEnglishSubtitleStyle
import com.jing.sakura.player.styleEnglishSubtitles
import com.jing.sakura.player.placeEnglishSubtitles
import coil.compose.AsyncImage
import com.jing.sakura.R
import com.jing.sakura.SakuraApplication
import com.jing.sakura.TvOptions
import com.jing.sakura.extend.showShortToast
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.home.HeroPreviewSpec
import com.jing.sakura.home.PreviewTimer
import com.jing.sakura.home.shouldRetryPreviewLoad
import com.jing.sakura.player.NavigateToPlayerArg
import com.jing.sakura.player.PreviewContinuationClock
import com.jing.sakura.player.PreviewPlaybackHandoff
import com.jing.sakura.player.PreviewHandoffLoadControl
import com.jing.sakura.player.tvPlayerBuilder
import com.jing.sakura.player.Tv4kMode
import com.jing.sakura.player.mac.MacSource
import com.jing.sakura.player.mac.MacStandby
import com.jing.sakura.player.mac.MacStreamGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.jing.sakura.player.episodeMediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.koin.androidx.compose.get
import org.koin.core.qualifier.qualifier

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun HeroPreviewPlayer(
    spec: HeroPreviewSpec,
    modifier: Modifier = Modifier,
    playbackEnabled: Boolean = true,
    volume: () -> Float = { 1f },
    onReady: () -> Unit = {},
    onError: (String) -> Unit = {},
    onEnded: () -> Unit = {},
    onContinuePlayback: ((NavigateToPlayerArg) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val okHttpClient: OkHttpClient = get(
        qualifier = qualifier(SakuraApplication.KoinOkHttpClient.MEDIA)
    )
    val currentOnReady by rememberUpdatedState(onReady)
    val currentOnError by rememberUpdatedState(onError)
    val currentOnEnded by rememberUpdatedState(onEnded)
    val currentOnContinuePlayback by rememberUpdatedState(onContinuePlayback)
    val currentVolume by rememberUpdatedState(volume)
    var activeSpec by remember(spec.key) { mutableStateOf(spec) }
    var showPoster by remember { mutableStateOf(true) }
    var displayedKey by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val currentActiveSpec by rememberUpdatedState(activeSpec)
    val currentOuterKey by rememberUpdatedState(spec.key)
    val controller = remember(context, okHttpClient) {
        HeroPreviewController(
            context = context.applicationContext,
            okHttpClient = okHttpClient,
            onReady = {
                showPoster = false
                currentOnReady()
            },
            onError = { message ->
                showPoster = true
                val failed = currentActiveSpec
                val resolver = failed.fallbackResolver
                val outerKey = currentOuterKey
                if (resolver != null) {
                    scope.launch {
                        val next = withContext(Dispatchers.IO) { runCatching { resolver() }.getOrNull() }
                        if (currentOuterKey != outerKey || currentActiveSpec.key != failed.key) return@launch
                        if (next != null) activeSpec = next else currentOnError(message)
                    }
                } else {
                    currentOnError(message)
                }
            },
            onEnded = {
                showPoster = true
                currentOnEnded()
            },
            onContinuePlayback = { currentOnContinuePlayback?.invoke(it) },
            canContinuePlayback = { currentOnContinuePlayback != null }
        )
    }

    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> controller.start()
                Lifecycle.Event.ON_STOP -> controller.release()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            controller.start()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.release()
        }
    }

    LaunchedEffect(activeSpec.key, playbackEnabled) {
        if (displayedKey != activeSpec.key) {
            displayedKey = activeSpec.key
            showPoster = true
        }
        controller.setPlaybackEnabled(playbackEnabled)
        controller.load(activeSpec)
    }

    // Notify only for a visible, successfully decoded fallback. A hidden preload, an
    // automatic choice, and another URL on the same line must all stay silent.
    var notified by remember(spec.key) { mutableStateOf(false) }
    val language = LocalTvLanguage.current
    LaunchedEffect(activeSpec.key, playbackEnabled, showPoster, controller.playingKey) {
        if (!playbackEnabled || showPoster || notified || displayedKey != activeSpec.key ||
            controller.playingKey != activeSpec.key) return@LaunchedEffect
        val arg = activeSpec.navigateToPlayerArg
        val preference = TvOptions.playbackLineFor(arg.sourceId)
        val actual = arg.playlists.getOrNull(arg.playlistIndex)?.name ?: return@LaunchedEffect
        if (preference == PlaybackLinePreference.AUTO || preference.matches(actual) || arg.pinResumeLine ||
            preference.pick(arg.playlists, arg.playlist.getOrNull(arg.playIndex), arg.animeId)?.playlistIndex == arg.playlistIndex)
            return@LaunchedEffect
        delay(180)
        if (controller.playingKey != activeSpec.key || activeSpec.key != currentActiveSpec.key) return@LaunchedEffect
        notified = true
        val chosen = ChineseText.convert(preference.shortLabel, language)
        val destination = ChineseText.convert(actual, language)
        context.showShortToast(when (language) {
            TvLanguage.English -> "$chosen is unavailable. Switched to $destination."
            TvLanguage.Cantonese -> "${chosen} 暫時播唔到，已轉用 $destination"
            else -> ChineseText.convert("${chosen} 暫時無法播放，已切換至 $destination", language)
        })
    }

    val autoEnterMs by TvPreviewPreferences.get(context).timing(PreviewTimer.AutoEnter).collectAsState()
    LaunchedEffect(controller, onContinuePlayback != null, autoEnterMs) {
        controller.setContinuationEnabled(onContinuePlayback != null, autoEnterMs)
    }

    // Audio follows the visual reveal so previews swell in and duck out instead of popping.
    LaunchedEffect(controller) {
        snapshotFlow { currentVolume().coerceIn(0f, 1f) }.collect(controller::setVolume)
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = controller::createPlayerView,
            update = {},
            modifier = Modifier.fillMaxSize()
        )
        if (showPoster && activeSpec.posterUrl.isNotBlank()) {
            AsyncImage(
                model = rememberPosterImageRequest(activeSpec.posterUrl, if (TvOptions.constrained) 720 else 1100, 1580),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@UnstableApi
internal class HeroPreviewController(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val onReady: () -> Unit,
    private val onError: (String) -> Unit,
    private val onEnded: () -> Unit,
    private val onContinuePlayback: (NavigateToPlayerArg) -> Unit = {},
    private val canContinuePlayback: () -> Boolean = { true }
) {
    private var playerView: PlayerView? = null
    private var player: ExoPlayer? = null
    private var trackSelector: DefaultTrackSelector? = null
    private var loadControl: PreviewHandoffLoadControl? = null
    private var pendingSpec: HeroPreviewSpec? = null
    private var loadedKey: String? = null
    private var mac: MacStandby.Preview? = null
    private var macGuard: Job? = null
    private var preparing: Job? = null
    private var started = false
    private var firstFrameRendered = false
    private var firstFrameDispatched = false
    private var playbackRetryCount = 0
    private var activeUrlIndex = 0
    private var activeUrl = ""
    private var loadGeneration = 0L
    private var volume = 0f
    private var playbackEnabled = true
    private var continuationEnabled = false
    private var handedOff = false
    private val continuationClock = PreviewContinuationClock()
    private val handler = Handler(Looper.getMainLooper())
    private val continuationTicker = object : Runnable {
        override fun run() {
            updateContinuation()
            if (started && !handedOff && continuationEnabled && player?.isPlaying == true) {
                handler.postDelayed(this, CONTINUATION_TICK_MS)
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            firstFrameRendered = true
            dispatchPreparedFrame()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playingKey = loadedKey.takeIf { started && !handedOff && isPlaying }
            handler.removeCallbacks(continuationTicker)
            updateContinuation()
            if (isPlaying && continuationEnabled && !handedOff) handler.post(continuationTicker)
        }

        private fun dispatchPreparedFrame() {
            // Media3 can render while still buffering. Wait for both events, in either order.
            if (!firstFrameRendered || firstFrameDispatched || player?.playbackState != Player.STATE_READY) return
            val spec = pendingSpec
            if (spec?.englishCaptions != null) {
                val active = player ?: return
                val arg = spec.navigateToPlayerArg
                val id = arg.playlist.getOrNull(arg.playIndex)?.episodeId.orEmpty()
                EnglishEditions.playbackError(id, active.currentTracks.hasEnglishDialogue(), active.duration)?.let {
                    active.pause()
                    onError(it)
                    return
                }
            }
            firstFrameDispatched = true
            onReady()
            updateContinuation()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) dispatchPreparedFrame()
            if (playbackState == Player.STATE_ENDED) {
                releaseMac()
                continuationClock.reset()
                handler.removeCallbacks(continuationTicker)
                onEnded()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // An incompatible input or lost Mac must retry this exact stream locally first.
            if (mac != null) {
                resumeLocally()
                return
            }
            continuationClock.reset()
            handler.removeCallbacks(continuationTicker)
            val failedKey = loadedKey
            val retrySpec = pendingSpec
            if (retrySpec != null && failedKey == retrySpec.key && activeUrlIndex < retrySpec.fallbackUrls.size) {
                activeUrlIndex += 1
                loadedKey = null
                firstFrameRendered = false
                firstFrameDispatched = false
                loadIfNeeded(retrySpec, resetRetryCount = true, resetUrlIndex = false)
                return
            }
            if (shouldRetryPreviewLoad(
                    failedKey = failedKey,
                    currentKey = retrySpec?.key,
                    retryCount = playbackRetryCount
                )
            ) {
                playbackRetryCount += 1
                loadedKey = null
                firstFrameRendered = false
                firstFrameDispatched = false
                val retryGeneration = loadGeneration
                playerView?.postDelayed({
                    if (started && loadGeneration == retryGeneration && pendingSpec?.key == failedKey) {
                        retrySpec?.let { loadIfNeeded(it, resetRetryCount = false, resetUrlIndex = false) }
                    }
                }, PLAYBACK_RETRY_DELAY_MS)
                return
            }
            onError(error.message ?: error.errorCodeName)
        }
    }

    fun createPlayerView(viewContext: Context): PlayerView {
        playerView?.let { return it }
        val view = LayoutInflater.from(viewContext)
            .inflate(R.layout.view_hero_preview_player, null, false) as PlayerView
        view.apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            keepScreenOn = true
            findViewById<View>(androidx.media3.ui.R.id.exo_shutter)?.visibility = View.INVISIBLE
        }
        check(view.videoSurfaceView is TextureView) {
            "Hero preview requires a TextureView surface"
        }
        if (TvLanguagePreferences.get(viewContext).language.value == TvLanguage.English) {
            view.subtitleView?.apply {
                styleEnglishSubtitles()
                addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeEnglishSubtitles(null) }
            }
        }
        view.setTag(R.id.hero_preview_player, this)
        playerView = view
        if (started) {
            ensurePlayer()
            pendingSpec?.let(::loadIfNeeded)
        }
        return view
    }

    fun start() {
        if (started) return
        started = true
        if (playerView != null) {
            ensurePlayer()
            pendingSpec?.let(::loadIfNeeded)
        }
    }

    var playingKey by mutableStateOf<String?>(null)
        private set

    fun setVolume(value: Float) {
        volume = value
        player?.volume = value
    }

    fun setPlaybackEnabled(enabled: Boolean) {
        if (!enabled) continuationClock.update(SystemClock.elapsedRealtime(), playing = false)
        playbackEnabled = enabled
        player?.playWhenReady = enabled
        if (enabled) updateContinuation()
    }

    fun setContinuationEnabled(enabled: Boolean, thresholdMs: Long = PreviewTimer.AutoEnter.defaultMs) {
        continuationEnabled = enabled
        continuationClock.reset(thresholdMs)
        handler.removeCallbacks(continuationTicker)
        if (enabled && player?.isPlaying == true && !handedOff) {
            handler.post(continuationTicker)
        }
    }

    fun load(spec: HeroPreviewSpec) {
        if (handedOff && pendingSpec?.key == spec.key) return
        pendingSpec = spec
        if (started && playerView != null) {
            ensurePlayer()
            loadIfNeeded(spec)
        }
    }

    fun release() {
        handler.removeCallbacks(continuationTicker)
        continuationClock.reset()
        started = false
        playingKey = null
        loadedKey = null
        firstFrameRendered = false
        firstFrameDispatched = false
        playbackRetryCount = 0
        activeUrlIndex = 0
        activeUrl = ""
        loadGeneration += 1
        val currentPlayer = player
        player = null
        playerView?.player = null
        trackSelector = null
        loadControl = null
        preparing?.cancel()
        preparing = null
        releaseMac()
        if (currentPlayer == null) return
        currentPlayer.removeListener(playerListener)
        currentPlayer.stop()
        currentPlayer.clearMediaItems()
        currentPlayer.release()
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val trackSelector = DefaultTrackSelector(context.applicationContext).apply {
            setParameters(
                buildUponParameters()
                    .setMaxVideoSize(MAX_VIDEO_WIDTH, MAX_VIDEO_HEIGHT)
                    .setMaxVideoBitrate(MAX_VIDEO_BITRATE)
                    // Some sources expose a single stream above the preview target.
                    // Keep the target for adaptive streams, but never drop video entirely.
                    .setExceedVideoConstraintsIfNecessary(true)
            )
        }
        val loadControl = PreviewHandoffLoadControl.create()
        this.loadControl = loadControl
        this.trackSelector = trackSelector
        return tvPlayerBuilder(context.applicationContext)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .build()
            .apply {
                volume = this@HeroPreviewController.volume
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(playerListener)
                playerView?.player = this
            }
            .also { player = it }
    }

    private fun loadIfNeeded(
        spec: HeroPreviewSpec,
        resetRetryCount: Boolean = true,
        resetUrlIndex: Boolean = true
    ) {
        if (loadedKey == spec.key) return
        playingKey = null
        player?.pause()
        loadedKey = spec.key
        handedOff = false
        continuationClock.reset()
        handler.removeCallbacks(continuationTicker)
        firstFrameRendered = false
        firstFrameDispatched = false
        if (resetUrlIndex) activeUrlIndex = 0
        if (resetRetryCount) {
            playbackRetryCount = 0
            loadGeneration += 1
        }
        val url = if (activeUrlIndex == 0) spec.url else spec.fallbackUrls.getOrElse(activeUrlIndex - 1) { spec.url }
        activeUrl = url
        preparing?.cancel()
        releaseMac()
        val start = spec.startPositionMs.coerceAtLeast(0L)
        preparing = CoroutineScope(Dispatchers.Main.immediate).launch {
            // Discovery started on cover focus. Spend only hidden preparation time on it.
            val until = SystemClock.elapsedRealtime() + 700L
            while (!playbackEnabled && MacStandby.busy && SystemClock.elapsedRealtime() < until) delay(35)
            if (!started || handedOff || loadedKey != spec.key) return@launch
            val session = MacStandby.takePreview(context)
            mac = session
            prepareSource(spec, start, session)
            if (session != null && mac === session) monitorMac(session)
        }
    }

    private fun prepareSource(spec: HeroPreviewSpec, position: Long, session: MacStandby.Preview?) {
        val current = ensurePlayer()
        val limit = Tv4kMode.OFF.trackConstraint
        val selector = checkNotNull(trackSelector)
        // The same preview player can switch languages. Start with the TV's viewport and ABR defaults.
        val parameters = DefaultTrackSelector.Parameters.Builder(context)
            .setExceedVideoConstraintsIfNecessary(true)
            .setMaxVideoSize(if (session == null) MAX_VIDEO_WIDTH else limit.maxWidth,
                if (session == null) MAX_VIDEO_HEIGHT else limit.maxHeight)
            .setMaxVideoBitrate(if (session == null) MAX_VIDEO_BITRATE else limit.maxBitrate)
        if (spec.englishCaptions != null) {
            parameters.englishPlayback()
            playerView?.subtitleView?.applyEnglishSubtitleStyle()
        }
        selector.setParameters(parameters)
        val source = episodeMediaSource(okHttpClient, activeUrl, spec.headers, checkNotNull(loadControl),
            spec.englishCaptions, subtitleTracks = spec.subtitleTracks,
            englishStream = spec.navigateToPlayerArg.sourceId == com.jing.sakura.repo.EnglishSource.ID)
        current.setMediaSource(if (session == null) source else MacSource(source, session.ticket, session.config), position)
        current.prepare()
        current.playWhenReady = playbackEnabled
    }

    private fun releaseMac() {
        macGuard?.cancel()
        macGuard = null
        mac?.release()
        mac = null
    }

    private fun resumeLocally() {
        val spec = pendingSpec ?: return
        val position = if (firstFrameDispatched) player?.currentPosition ?: spec.startPositionMs else spec.startPositionMs
        releaseMac()
        firstFrameRendered = false
        firstFrameDispatched = false
        prepareSource(spec, position.coerceAtLeast(0L), null)
    }

    private fun monitorMac(session: MacStandby.Preview) {
        macGuard = CoroutineScope(Dispatchers.Main.immediate).launch {
            val guard = MacStreamGuard()
            var buffering = false
            while (isActive && mac === session) {
                delay(500)
                val now = SystemClock.elapsedRealtime()
                val waiting = player?.playbackState == Player.STATE_BUFFERING
                if (waiting != buffering) {
                    buffering = waiting
                    guard.playback(waiting, now)
                }
                if (!session.current(context) || guard.stalled(now, session.ticket.lastFrameMs) ||
                    guard.lease(session.ticket.acceptedAtMs, now) == MacStreamGuard.Lease.EXPIRED) {
                    resumeLocally()
                    break
                }
                if (guard.lease(session.ticket.acceptedAtMs, now) == MacStreamGuard.Lease.RENEW &&
                    !session.ticket.renew()) delay(2_500)
            }
        }
    }

    private fun updateContinuation() {
        val current = player ?: return
        val shouldContinue = continuationClock.update(SystemClock.elapsedRealtime(),
            started && continuationEnabled && playbackEnabled && firstFrameDispatched &&
                current.isPlaying && current.playerError == null)
        if (shouldContinue) continuePlayback()
    }

    /** Keeps the same buffered player; only its output surface changes in the playback activity. */
    internal fun continuePlayback() {
        if (!continuationEnabled || !canContinuePlayback()) return
        val arg = takePlayingPreview(pendingSpec?.navigateToPlayerArg ?: return) ?: return
        try {
            onContinuePlayback(arg)
        } catch (error: RuntimeException) {
            PreviewPlaybackHandoff.expire(arg.previewHandoffId)
            onError(error.message ?: "播放器開啟失敗")
        }
    }

    // A dedicated Play key can promote the active clip even when automatic entry is off.
    internal fun takePlayingPreview(request: NavigateToPlayerArg): NavigateToPlayerArg? {
        val current = player ?: return null
        val spec = pendingSpec ?: return null
        val selector = trackSelector ?: return null
        if (!started || handedOff || !playbackEnabled || !firstFrameDispatched ||
            !current.isPlaying || current.playerError != null || loadedKey != spec.key) return null
        val shown = spec.navigateToPlayerArg
        val episode = PreviewPlaybackHandoff.initialEpisodeId(shown)
        if (request.animeId != shown.animeId || request.sourceId != shown.sourceId || episode.isBlank() ||
            PreviewPlaybackHandoff.initialEpisodeId(request) != episode) return null
        handedOff = true
        playingKey = null
        handler.removeCallbacks(continuationTicker)
        current.removeListener(playerListener)
        val previewView = playerView
        val surface = previewView?.videoSurfaceView as? TextureView
        val snapshot = runCatching {
            surface?.takeIf { it.isAvailable }?.let {
                val scale = minOf(1f, 1280f / it.width.coerceAtLeast(1), 720f / it.height.coerceAtLeast(1))
                it.getBitmap((it.width * scale).toInt().coerceAtLeast(1),
                    (it.height * scale).toInt().coerceAtLeast(1))
            }
        }.getOrNull()
        val continuationLoadControl = loadControl
        val arg = PreviewPlaybackHandoff.register(request, activeUrl.ifBlank { spec.url }, spec.headers,
            current, selector, snapshot, control = continuationLoadControl, englishCaptions = spec.englishCaptions,
            englishSegments = spec.englishSegments, subtitleTracks = spec.subtitleTracks,
            danmakuTrack = spec.danmakuTrack, mac = mac) { previewView?.player = null }
        macGuard?.cancel()
        macGuard = null
        mac = null // The transfer now exclusively owns the active channel.
        player = null
        trackSelector = null
        loadControl = null
        return arg
    }

    private companion object {
        const val MAX_VIDEO_WIDTH = 1280
        const val MAX_VIDEO_HEIGHT = 720
        const val MAX_VIDEO_BITRATE = 2_500_000
        const val PLAYBACK_RETRY_DELAY_MS = 450L
        const val CONTINUATION_TICK_MS = 200L
    }
}

/** Keep manual entry local to the foreground activity. Never take a cast or a different episode. */
@UnstableApi
internal fun promotePlayingPreview(context: Context, arg: NavigateToPlayerArg): NavigateToPlayerArg {
    if (arg.previewHandoffId != null || arg.castSender != null || arg.detailWarm) return arg
    val preview = (context as? Activity)?.findViewById<PlayerView>(R.id.hero_preview_player) ?: return arg
    val controller = preview.getTag(R.id.hero_preview_player) as? HeroPreviewController ?: return arg
    return controller.takePlayingPreview(arg) ?: arg
}
