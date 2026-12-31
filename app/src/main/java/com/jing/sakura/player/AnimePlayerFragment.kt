package com.jing.sakura.player

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.jing.sakura.TvOptions
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.toComposeRect
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.graphics.drawable.toDrawable
import androidx.core.content.res.ResourcesCompat
import androidx.leanback.R as LeanbackR
import androidx.leanback.app.VideoSupportFragment
import androidx.leanback.app.VideoSupportFragmentGlueHost
import androidx.leanback.widget.PlaybackControlsRow.PlayPauseAction
import androidx.leanback.widget.PlaybackSeekUi
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Effect
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.effect.LanczosResample
import androidx.media3.effect.Presentation
import androidx.media3.ui.leanback.LeanbackPlayerAdapter
import com.jing.sakura.R
import com.jing.sakura.player.sr.SrSupport
import com.jing.sakura.player.mac.Mac4kLevel
import com.jing.sakura.player.mac.MacAssistConfig
import com.jing.sakura.player.mac.MacAdmissionException
import com.jing.sakura.player.mac.isAdmissionIssue
import com.jing.sakura.player.mac.MacConnectionIssue
import com.jing.sakura.player.mac.MacControl
import com.jing.sakura.player.mac.MacHdrLevel
import com.jing.sakura.player.mac.MacPairing
import com.jing.sakura.player.mac.MacPairingStore
import com.jing.sakura.player.mac.MacReconnect
import com.jing.sakura.player.mac.MacSource
import com.jing.sakura.player.mac.MacStandby
import com.jing.sakura.player.mac.MacSwitch
import com.jing.sakura.player.mac.MacTicket
import com.jing.sakura.player.mac.MacVideoStream
import com.jing.sakura.player.mac.MacStreamGuard
import com.jing.sakura.player.mac.supportsMacSpeed
import com.jing.sakura.player.mac.switchAction
import com.jing.sakura.player.mac.switchMacSource
import com.jing.sakura.player.sr.StreamerPlayback
import com.jing.sakura.player.sr.streamerFilter
import com.jing.sakura.SakuraApplication
import com.jing.sakura.auth.favoriteEpisodeNumber
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.initialArtworkAccent
import com.jing.sakura.compose.common.loadArtworkAccent
import com.jing.sakura.compose.common.ChineseText
import com.jing.sakura.compose.common.TvLanguagePreferences
import com.jing.sakura.compose.theme.setAulamaTvContent
import com.jing.sakura.detail.DetailActivity
import com.jing.sakura.home.MainActivity
import com.jing.sakura.data.Resource
import com.jing.sakura.extend.secondsToMinuteAndSecondText
import com.jing.sakura.extend.showLongToast
import com.jing.sakura.extend.showShortToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.koin.android.ext.android.get
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import org.koin.core.parameter.parametersOf
import org.koin.core.qualifier.qualifier

// The preceding keyframe can still be inside an opening or the credits. Keep
// normal remote scrubbing fast by changing the seek policy only for this command.
@OptIn(UnstableApi::class)
internal fun ExoPlayer.seekPastSegment(targetMs: Long) {
    val previous = seekParameters
    try {
        setSeekParameters(SeekParameters.EXACT)
        seekTo(targetMs)
    } finally {
        setSeekParameters(previous)
    }
}

@OptIn(UnstableApi::class)
class AnimePlayerFragment : VideoSupportFragment() {

    private var restoredPlayback: Bundle = Bundle.EMPTY
    private val viewModel: VideoPlayerViewModel by activityViewModel {
        @Suppress("DEPRECATION")
        val arg = requireActivity().intent.getSerializableExtra("video") as NavigateToPlayerArg
        parametersOf(arg, restoredPlayback)
    }

    private val okHttpClient: OkHttpClient =
        get(qualifier = qualifier(SakuraApplication.KoinOkHttpClient.MEDIA))

    private var player: ExoPlayer? = null
    private var resumeAfterPause = false
    private var heldMacSource: EpisodeUrlAndHistory? = null
    private var heldMacRelease: Job? = null
    private var macNetwork: android.net.Network? = null
    private var adoptedPreviewHandoffId: String? = null
    private var quietPreviewEntry = false
    private lateinit var bufferControl: PreviewHandoffLoadControl
    private var nextBuffer: NextEpisodeBuffer? = null
    private var openingWarmSource = false
    private var remainingFallbackUrls: List<String> = emptyList()
    private var recovery = PlaybackRecovery()
    private var silentReload = PlaybackSilentReloadPolicy()
    private var silentReloadJob: Job? = null
    private var loadWatchdogJob: Job? = null
    private var lookupRetryJob: Job? = null
    private var lookupRetryEpisodeId: String? = null
    private var lookupRetryCount = 0
    private var episodeHasRenderedFirstFrame = false
    private var episodeTargetStartMs = 0L
    private var macReconnect = MacReconnect()
    // Once per player visit, not per seek, autoplay or network retry.
    private var firstMacPlayback = true
    private var announcedHandoff = false
    private var sourceRefresh: kotlinx.coroutines.Job? = null
    private var nextAttempted = false
    private var previewQualityPromotionPending = false
    private var trackSelector: DefaultTrackSelector? = null
    private var glue: ProgressTransportControlGlue<LeanbackPlayerAdapter>? = null
    private var current4kMode by androidx.compose.runtime.mutableStateOf(Tv4kMode.OFF)
    private var pending4kMode by androidx.compose.runtime.mutableStateOf<Tv4kMode?>(null)
    private val pairing by lazy { MacPairing(get()) }
    private var macTicket: MacTicket? = null
    private var macOwner: String? = null
    private var restoreLocalMode = Tv4kMode.OFF
    private var macConnected by androidx.compose.runtime.mutableStateOf(false)
    private var macActive by androidx.compose.runtime.mutableStateOf(false)
    private var macConfig by androidx.compose.runtime.mutableStateOf(MacAssistConfig.DEFAULT)
    private var appliedMacConfig = MacAssistConfig.DEFAULT
    private var macConfigJob: kotlinx.coroutines.Job? = null
    private var macEpisode: EpisodeUrlAndHistory? = null
    private var macOpening: kotlinx.coroutines.Job? = null
    private var macPreviewSource: String? = null
    private var previewMac: MacStandby.Preview? = null
    private var macSearch: kotlinx.coroutines.Job? = null
    private var macSuppressed = false
    private var macDisconnectedByUser = false
    private var macIssue by androidx.compose.runtime.mutableStateOf<MacConnectionIssue?>(null)
    private val macStream = MacStreamGuard()
    private var macSpeedBypass = false
    private var macGuard: kotlinx.coroutines.Job? = null
    private var modeChange: kotlinx.coroutines.Job? = null
    private var skipSegmentActions: View? = null
    private var skipActionsExiting = false
    private var skipSegmentButton: CountdownActionButton? = null
    private var continueOutroButton: TextView? = null
    private var activePlaybackSkip: ActivePlaybackSkip? = null
    private val skipUiState = PlaybackSkipUiStateMachine()
    private val skipPromptKeyController = PlaybackSkipPromptKeyController()
    private val skipExitGrace = PlaybackSkipExitGracePolicy()
    private var primaryControlsDock: ViewGroup? = null
    private var playbackProgress: View? = null
    private val progressFocusListener = ViewTreeObserver.OnGlobalFocusChangeListener { old, next ->
        if (!scrubbing && old?.id == LeanbackR.id.playback_progress && next !== old) glue?.resetProgressSeek()
    }
    private var scrubbing = false
    private var resumeAfterScrub = false
    private var lastPrimaryControl: View? = null
    private var lastTransportFocus: View? = null
    private var skipFocusWasAutomatic = false
    private var focusBindAttempts = 0
    private var playerHeader: View? = null
    private var playerHeaderTitle: PlayerTitleView? = null
    private var englishSubtitles: androidx.media3.ui.SubtitleView? = null
    private var availableSubtitleOptions by androidx.compose.runtime.mutableStateOf<List<PlayerSubtitleOption>>(emptyList())
    private var activeSubtitleOption by androidx.compose.runtime.mutableStateOf<PlayerSubtitleOption?>(null)
    private var activeSubtitleLanguage by androidx.compose.runtime.mutableStateOf(TvOptions.englishSubtitleLanguage)
    private var subtitleSelectionLockedForEpisode = false
    private val englishMovie get() = viewModel.anime.sourceId == com.jing.sakura.repo.EnglishSource.ID &&
        viewModel.anime.playlist.singleOrNull()?.episode == "Movie"
    private fun loadingLabel() = if (englishMovie) "Loading movie…" else playerText(getString(R.string.player_loading_episode))
    private var captionPanelWidth = 0
    private fun updateCaptionPanel(width: Int) {
        captionPanelWidth = width
        englishSubtitles?.invalidate()
    }
    private val subtitlePosition = ViewTreeObserver.OnPreDrawListener {
        val captions = englishSubtitles
        if (captions != null && captions.visibility == View.VISIBLE) {
            val root = captions.parent as View
            val obstruction = when {
                areSkipActionsShown() -> skipSegmentActions
                areTransportControlsVisible() || scrubbing -> root.findViewById<View>(R.id.total_time) ?: playbackProgress
                else -> null
            }
            captions.placeEnglishSubtitles(
                obstruction?.let { PlayerProgressStyler.restingTransportBounds(it, root)?.top },
                if (menu == null) 0 else captionPanelWidth, panelOnLeft = menu == "speed"
            )
        }
        true
    }
    private var playerHeaderEpisode: TextView? = null
    private var overlay: DanmakuView? = null
    private var commentCredit: TextView? = null
    private var creditedSource by androidx.compose.runtime.mutableStateOf<CommentSource?>(null)
    private var episodeCommentsEmpty by androidx.compose.runtime.mutableStateOf(false)
    private var commentJob: kotlinx.coroutines.Job? = null
    private val commentsEnabled get() = TvOptions.commentsFor(viewModel.anime.sourceId == com.jing.sakura.repo.EnglishSource.ID)
    private var translationNotice by androidx.compose.runtime.mutableStateOf<String?>(null)
    private val translatedComments by lazy {
        EnglishCommentTranslation {
            check(Build.VERSION.SDK_INT >= 23)
            GoogleCommentTranslator()
        }
    }
    private var menu by androidx.compose.runtime.mutableStateOf<String?>(null)
    private var menuTrigger: View? = null
    private var qualityBack: (() -> Unit)? = null
    private var pendingQualityBack = false
    private var speedBoostIndicator: SpeedBoostOverlay? = null
    private var quickSeekOverlay: QuickSeekOverlay? = null
    private val quickSeekController = PlaybackQuickSeekController()
    private var pendingWakeDirectionKey: Int? = null
    private val quickSeekCommitRunnable = Runnable {
        quickSeekController.consumePendingCommit()?.let(::commitQuickSeekPosition)
    }
    private val centerKeyController = PlaybackCenterKeyController()
    private var pendingCenterAction: ControlChip? = null
    private var speedBeforeBoost = 1f
    private var wasPlayingBeforeBoost = true
    private val drops = DropWindow()
    private var srCheck: kotlinx.coroutines.Job? = null
    private var announceSr = false
    private var streamer: StreamerPlayback? = null
    private var appliedPlan = Tv4kMode.OFF.effectPlan
    private var last4kDowngradeAtMs = -5_000L
    private var handledEndedEpisodeIndex = -1
    private var nearEndAutoAdvanceSuppressed = false
    private val failedPlaylistIndexes = mutableSetOf<Int>()
    private var fallbackEpisodeLabel = ""
    private var seasonFinaleView: ComposeView? = null
    private var seasonFinaleVisible = false
    private var warmedFinalePoster: String? = null

    private val hideTransientSkipRunnable = Runnable {
        if (skipUiState.onTransientActionTimeout()) {
            hideSkipUi(allowPlayerControlsRestore = false)
        }
    }

    private val hideHeaderRunnable = Runnable {
        playerHeader?.let { chrome ->
            chrome.animate()
                .alpha(0f)
                .setDuration(if (TvOptions.simpleMotion) 0L else HEADER_FADE_OUT_MS)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { chrome.visibility = View.GONE }
                .start()
        }
    }

    private val hideControlsRunnable = Runnable {
        val localGlue = glue ?: return@Runnable
        if (
            PlaybackControlsAutoHidePolicy.shouldHide(
                controlsVisible = localGlue.host.isControlsOverlayVisible,
                isPlaying = player?.isPlaying == true
            )
        ) {
            localGlue.host.hideControlsOverlay(true)
        }
    }

    private val hideSkipUiAfterGraceRunnable = Runnable {
        if (skipExitGrace.shouldCommitExit(SystemClock.uptimeMillis())) {
            skipExitGrace.clear()
            skipUiState.update(null)
            skipPromptKeyController.reset()
            activePlaybackSkip = null
            hideSkipUi()
        }
    }

    private val centerLongPressRunnable = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            applyCenterKeyAction(centerKeyController.onReleaseTimeout(now))
            applyCenterKeyAction(centerKeyController.onLongPressTimeout(now))
            if (centerKeyController.isBoosting && !centerKeyController.isLocked) {
                player?.let { updateBoostProgress(it, now) }
            }
            if (centerKeyController.isActive && !centerKeyController.isLocked) view?.postOnAnimation(this)
        }
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long
        ) {
            val now = SystemClock.elapsedRealtime()
            if (
                current4kMode.isEnabled && streamer == null &&
                drops.overloaded(now, droppedFrames, elapsedMs, current4kMode) &&
                now - last4kDowngradeAtMs >= FOUR_K_DOWNGRADE_COOLDOWN_MS
            ) {
                last4kDowngradeAtMs = now
                val overloaded = current4kMode
                view?.post {
                    if (player != null && streamer == null && current4kMode == overloaded) downgrade4kMode()
                }
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
            englishSubtitles?.showEnglishCues(cueGroup.cues)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            macStream.playback(macActive && playbackState == Player.STATE_BUFFERING, SystemClock.elapsedRealtime())
            Log.d(TAG, "playbackState=${playbackStateName(playbackState)}")
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    if (!scrubbing) progressBarManager.show()
                    val active = player
                    val episode = macEpisode
                    if (active != null && episode != null && active.playWhenReady &&
                        !scrubbing && !macActive && silentReloadJob?.isActive != true
                    ) {
                        armLoadWatchdog(active, episode)
                    }
                }
                Player.STATE_READY -> {
                    cancelLoadWatchdog()
                    progressBarManager.hide()
                    val active = player
                    if (englishSubtitles?.visibility == View.VISIBLE && active != null &&
                        rejectInvalidEnglishSource(active)) return
                    active?.contentDuration?.takeIf { it >= 60_000L }?.let(viewModel::onActualVideoDuration)
                    renderSkipSegment(player?.currentPosition?.coerceAtLeast(0L) ?: 0L)
                }
                Player.STATE_ENDED -> {
                    cancelLoadWatchdog()
                    progressBarManager.hide()
                    if (!scrubbing) advanceToNextEpisode()
                }
                Player.STATE_IDLE -> cancelLoadWatchdog()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                cancelLoadWatchdog()
            } else {
                val active = player
                val episode = macEpisode
                if (active != null && episode != null && active.playbackState == Player.STATE_BUFFERING &&
                    !scrubbing && !macActive && silentReloadJob?.isActive != true
                ) {
                    armLoadWatchdog(active, episode)
                }
            }
            // Pausing during a rebuffer does not fire a second onIsPlayingChanged(false).
            if (!playWhenReady && player?.playbackState == Player.STATE_BUFFERING) {
                snapshotPlaybackPosition()
                viewModel.stopSaveHistory()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying && ::bufferControl.isInitialized) bufferControl.suspendPrefetch()
            val now = SystemClock.elapsedRealtime()
            recovery.playing(isPlaying, now)
            silentReload.onPlayingChanged(isPlaying, now)
            if (isPlaying) cancelLoadWatchdog()
            overlay?.setPlaying(isPlaying)
            if (isResumed) com.jing.sakura.TvSession.playback(isPlaying)
            val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            if (isPlaying) activity?.window?.addFlags(flag) else activity?.window?.clearFlags(flag)
            snapshotPlaybackPosition()
            if (isPlaying) {
                restoreLocalPreference()
                viewModel.startSaveHistory()
                skipSegmentButton?.resumeCountdown()
                if (skipUiState.promptState() == PlaybackSkipPromptState.VISIBLE) {
                    scheduleTransientSkipAutoHide()
                }
                scheduleControlsAutoHide()
                if (player?.playbackState == Player.STATE_READY) {
                    renderSkipSegment(player?.currentPosition?.coerceAtLeast(0L) ?: 0L)
                }
            } else {
                // Keep the periodic writer during a rebuffer. Repeatedly flushing the queue
                // and replacing the sync worker here can starve playback on slower TVs.
                val buffering = player?.let { it.playWhenReady && it.playbackState == Player.STATE_BUFFERING }
                if (buffering != true) viewModel.stopSaveHistory()
                skipSegmentButton?.pauseCountdown()
                cancelTransientSkipAutoHide()
                cancelControlsAutoHide()
            }
        }

        override fun onRenderedFirstFrame() {
            episodeHasRenderedFirstFrame = true
            cancelLoadWatchdog()
            macStream.resetRate()
            val video = player?.videoFormat
            // A replacement surface or a new episode with the same dimensions may
            // deliver a first frame without another video-size callback.
            syncVideoOutput()
            val frame = surfaceView?.holder?.surfaceFrame
            val assisted = macActive && video?.customData is MacVideoStream
            Log.i("Mac4K", "First frame assisted=$assisted " +
                "size=${video?.width}x${video?.height} transfer=${video?.colorInfo?.colorTransfer} " +
                "surface=${frame?.width()}x${frame?.height()}")
            if (openingWarmSource) {
                openingWarmSource = false
                releaseNextBuffer()
            }
            progressBarManager.hide()
            if (assisted) {
                if (announcedHandoff) {
                    announcedHandoff = false
                    requireContext().showShortToast(playerText("已自動恢復 Mac 運算"))
                }
                macReconnect.restored(SystemClock.elapsedRealtime())
                glue?.update4kAction(current4kMode, mac = true, macConfig = appliedMacConfig)
            }
            if (player?.srRoute()?.running == true) {
                srCheck?.cancel()
                srCheck = null
                if (announceSr) {
                    announceSr = false
                    requireContext().showShortToast(playerText(getString(R.string.player_sr_ready)))
                }
            }
            progressBarManager.initialDelay = 300L
            (activity as? PlaybackActivity)?.onPlaybackFirstFrame(surfaceView, player, videoOutput.fixedUhd)
            if (previewQualityPromotionPending) {
                previewQualityPromotionPending = false
                // Lift preview's 720p cap after the new surface has displayed a frame. No seek,
                // source replacement or prepare call: adaptive streams can upgrade in place.
                val constraint = current4kMode.trackConstraint
                trackSelector?.let { selector ->
                    selector.setParameters(selector.buildUponParameters()
                        .setMaxVideoSize(constraint.maxWidth, constraint.maxHeight)
                        .setMaxVideoBitrate(constraint.maxBitrate)
                        .setExceedVideoConstraintsIfNecessary(allowNativeUhd()))
                }
            }
            if (player?.playbackState == Player.STATE_READY) {
                renderSkipSegment(player?.currentPosition?.coerceAtLeast(0L) ?: 0L)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            cancelLoadWatchdog()
            // A parked decoder in error will be rebuilt from its checkpoint in onStart.
            if (heldMacRelease != null) return
            (activity as? PlaybackActivity)?.clearPreviewSnapshot()
            Log.e(TAG, "playerError=${error.errorCodeName}: ${error.message}", error)
            val local = player
            val episode = macEpisode
            val denied = generateSequence<Throwable>(error) { it.cause }.take(12)
                .filterIsInstance<MacAdmissionException>().firstOrNull()
            if (macActive && denied != null) {
                // A prewarmed channel can lose a slot before its first sample.
                // Play locally, retain the pairing, and preflight on the next retry.
                restoreLocal()
                waitForMacSlot(denied.issue)
                if (local != null && episode != null) watchMac(local, episode)
                return
            }
            if (macActive && generateSequence<Throwable>(error) { it.cause }.take(12).any {
                    it is com.jing.sakura.player.mac.UnsupportedMacTrack }) {
                macSuppressed = true
                restoreLocal()
                macIssue = MacConnectionIssue.SOURCE
                return
            }
            val cause = PlaybackRecovery.cause(error)
            if (local != null && episode != null && cause == PlaybackRecovery.Failure.EXPIRED_SOURCE) {
                if (recovery.take(cause, SystemClock.elapsedRealtime())) {
                    refreshExpiredSource(local, episode, error.errorCodeName)
                } else {
                    val alternate = remainingFallbackUrls.firstOrNull()?.let {
                        episode.copy(videoUrl = it, fallbackUrls = remainingFallbackUrls.drop(1))
                    }
                    resumeSource(local, alternate, error.errorCodeName)
                }
                return
            }
            if (local != null && episode != null && macActive) {
                if (cause == PlaybackRecovery.Failure.MAC_TRANSPORT) {
                    recoverMacStream()
                    return
                }
                if (cause == PlaybackRecovery.Failure.SOURCE_IO) {
                    val retry = if (recovery.take(cause, SystemClock.elapsedRealtime())) episode
                        else remainingFallbackUrls.firstOrNull()?.let {
                            episode.copy(videoUrl = it, fallbackUrls = remainingFallbackUrls.drop(1))
                        }
                    resumeSource(local, retry, error.errorCodeName)
                    return
                }
            }
            if (local != null && openingWarmSource && !macActive) {
                // A speculative URL or warmed socket may have stalled/expired before handoff.
                // Prefer an in-place silent reload so the player UI stays completely still.
                openingWarmSource = false
                releaseNextBuffer()
                if (episode != null && PlaybackSilentReloadPolicy.isRetryablePlayerError(error.errorCode, cause)) {
                    val attempt = silentReload.takeRetry(SystemClock.elapsedRealtime(), fromStall = false)
                    if (attempt != null) {
                        silentReloadCurrentSource(local, episode, error.errorCodeName, attempt)
                        return
                    }
                }
                viewModel.retryLoadEpisode()
                return
            }
            if (local != null && macActive) {
                if (error.errorCode in 4000..4999) macSuppressed = true
                restoreLocal(failed = true)
                return
            }
            val srFailed = (local?.srRoute()?.requested == true || streamer != null) &&
                error.errorCode !in 2000..3999
            if (local != null && current4kMode.isEnabled && (srFailed || error.isVideoEffectFailure())) {
                // Keep the same MediaSource, stream headers, audio state and comment timeline.
                val position = local.currentPosition.coerceAtLeast(0L)
                val resume = local.playWhenReady
                apply4kMode(Tv4kMode.OFF, announce = false)
                requireContext().showShortToast(playerText(getString(
                    if (srFailed) R.string.player_sr_fallback else R.string.player_fast_4k_overload)))
                local.setSeekParameters(SeekParameters.EXACT)
                local.seekTo(position)
                local.prepare()
                local.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                local.playWhenReady = resume
                return
            }
            val current = macEpisode
            if (local != null && !macActive && current != null && remainingFallbackUrls.isNotEmpty() &&
                error.errorCode in 2000..3999
            ) {
                val nextUrl = remainingFallbackUrls.first()
                remainingFallbackUrls = remainingFallbackUrls.drop(1)
                val updated = current.copy(videoUrl = nextUrl, fallbackUrls = remainingFallbackUrls)
                macEpisode = updated
                val position = if (episodeHasRenderedFirstFrame) {
                    local.currentPosition.coerceAtLeast(0L)
                } else {
                    maxOf(local.currentPosition.coerceAtLeast(0L), episodeTargetStartMs)
                }
                val resume = local.playWhenReady
                local.setMediaSource(episodeSource(updated, directRetry = true), position)
                local.prepare()
                local.playWhenReady = resume
                if (resume && !scrubbing) armLoadWatchdog(local, updated)
                return
            }
            if (local != null && !macActive && current != null &&
                PlaybackSilentReloadPolicy.isRetryablePlayerError(error.errorCode, cause)
            ) {
                val attempt = silentReload.takeRetry(SystemClock.elapsedRealtime(), fromStall = false)
                if (attempt != null) {
                    silentReloadCurrentSource(local, current, error.errorCodeName, attempt)
                    return
                }
            }
            progressBarManager.hide()
            viewModel.stopSaveHistory()
            showPlaybackFailure(error.errorCodeName)
        }

        override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
            macTicket?.fastPlayback = playbackParameters.speed > 1f
            if (com.jing.sakura.BuildConfig.DEBUG) Log.d(TAG, "speed=${playbackParameters.speed}")
            macStream.resetRate()
            if (playbackParameters.speed <= 1f) macStream.newSpeedSession()
            if (macActive && !supportsMacSpeed(playbackParameters.speed)) bypassMacForSpeed(true)
            else if (macSpeedBypass && playbackParameters.speed == 1f) bypassMacForSpeed(false)
            if (playbackParameters.speed != 1f && (player?.srRoute()?.requested == true || streamer != null)) {
                apply4kMode(Tv4kMode.OFF, announce = false)
            }
        }

        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            val local = player ?: return
            if (englishSubtitles != null) {
                refreshEnglishSubtitleTracks(local, tracks)
            }
            if (local.srRoute()?.requested != true && streamer == null) return
            val video = local.videoFormat ?: return
            val audio = local.audioFormat
            val videoSupported = if (streamer != null) SrSupport.streamerVideo(video) else SrSupport.video(video)
            if (!videoSupported || audio != null &&
                (if (streamer != null) !SrSupport.clear(audio) else !SrSupport.audio(audio))) {
                apply4kMode(Tv4kMode.OFF, announce = false)
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            val local = player ?: return
            if (videoSize.width > 0 && videoSize.height > 0) syncVideoOutput()
            if (current4kMode.isEnabled && planFor(local, current4kMode) != appliedPlan) {
                apply4kMode(current4kMode, announce = false)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                macStream.resetRate()
                if (::bufferControl.isInitialized) bufferControl.suspendPrefetch()
                if (macActive) macStream.playback(player?.playbackState == Player.STATE_BUFFERING, SystemClock.elapsedRealtime())
                if (com.jing.sakura.BuildConfig.DEBUG) Log.d(TAG,
                    "seek=${newPosition.positionMs - oldPosition.positionMs} duration=${player?.duration}")
                nearEndAutoAdvanceSuppressed = true
                // Repeated seeks within one segment must not replay the entrance animation.
                if (skipUiState.sameAction(activeSkipAt(newPosition.positionMs))) {
                    cancelAutoNextForRemoteInteraction()
                } else {
                    skipUiState.onSeek(newPosition.positionMs)
                    skipPromptKeyController.reset()
                    activePlaybackSkip = null
                    hideSkipUi()
                }
                renderSkipSegment(newPosition.positionMs.coerceAtLeast(0L))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        restoredPlayback = savedInstanceState?.getBundle("playback") ?: Bundle.EMPTY
        super.onCreate(savedInstanceState)
        quietPreviewEntry = (activity as? PlaybackActivity)?.continuingPreview == true
        if (viewModel.ownerChanged) {
            requireActivity().finish()
            return
        }
        requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        // Older TVs save before onStop. Newer TVs may already have released or parked the decoder.
        val active = player?.takeIf { heldMacSource == null && it.canResumePlayback() }
        if (active != null) snapshotPlaybackPosition()
        viewModel.playbackCheckpoint(active?.wasPlaying(), active?.let { shouldRestoreMac() })
            ?.let { outState.putBundle("playback", it) }
        super.onSaveInstanceState(outState)
    }

    private fun ExoPlayer.canResumePlayback() = currentMediaItem != null && playerError == null &&
        playbackState != Player.STATE_ENDED && playbackState != Player.STATE_IDLE

    private fun ExoPlayer.wasPlaying() = if (scrubbing) resumeAfterScrub else resumeAfterPause || playWhenReady

    private fun shouldRestoreMac() = (macActive || macReconnect.pending) && !macSuppressed && !macDisconnectedByUser

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.viewTreeObserver.addOnGlobalFocusChangeListener(progressFocusListener)
        backgroundType = BG_NONE
        view.background = Color.BLACK.toDrawable()
        progressBarManager.setRootView(view as ViewGroup)
        progressBarManager.enableProgressBar()
        progressBarManager.initialDelay = if (quietPreviewEntry) 1_000L else 300L
        val waiting = requireActivity().findViewById<android.widget.ProgressBar>(R.id.player_buffering)
        waiting.indeterminateDrawable = PlayerLoadingRing(TvOptions.simpleMotion)
        progressBarManager.setProgressBarView(waiting)
        skipSegmentActions = requireActivity().findViewById(R.id.player_skip_actions)
        skipSegmentButton = requireActivity().findViewById<CountdownActionButton>(R.id.player_skip_segment).apply {
            setOnClickListener { activateSkipSegment() }
            setOnFocusChangeListener(::animateSkipActionFocus)
        }
        continueOutroButton = requireActivity().findViewById<TextView>(R.id.player_continue_outro).apply {
            text = playerText(getString(R.string.player_continue_outro))
            setOnClickListener {
                if (activePlaybackSkip?.advancesEpisode != true) return@setOnClickListener
                skipUiState.onContinuePlayback(viewModel.playbackSegments.value?.outroStartMs)
                nearEndAutoAdvanceSuppressed = true
                finishSkipAction()
                player?.play()
            }
            setOnFocusChangeListener(::animateSkipActionFocus)
        }
        val roundedFont = ResourcesCompat.getFont(
            requireContext(),
            when (TvLanguagePreferences.get(requireContext()).language.value) {
                TvLanguage.Cantonese, TvLanguage.Traditional, TvLanguage.English -> R.font.resource_han_rounded_hk_heavy
                TvLanguage.Simplified -> R.font.resource_han_rounded_cn_heavy
            }
        )
        skipSegmentButton?.typeface = roundedFont
        continueOutroButton?.typeface = roundedFont
        setSkipActionsFocusable(false)
        playerHeader = requireActivity().findViewById(R.id.player_header)
        if (viewModel.anime.sourceId == com.jing.sakura.repo.EnglishSource.ID) {
            englishSubtitles = requireActivity().findViewById<androidx.media3.ui.SubtitleView>(R.id.player_english_subtitles)
                .apply { styleEnglishSubtitles() }
            view.viewTreeObserver.addOnPreDrawListener(subtitlePosition)
        }
        playerHeaderTitle = requireActivity().findViewById(R.id.player_header_title)
        playerHeaderEpisode = requireActivity().findViewById(R.id.player_header_episode)
        playerHeaderTitle?.typeface = roundedFont
        playerHeaderEpisode?.typeface = roundedFont
        // XML shadow dimensions are raw pixels. Match the TV viewport at every output resolution.
        val density = resources.displayMetrics.density
        playerHeaderTitle?.setShadowLayer(3.3f * density, 0f, 1.5f * density, Color.BLACK)
        playerHeaderEpisode?.setShadowLayer(2.4f * density, 0f, 1.1f * density, Color.BLACK)
        playerHeaderTitle?.apply {
            val cover = viewModel.anime.coverUrl
            setArtworkAccent(initialArtworkAccent(cover))
            viewLifecycleOwner.lifecycleScope.launch {
                loadArtworkAccent(context, cover)?.let { setArtworkAccent(it) }
            }
            if (!TvOptions.simpleMotion) {
                setSingleLine()
                ellipsize = android.text.TextUtils.TruncateAt.MARQUEE
                isSelected = true
            }
        }
        commentCredit = requireActivity().findViewById<TextView>(R.id.player_comment_credit).apply {
            paint.isUnderlineText = true
            setOnClickListener {
                val url = creditedSource?.url ?: return@setOnClickListener
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                } catch (_: android.content.ActivityNotFoundException) {
                    context.showShortToast(url)
                }
            }
            // Remote users open this link in Comments, outside the transport's focus order.
            isFocusable = false
        }
        overlay = requireActivity().findViewById<DanmakuView>(R.id.player_danmaku).apply {
            bind(roundedFont)
            position = { player?.currentPosition ?: 0L }
            playbackSpeed = { player?.playbackParameters?.speed ?: 1f }
        }
        requireActivity().findViewById<ComposeView>(R.id.player_menu).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setAulamaTvContent {
                val restoreControls: () -> Unit = { glue?.host?.showControlsOverlay(true) }
                val close = {
                    val quality = menu == "quality"
                    pairing.cancel()
                    macIssue = null
                    menu = null
                    updateCaptionPanel(0)
                    if (quality) restoreControls()
                    val target = menuTrigger
                    menuTrigger = null
                    target?.postOnAnimation {
                        if (menu == null && target.isAttachedToWindow && !seasonFinaleVisible) {
                            if (skipSegmentActions?.hasFocus() != true) target.requestFocus()
                            renderSkipSegment(player?.currentPosition ?: 0L)
                            refreshTransientSkipAutoHideForRemoteInteraction()
                        }
                    }
                    scheduleControlsAutoHide()
                }
                val source = com.jing.sakura.compose.screen.LocalCardOrigin.current
                androidx.compose.runtime.remember(menu) {
                    menuTrigger?.let { button ->
                        source?.activate(PlayerProgressStyler.restingTransportBounds(button)?.toComposeRect())
                    }
                }
                when (menu) {
                    "subtitles" -> {
                        val options = availableSubtitleOptions
                        val labels = listOf("Off") + options.map { it.displayLabel }
                        val selectedIndex = if (activeSubtitleLanguage == SUBTITLE_OFF) 0 else {
                            val matched = activeSubtitleOption?.let { active ->
                                options.indexOfFirst { it.groupIndex == active.groupIndex && it.trackIndex == active.trackIndex }
                            } ?: -1
                            if (matched >= 0) matched + 1 else if (options.isNotEmpty()) 1 else 0
                        }
                        com.jing.sakura.compose.screen.SubtitleChoices(
                            labels = labels,
                            selectedIndex = selectedIndex,
                            close = close,
                            showControls = restoreControls,
                            onPanelWidth = ::updateCaptionPanel
                        ) { index ->
                            val localPlayer = player ?: return@SubtitleChoices
                            subtitleSelectionLockedForEpisode = true
                            if (index == 0) {
                                TvOptions.englishSubtitleLanguage = SUBTITLE_OFF
                                applySubtitleSelection(localPlayer, null, SUBTITLE_OFF)
                            } else {
                                val chosen = options.getOrNull(index - 1) ?: return@SubtitleChoices
                                TvOptions.englishSubtitleLanguage = chosen.preferenceKey
                                applySubtitleSelection(localPlayer, chosen, chosen.language)
                            }
                        }
                    }
                    "comments" -> com.jing.sakura.compose.screen.CommentControls(
                        viewModel.allowComments, close, restoreControls, episodeCommentsEmpty,
                        creditLabel = creditedSource?.label,
                        openCredit = { commentCredit?.performClick() },
                        translationNotice = translationNotice
                    ) {
                        if (!commentsEnabled || commentJob == null) loadComments(true)
                        else this@AnimePlayerFragment.overlay?.applySettings()
                    }
                    "episode" -> com.jing.sakura.compose.screen.PlayerChoices(
                        getString(R.string.player_episode_picker_title), viewModel.playList.map { it.episode },
                        viewModel.playIndex, close,
                        sources = viewModel.anime.playlists,
                        currentSource = viewModel.currentPlaylistIndex(),
                        onPanelWidth = ::updateCaptionPanel,
                        showControls = restoreControls,
                        switch = { switchSource(it, manual = true) }
                    ) {
                        failedPlaylistIndexes.clear()
                        if (it == viewModel.playIndex && (viewModel.videoUrl.value is Resource.Error || player?.playerError != null))
                            viewModel.retryLoadEpisode()
                        else viewModel.playEpisodeOfIndex(it)
                    }
                    "quality" -> {
                        androidx.compose.runtime.LaunchedEffect(macActive, macConnected, pairing.busy) {
                            if (Build.VERSION.SDK_INT >= 34 && !macActive && !pairing.busy) {
                                while (pairing.bound(context) != null) {
                                    if (pairing.reconcile(context.applicationContext)) {
                                        if (macConnected) restoreLocal()
                                        macIssue = MacConnectionIssue.REVOKED
                                        break
                                    }
                                    kotlinx.coroutines.delay(15000)
                                }
                            }
                        }
                        com.jing.sakura.compose.screen.PictureControls(
                            pending4kMode ?: current4kMode, close, restoreControls,
                            onPanelWidth = ::updateCaptionPanel,
                            includeSaver = !SrSupport.streamer, mac = macControl(), onChange = ::request4kMode,
                            registerBack = { back ->
                                qualityBack = back
                                if (back != null && pendingQualityBack) {
                                    pendingQualityBack = false
                                    back()
                                }
                            }
                        )
                    }
                    "speed" -> {
                        val speeds = listOf(.5f,.75f,1f,1.25f,1.5f,1.75f,2f)
                        com.jing.sakura.compose.screen.PlayerChoices("播放速度",
                            speeds.map { it.toString().removeSuffix(".0")+"×" },
                            speeds.indexOf(player?.playbackParameters?.speed ?: 1f), close, onLeft = true,
                            showControls = restoreControls, onPanelWidth = ::updateCaptionPanel) {
                            player?.setPlaybackSpeed(speeds[it])
                            glue?.updateSpeedAction(speeds[it])
                        }
                    }
                }
            }
        }
        speedBoostIndicator = requireActivity().findViewById(R.id.player_speed_boost)
        quickSeekOverlay = requireActivity().findViewById(R.id.player_quick_seek)
        seasonFinaleView = requireActivity().findViewById<ComposeView>(R.id.player_season_finale).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        }
        view.post {
            bindPlaybackFocusTargets()
            PlayerProgressStyler.apply(view)
            showPlayerHeader()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.playerSubTitle.collectLatest {
                        playerHeaderEpisode?.text = playerText(it)
                    }
                }
                launch {
                    viewModel.videoUrl.collectLatest(::renderVideoState)
                }
                // Leanback can stop progress callbacks while the controls are hidden.
                launch {
                    var tick = 0
                    while (isActive) {
                        kotlinx.coroutines.delay(500)
                        tick += 1
                        if (isResumed) {
                            player?.takeIf { it.playbackState == Player.STATE_READY }?.let { active ->
                                renderSkipSegment(active.currentPosition.coerceAtLeast(0L))
                            }
                        }
                        if (tick % 2 == 0) maybePrepareNext()
                    }
                }
                launch {
                    viewModel.playbackSegments.collectLatest {
                        if (player?.playbackState == Player.STATE_READY) {
                            renderSkipSegment(player?.currentPosition?.coerceAtLeast(0L) ?: 0L)
                        }
                    }
                }
            }
        }
    }

    fun pauseForSleep() { player?.pause() }

    internal fun saveBeforeExit(): Job? {
        flushAndHideQuickSeek()
        snapshotPlaybackPosition()
        val save = viewModel.stopSaveHistory(leavingPlayer = true)
        player?.pause()
        return save
    }

    internal fun cancelCenterKeyHold() {
        pendingCenterAction = null
        view?.removeCallbacks(centerLongPressRunnable)
        applyCenterKeyAction(centerKeyController.cancel())
    }

    override fun onPause() {
        cancelLoadWatchdog()
        cancelCenterKeyHold()
        flushAndHideQuickSeek()
        skipUiState.onRemoteInteraction()
        clearSkipActionsNow()
        // A system panel may pause the activity without ever stopping it.
        resumeAfterPause = player?.playWhenReady == true
        if (resumeAfterPause) {
            player?.pause()
        } else {
            snapshotPlaybackPosition()
            viewModel.stopSaveHistory()
        }
        macStream.playback(false, SystemClock.elapsedRealtime())
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (macActive) macStream.playback(player?.playbackState == Player.STATE_BUFFERING, SystemClock.elapsedRealtime())
        if (resumeAfterPause && !scrubbing) player?.play()
        resumeAfterPause = false
        player?.let { active ->
            if (active.playbackState == Player.STATE_READY) {
                renderSkipSegment(active.currentPosition.coerceAtLeast(0L))
            } else if (active.playbackState == Player.STATE_BUFFERING && active.playWhenReady &&
                !scrubbing && !macActive && silentReloadJob?.isActive != true
            ) {
                macEpisode?.let { armLoadWatchdog(active, it) }
            }
        }
        com.jing.sakura.TvSession.playback(player?.isPlaying == true)
    }

    override fun onStart() {
        super.onStart()
        val plan = outputPlan()
        Log.i("TvVideo", "UHD available=${plan.supported} videoPlane=${plan.videoPlane} mode=${plan.requestModeId}")
        heldMacSource?.let { saved ->
            heldMacRelease?.cancel()
            heldMacRelease = null
            if (saved === viewModel.videoUrl.value.getOrNull() && canKeepMacPlayer()) {
                resumeAfterPause = saved.sourceSwitchPlaying == true
                skipUiState.onSeek(saved.lastPlayPosition)
                syncVideoOutput()
                loadComments()
            } else {
                destroyPlayer()
            }
        }
        if (player == null) player = buildPlayer()
        if (quietPreviewEntry) hideControlsOverlay(false)
        view?.post {
            bindPlaybackFocusTargets()
            view?.let(PlayerProgressStyler::apply)
        }
    }

    private fun canKeepMacPlayer(): Boolean {
        val ctx = context ?: return false
        val ticket = macTicket ?: return false
        return activity?.isFinishing == false && activity?.isChangingConfigurations == false &&
            !seasonFinaleVisible && !scrubbing && !macSpeedBypass && macActive && macConnected &&
            !macSuppressed && !macDisconnectedByUser && macConfigJob?.isActive != true &&
            player?.playbackState == Player.STATE_READY && player?.playerError == null &&
            macOwner != null && macOwner == pairing.current() && ticket.pin == pairing.bound(ctx) &&
            macNetwork != null && macNetwork == MacStandby.network(ctx) &&
            !MacPairingStore.prefersLocal(ctx) && supports4kOutput()
    }

    override fun onStop() {
        cancelSilentRecovery()
        (activity as? PlaybackActivity)?.clearPreviewSnapshot()
        quietPreviewEntry = false
        flushAndHideQuickSeek()
        pendingWakeDirectionKey = null
        // Capture the original time before clearing an unconfirmed scrub preview.
        snapshotPlaybackPosition()
        val current = player
        val interrupted = if (current != null && current.canResumePlayback()) {
            macEpisode?.let { viewModel.rememberInterruptedPlayback(it, current.wasPlaying(), shouldRestoreMac()) }
        } else null
        val keepMac = interrupted?.resumeMac == true && canKeepMacPlayer()
        resumeAfterPause = false
        glue?.resetProgressSeek()
        pendingCenterAction = null
        view?.removeCallbacks(centerLongPressRunnable)
        menu = null
        menuTrigger = null
        clearComments()
        // The season is over and the sheet is a terminal state: leaving the app closes the player.
        if (seasonFinaleVisible) activity?.finish()
        clearSkipState()
        cancelControlsAutoHide()
        applyCenterKeyAction(centerKeyController.cancel())
        playerHeader?.removeCallbacks(hideHeaderRunnable)
        viewModel.stopSaveHistory()
        if (keepMac) {
            // A short trip through system settings must not close the video socket.
            // Release the decoder and Mac slot if the user stays in another app.
            heldMacSource = interrupted
            heldMacRelease = viewLifecycleOwner.lifecycleScope.launch {
                kotlinx.coroutines.delay(15_000L)
                destroyPlayer()
            }
        } else {
            destroyPlayer()
        }
        videoOutput.release()
        super.onStop()
    }

    private fun cancelSilentRecovery() {
        loadWatchdogJob?.cancel()
        loadWatchdogJob = null
        silentReloadJob?.cancel()
        silentReloadJob = null
        lookupRetryJob?.cancel()
        lookupRetryJob = null
    }

    private fun cancelLoadWatchdog() {
        loadWatchdogJob?.cancel()
        loadWatchdogJob = null
    }

    private fun currentPlaylistName(): String =
        viewModel.anime.playlists.getOrNull(viewModel.currentPlaylistIndex())?.name.orEmpty()

    private fun armLoadWatchdog(local: ExoPlayer, episode: EpisodeUrlAndHistory) {
        if (macActive || scrubbing || !local.playWhenReady || silentReloadJob?.isActive == true) return
        loadWatchdogJob?.cancel()
        loadWatchdogJob = viewLifecycleOwner.lifecycleScope.launch {
            val initialLoad = !episodeHasRenderedFirstFrame
            val timeoutMs = silentReload.stallTimeoutMs(initialLoad)
            val startBufferedPos = local.bufferedPosition.coerceAtLeast(0L)
            kotlinx.coroutines.delay(timeoutMs)
            if (!isActive || player !== local || macEpisode !== episode || macActive || scrubbing ||
                !local.playWhenReady || local.playbackState != Player.STATE_BUFFERING || local.playerError != null
            ) {
                return@launch
            }
            val progressed = PlaybackSilentReloadPolicy.hasBufferedProgress(
                initialBufferedPosMs = startBufferedPos,
                currentBufferedPosMs = local.bufferedPosition.coerceAtLeast(0L),
                totalBufferedDurationMs = local.totalBufferedDuration.coerceAtLeast(0L)
            )
            if (progressed) {
                val graceStartPos = local.bufferedPosition.coerceAtLeast(0L)
                kotlinx.coroutines.delay(silentReload.stallGraceMs())
                if (!isActive || player !== local || macEpisode !== episode || macActive || scrubbing ||
                    !local.playWhenReady || local.playbackState != Player.STATE_BUFFERING || local.playerError != null
                ) {
                    return@launch
                }
                val graceAdvance = (local.bufferedPosition.coerceAtLeast(0L) - graceStartPos).coerceAtLeast(0L)
                if (graceAdvance >= 3_000L && local.totalBufferedDuration >= 3_000L) {
                    armLoadWatchdog(local, episode)
                    return@launch
                }
            }
            val attempt = silentReload.takeRetry(SystemClock.elapsedRealtime(), fromStall = true)
            if (attempt != null) {
                silentReloadCurrentSource(local, episode, "LOAD_STALL", attempt)
            } else {
                Log.w(TAG, "Silent reload attempts exhausted after stall; switching playback source")
                local.stop()
                progressBarManager.hide()
                viewModel.stopSaveHistory()
                showPlaybackFailure(getString(R.string.player_load_timeout_error))
            }
        }
    }

    private fun silentReloadCurrentSource(
        local: ExoPlayer,
        episode: EpisodeUrlAndHistory,
        reason: String,
        attempt: PlaybackSilentReloadAttempt
    ) {
        cancelLoadWatchdog()
        openingWarmSource = false
        releaseNextBuffer()
        val resumePositionMs = if (episodeHasRenderedFirstFrame) {
            local.currentPosition.coerceAtLeast(0L)
        } else {
            maxOf(local.currentPosition.coerceAtLeast(0L), episodeTargetStartMs)
        }
        Log.i(
            TAG,
            "Silent reload #${attempt.attemptNumber}/${attempt.maxAttempts} reason=$reason pos=${resumePositionMs}ms"
        )
        // Keep the loading ring steadily visible without moving controls, header or activity.
        if (!scrubbing) progressBarManager.show()
        local.stop()
        sourceRefresh?.cancel()
        sourceRefresh = null
        silentReloadJob?.cancel()
        silentReloadJob = viewLifecycleOwner.lifecycleScope.launch {
            if (attempt.delayMs > 0L) kotlinx.coroutines.delay(attempt.delayMs)
            if (!isActive || player !== local || macEpisode !== episode || macActive) return@launch
            withContext(Dispatchers.IO) {
                runCatching { okHttpClient.connectionPool.evictAll() }
            }
            val refreshed = kotlinx.coroutines.withTimeoutOrNull(6_000L) {
                runCatching { viewModel.refreshExpiredSource(episode) }.getOrNull()
            }
            if (!isActive || player !== local || macEpisode !== episode || macActive) return@launch
            val target = (refreshed ?: episode).copy(previewHandoffId = null)
            macEpisode = target
            remainingFallbackUrls = target.fallbackUrls
            episodeTargetStartMs = resumePositionMs
            val shouldPlay = local.playWhenReady
            local.setMediaSource(episodeSource(target, directRetry = true), resumePositionMs)
            local.playWhenReady = shouldPlay
            local.prepare()
            if (shouldPlay && !scrubbing) {
                armLoadWatchdog(local, target)
            }
        }
    }

    private fun refreshExpiredSource(local: ExoPlayer, episode: EpisodeUrlAndHistory, error: String) {
        Log.i("Mac4K", "Media URL or byte range expired, requesting fresh playback URL")
        openingWarmSource = false
        progressBarManager.show()
        sourceRefresh?.cancel()
        sourceRefresh = viewLifecycleOwner.lifecycleScope.launch {
            val updated = viewModel.refreshExpiredSource(episode)
            if (!isActive || player !== local || macEpisode !== episode || local.playerError == null) return@launch
            resumeSource(local, updated, error)
        }
    }

    private fun resumeSource(local: ExoPlayer, updated: EpisodeUrlAndHistory?, error: String) {
        if (updated == null) {
            clearMac()
            progressBarManager.hide()
            viewModel.stopSaveHistory()
            showPlaybackFailure(error)
            return
        }
        macEpisode = updated
        remainingFallbackUrls = updated.fallbackUrls
        watchMac(local, updated)
        val ticket = macTicket.takeIf { macActive }
        if (ticket != null) macStream.playback(true, SystemClock.elapsedRealtime())
        local.switchMacSource(episodeSource(updated), ticket, appliedMacConfig)
    }

    private fun renderVideoState(resource: Resource<EpisodeUrlAndHistory>) {
        glue?.refreshEpisodeActions()
        // STARTED replays the checkpoint. Preparing it again would tear down the live channel.
        val retained = heldMacSource
        heldMacSource = null
        if (retained != null && retained === resource.getOrNull()) return
        macOpening?.cancel()
        macOpening = null
        sourceRefresh?.cancel()
        sourceRefresh = null
        cancelSilentRecovery()
        val activeEpisodeId = viewModel.playList.getOrNull(viewModel.playIndex)?.episodeId
        if (activeEpisodeId != lookupRetryEpisodeId) {
            lookupRetryEpisodeId = activeEpisodeId
            lookupRetryCount = 0
        }
        when (resource) {
            is Resource.Loading -> {
                clearSkipState()
                resetQuickSeekWithoutCommit()
                englishSubtitles?.apply { setCues(emptyList()); visibility = View.GONE }
                remainingFallbackUrls = emptyList()
                clearComments()
                progressBarManager.show()
                if (lookupRetryCount == 0) {
                    playerHeaderEpisode?.text = loadingLabel()
                    showPlayerHeader()
                }
            }
            is Resource.Error -> {
                clearSkipState()
                remainingFallbackUrls = emptyList()
                releaseNextBuffer()
                (activity as? PlaybackActivity)?.clearPreviewSnapshot()
                if (PlaybackSilentReloadPolicy.isRetryableLookupError(resource.message) &&
                    lookupRetryCount < PlaybackSilentReloadPolicy.MAX_TRANSIENT_LOOKUP_RETRIES
                ) {
                    lookupRetryCount += 1
                    progressBarManager.show()
                    lookupRetryJob = viewLifecycleOwner.lifecycleScope.launch {
                        kotlinx.coroutines.delay(PlaybackSilentReloadPolicy.LOOKUP_RETRY_DELAY_MS)
                        if (!isActive || viewModel.playList.getOrNull(viewModel.playIndex)?.episodeId != activeEpisodeId) {
                            return@launch
                        }
                        viewModel.retryLoadEpisode()
                    }
                    return
                }
                lookupRetryCount = 0
                progressBarManager.hide()
                showPlaybackFailure(resource.message)
            }
            is Resource.Success -> {
                // Let discovery finish alongside URL resolution, including when the
                // user starts playback immediately after launching the app.
                macOpening = viewLifecycleOwner.lifecycleScope.launch {
                    // Do not freeze a live preview for discovery. watchMac can finish the
                    // connection during playback if no prepared channel was available.
                    val livePreview = adoptedPreviewHandoffId != null && !viewModel.anime.detailWarm
                    if (!livePreview && macTicket == null && !macDisconnectedByUser && MacStandby.busy &&
                        MacPairingStore.loadConfig(requireContext()).isEnabled) {
                        kotlinx.coroutines.withTimeoutOrNull(2_500L) {
                            while (MacStandby.busy) kotlinx.coroutines.delay(40)
                        }
                    }
                    loadEpisode(resource.data)
                }
            }
        }
    }

    private fun loadEpisode(payload: EpisodeUrlAndHistory) {
        cancelSilentRecovery()
        cancelCenterKeyHold()
        recovery = PlaybackRecovery()
        val routeProvider = com.jing.sakura.auth.historyRoute(
            viewModel.anime.animeId,
            payload.episode.episodeId,
            viewModel.playIndex
        )?.provider
        silentReload.reset(
            PlaybackSilentReloadPolicy.profileFor(
                provider = routeProvider,
                videoUrl = payload.videoUrl,
                playlistName = currentPlaylistName(),
                englishStream = EnglishStream.decode(payload.episode.episodeId) != null
            )
        )
        lookupRetryCount = 0
        macReconnect = MacReconnect()
        remainingFallbackUrls = payload.fallbackUrls
        glue?.resetProgressSeek()
        val localPlayer = player ?: return
        if (payload.previewHandoffId == null) quietPreviewEntry = false
        progressBarManager.show()
        handledEndedEpisodeIndex = -1
        nearEndAutoAdvanceSuppressed = false
        clearSkipState()
        val wantsEnglishCaptions = englishSubtitles != null
        if (wantsEnglishCaptions && payload.englishCaptions.isNullOrBlank()) {
            rejectEnglishSource(localPlayer, "English subtitles are unavailable for this title.",
                payload.lastPlayPosition, payload.sourceSwitchPlaying ?: true)
            return
        }
        if (wantsEnglishCaptions) {
            availableSubtitleOptions = emptyList()
            activeSubtitleOption = null
            subtitleSelectionLockedForEpisode = false
            activeSubtitleLanguage = TvOptions.englishSubtitleLanguage
        }
        val trackParams = (trackSelector?.buildUponParameters() ?: localPlayer.trackSelectionParameters.buildUpon()).apply {
            if (wantsEnglishCaptions) englishPlayback(TvOptions.englishSubtitleLanguage)
            else setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, true)
        }
        val builtParams = trackParams.build()
        trackSelector?.setParameters(builtParams) ?: run { localPlayer.trackSelectionParameters = builtParams }
        englishSubtitles?.apply {
            applyEnglishSubtitleStyle(TvOptions.englishSubtitleLanguage)
            setCues(emptyList())
            visibility = if (wantsEnglishCaptions && TvOptions.englishSubtitleLanguage != SUBTITLE_OFF) View.VISIBLE else View.GONE
        }
        if (wantsEnglishCaptions) glue?.updateSubtitleAction(TvOptions.englishSubtitleLanguage)
        trackFallbackEpisode(payload.episode.episode)

        nextAttempted = false
        val assisted = previewMac
        previewMac = null
        val previewOwner = if (assisted != null) pairing.current() else null
        val reuseMac = previewOwner != null && assisted != null && assisted.current(requireContext()) && supports4kOutput() &&
            !macDisconnectedByUser && supportsMacSpeed(localPlayer.playbackParameters.speed)
        val retainsPreview = (assisted == null || reuseMac) && payload.previewHandoffId != null &&
            payload.previewHandoffId == adoptedPreviewHandoffId &&
            localPlayer.currentMediaItem?.localConfiguration?.uri?.toString() == payload.videoUrl &&
            localPlayer.playerError == null && localPlayer.playbackState != Player.STATE_IDLE &&
            localPlayer.playbackState != Player.STATE_ENDED
        adoptedPreviewHandoffId = null
        val sourceOnly = payload.previewHandoffId != null && payload.previewHandoffId == macPreviewSource
        macPreviewSource = null
        if (!retainsPreview && assisted != null) {
            assisted.release()
            syncVideoOutput()
        }
        if (payload.previewHandoffId != null && !retainsPreview && !sourceOnly && assisted == null) {
            // The preview can fail after the activity claims it but before this listener binds.
            // Never strand a READY payload on an already-ended/error player or reuse that URL.
            (activity as? PlaybackActivity)?.clearPreviewSnapshot()
            viewModel.retryLoadEpisode()
            return
        }
        cancelModeChange()
        val previousTicket = macTicket?.takeIf { macConnected && !macDisconnectedByUser &&
            macOwner == pairing.current() && pairing.bound(requireContext()) == it.pin }
        clearMac()
        macEpisode = payload
        macSuppressed = macDisconnectedByUser || MacPairingStore.prefersLocal(requireContext())
        macIssue = null
        macConfig = MacPairingStore.loadConfig(requireContext())
        restoreLocalMode = savedLocalMode()
        val ready = if (retainsPreview || macSuppressed || Build.VERSION.SDK_INT < 34 || !supports4kOutput() ||
            !supportsMacSpeed(localPlayer.playbackParameters.speed)) null
            else previousTicket ?: MacStandby.take(requireContext(), pairing)
        ready?.route = null
        if (payload.resumeMac) {
            // Returning is not a new request to take another TV's slot.
            firstMacPlayback = false
            if (ready == null && !macSuppressed && macConfig.isEnabled) {
                // Allow reconnect at READY even when the viewer had paused the video.
                macReconnect.interrupted(SystemClock.elapsedRealtime())
            }
        }
        viewModel.changePlayingEpisode(payload.episode)
        menu = null
        menuTrigger = null
        loadComments()
        val translatedTitle = if (TvLanguagePreferences.get(requireContext()).language.value == TvLanguage.English) {
            com.jing.sakura.data.EnglishCatalog.current.display(
                id = if (viewModel.anime.sourceId == com.jing.sakura.repo.CycaniSource.SOURCE_ID) viewModel.anime.animeId else "",
                title = viewModel.anime.animeName
            ).title
        } else null
        playerHeaderTitle?.text = translatedTitle ?: playerText(viewModel.anime.animeName)
        playerHeaderEpisode?.text = playerText(payload.episode.episode)
        showPlayerHeader()
        glue?.title = ""
        glue?.subtitle = ""
        if (retainsPreview) {
            episodeHasRenderedFirstFrame = episodeHasRenderedFirstFrame ||
                localPlayer.isPlaying ||
                (!viewModel.anime.detailWarm && localPlayer.playbackState == Player.STATE_READY)
            episodeTargetStartMs = localPlayer.currentPosition.coerceAtLeast(0L)
            // MacSource and its decoder are already live. Do not clear the route, seek or prepare again.
            if (assisted != null && previewOwner != null) {
                firstMacPlayback = false
                bindMac(localPlayer, payload, assisted.ticket, previewOwner, assisted.config)
                macActive = true
                macStream.playback(localPlayer.playbackState == Player.STATE_BUFFERING, SystemClock.elapsedRealtime())
                glue?.update4kAction(Tv4kMode.OFF, mac = true, macConfig = assisted.config)
            }
            if (wantsEnglishCaptions && localPlayer.playbackState == Player.STATE_READY &&
                rejectInvalidEnglishSource(localPlayer)) return
            if (wantsEnglishCaptions) {
                refreshEnglishSubtitleTracks(localPlayer, localPlayer.currentTracks)
                if (activeSubtitleLanguage != SUBTITLE_OFF) {
                    englishSubtitles?.showEnglishCues(localPlayer.currentCues.cues)
                }
            }
            localPlayer.currentPosition.coerceAtLeast(0L).takeIf { it > 0L }?.let(skipUiState::onSeek)
            watchMac(localPlayer, payload)
            localPlayer.volume = 1f
            if (localPlayer.isPlaying) restoreLocalPreference()
            localPlayer.playWhenReady = true
            snapshotPlaybackPosition()
            viewModel.startSaveHistory()
            if (localPlayer.playbackState == Player.STATE_READY) {
                progressBarManager.hide()
                renderSkipSegment(localPlayer.currentPosition.coerceAtLeast(0L))
            } else {
                progressBarManager.show()
                if (!macActive && !scrubbing) armLoadWatchdog(localPlayer, payload)
            }
            scheduleControlsAutoHide()
            return
        }
        // The Mac route needs a new decoder. Keep the old frame until the new surface
        // actually presents video, even when the source has already resolved.
        val continuing = (sourceOnly || retainsPreview) && !viewModel.anime.detailWarm
        if (!continuing) (activity as? PlaybackActivity)?.clearPreviewSnapshot()

        val prepared = nextBuffer?.takeIf { it.episode === payload }
        if (prepared == null) releaseNextBuffer()
        openingWarmSource = prepared != null
        val mediaSource = prepared?.claim() ?: episodeSource(payload)
        val startPositionMs = if (continuing) {
            if (retainsPreview) localPlayer.currentPosition.coerceAtLeast(0L)
            else payload.lastPlayPosition.coerceAtLeast(0L)
        } else payload.startMs
        if (startPositionMs > 0L) {
            skipUiState.onSeek(startPositionMs)
            if (payload.sourceSwitchPlaying != null &&
                payload.videoDuration > 0L &&
                startPositionMs >= (payload.videoDuration - 2_000L).coerceAtLeast(0L)
            ) {
                nearEndAutoAdvanceSuppressed = true
            }
        }
        if (!continuing && payload.lastPlayPosition > 0L && payload.sourceSwitchPlaying == null) {
            if (startPositionMs == 0L) {
                requireContext().showShortToast(getString(R.string.player_finished_restart))
            } else {
                requireContext().showShortToast(
                    getString(
                        R.string.player_resume_template,
                        (startPositionMs / 1000L).secondsToMinuteAndSecondText()
                    )
                )
            }
        }

        // A new episode or source must pass its own decoder and colour checks.
        if (streamer != null || localPlayer.srRoute()?.requested == true)
            apply4kMode(Tv4kMode.OFF, announce = false)
        // Select the route before prepare(). MacSource verifies the actual input
        // track before sending its first sample; no local first frame or extra seek.
        val owner = pairing.current()
        val source = if (ready != null && owner != null) {
            @Suppress("DEPRECATION")
            val target = macConfig.forDisplay(pairing.supportsHdr10(requireActivity().windowManager.defaultDisplay))
            if (!target.isEnabled) ready.discardChannel()
            if (firstMacPlayback && target.isEnabled) ready.requestPriority(playback = true)
            firstMacPlayback = false
            bindMac(localPlayer, payload, ready, owner, target)
            macActive = target.isEnabled
            macStream.playback(macActive, SystemClock.elapsedRealtime())
            glue?.update4kAction(Tv4kMode.OFF, mac = true, macConfig = target)
            Log.i("Mac4K", "Preparing first frame 4k=${target.upscale} hdr=${target.hdr}")
            MacSource(mediaSource, ready, target)
        } else mediaSource
        episodeHasRenderedFirstFrame = false
        episodeTargetStartMs = startPositionMs
        localPlayer.setMediaSource(source, startPositionMs)
        localPlayer.playWhenReady = payload.sourceSwitchPlaying ?: true
        localPlayer.prepare()
        if (localPlayer.playWhenReady && !macActive && !scrubbing) {
            armLoadWatchdog(localPlayer, payload)
        }
        watchMac(localPlayer, payload)
    }

    private fun episodeSource(payload: EpisodeUrlAndHistory, directRetry: Boolean = false) =
        episodeMediaSource(
            okHttpClient,
            payload.videoUrl,
            payload.headers,
            bufferControl,
            payload.englishCaptions,
            subtitleTracks = payload.subtitleTracks,
            englishStream = EnglishStream.decode(payload.episode.episodeId) != null,
            directRetry = directRetry
        )

    private fun releaseNextBuffer() {
        nextBuffer?.release()
        nextBuffer = null
        viewModel.clearNext()
    }

    private suspend fun maybePrepareNext() {
        val current = player ?: return
        if (openingWarmSource) return
        if (nextBuffer != null && (macActive || nextBuffer?.expired == true || !hasPlaybackHeadroom())) {
            releaseNextBuffer()
            nextAttempted = false
        }
        if (handledEndedEpisodeIndex >= 0 || seasonFinaleVisible ||
            !viewModel.hasNextEpisode() || viewModel.videoUrl.value !is Resource.Success) return
        if (current.contentDuration <= 0L || current.isCurrentMediaItemLive) return
        val left = current.contentDuration - current.currentPosition
        if (left > 65_000 && nextAttempted) {
            releaseNextBuffer()
            nextAttempted = false
        }
        if (nextAttempted || left !in 2_000L..60_000L || scrubbing || !current.isPlaying ||
            macActive || current.totalBufferedDuration < minOf(10_000L, left - 500L)) return
        if (!canWarmEpisode(requireContext())) return
        nextAttempted = true
        try {
            val episode = kotlinx.coroutines.withTimeoutOrNull(8_000L) { viewModel.resolveNext() } ?: return
            if (player !== current || !current.isPlaying || macActive ||
                current.contentDuration - current.currentPosition !in 1L..60_000L ||
                !canWarmEpisode(requireContext())) {
                viewModel.clearNext()
                nextAttempted = false
                return
            }
            nextBuffer = NextEpisodeBuffer(requireContext().applicationContext, current, okHttpClient,
                bufferControl, episode, allowNativeUhd())
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            releaseNextBuffer()
        }
    }

    // Continue local playback throughout discovery. Only a saved TLS
    // fingerprint can trigger a switch without a remote-control action.
    private fun readyForAutomaticMac(local: ExoPlayer): Boolean =
        isResumed && !macSuppressed && !macDisconnectedByUser && !macConnected && menu == null &&
            pairing.current() != null &&
            !current4kMode.isEnabled && pending4kMode == null && !scrubbing &&
            !quickSeekController.hasPendingCommit &&
            (local.isPlaying || macReconnect.pending && !local.playWhenReady && local.playbackState == Player.STATE_READY)

    @Suppress("DEPRECATION")
    private fun watchMac(local: ExoPlayer, episode: EpisodeUrlAndHistory) {
        macSearch?.cancel()
        macSearch = null
        if (Build.VERSION.SDK_INT < 34 || !supports4kOutput() || pairing.bound(requireContext()) == null) return
        macSearch = viewLifecycleOwner.lifecycleScope.launch {
            val fastUntil = SystemClock.elapsedRealtime() + 8_000L
            while (isActive && player === local && macEpisode === episode) {
                if (pairing.bound(requireContext()) == null) { macSearch = null; break }
                if (readyForAutomaticMac(local) && !pairing.busy && !MacStandby.busy &&
                    macReconnect.due(SystemClock.elapsedRealtime()) &&
                    pairing.eligible(local, requireActivity().windowManager.defaultDisplay, requireHdr = false)) {
                    connectMac(automatic = true)
                    kotlinx.coroutines.delay(if (macReconnect.pending) 500 else 15000)
                } else kotlinx.coroutines.delay(if (!macConnected && SystemClock.elapsedRealtime() < fastUntil) 100 else 1500)
            }
        }
    }

    private fun clearMac() {
        macSpeedBypass = false
        macStream.resetRate()
        pairing.cancel()
        macGuard?.cancel()
        macGuard = null
        macStream.playback(false, SystemClock.elapsedRealtime())
        macConfigJob?.cancel()
        macConfigJob = null
        val wasConnected = macConnected || macActive
        macTicket?.let(MacStandby::released)
        macTicket = null
        macOwner = null
        macNetwork = null
        macConnected = false
        macActive = false
        if (wasConnected) {
            syncVideoOutput()
            glue?.update4kAction(current4kMode)
        }
    }

    @Suppress("DEPRECATION")
    private fun macControl(): MacControl? {
        if (Build.VERSION.SDK_INT < 34 || !supports4kOutput()) return null
        if (macConnected) {
            val hdrSupported = pairing.supportsHdr10(requireActivity().windowManager.defaultDisplay)
            return MacControl.Connected(
                processing = macActive,
                unsupported = macIssue == MacConnectionIssue.SOURCE,
                config = if (hdrSupported) macConfig else macConfig.copy(hdr = MacHdrLevel.OFF),
                hdrSupported = hdrSupported,
                onConfigChange = ::requestMacConfig,
                disconnect = {
                    // Respect this choice through auto-next. Keep the saved pairing for reconnection.
                    macDisconnectedByUser = true
                    macSuppressed = true
                    restoreLocal()
                },
            )
        }
        if (pairing.busy) return MacControl.Connecting(pairing.code) {
            macSuppressed = true
            pairing.cancel()
        }
        return MacControl.Local(pairing.bound(requireContext()) != null, macIssue) {
            macIssue = null
            connectMac(automatic = false)
        }
    }

    @Suppress("DEPRECATION")
    private fun requestMacConfig(requested: MacAssistConfig) {
        if (Build.VERSION.SDK_INT < 34 || !macConnected) return
        val display = requireActivity().windowManager.defaultDisplay
        val hdrSupported = pairing.supportsHdr10(display)
        val next = if (hdrSupported) requested else requested.copy(hdr = MacHdrLevel.OFF)
        if (next == macConfig) return
        macIssue = null
        macConfig = next
        macConfigJob?.cancel()
        if (next == appliedMacConfig) return
        val local = player ?: return
        val episode = macEpisode ?: return
        val ticket = macTicket ?: return
        macConfigJob = viewLifecycleOwner.lifecycleScope.launch {
            kotlinx.coroutines.delay(300)
            // A source swap clears videoFormat while the Mac opens the next stream.
            // Only the latest slider value survives, even if the user closes the panel.
            val deadline = SystemClock.uptimeMillis() + 12_000L
            while (true) {
                if (!macConnected || player !== local || macEpisode !== episode || macTicket !== ticket) return@launch
                val action = next.switchAction(local.playbackState, local.videoFormat != null) {
                    pairing.eligible(local, display, requireHdr = next.hdr.isEnabled, macActive = macActive)
                }
                if (action == MacSwitch.APPLY) break
                if (action != MacSwitch.WAIT || SystemClock.uptimeMillis() >= deadline) {
                    macConfig = appliedMacConfig
                    if (action == MacSwitch.UNSUPPORTED) macIssue = MacConnectionIssue.SOURCE
                    return@launch
                }
                kotlinx.coroutines.delay(100)
            }
            if (next.isEnabled && !appliedMacConfig.isEnabled) ticket.requestPriority(playback = true)
            macSpeedBypass = false
            appliedMacConfig = next
            MacPairingStore.saveConfig(requireContext(), next)
            syncVideoOutput(next)
            if (switchBufferedMac(local, episode, ticket, next)) return@launch
            if (!next.isEnabled) {
                if (macActive) {
                    macActive = false
                    glue?.update4kAction(Tv4kMode.OFF, mac = true, macConfig = next)
                    ticket.route = null
                    local.switchMacSource(episodeSource(episode), null)
                }
                return@launch
            }
            if (current4kMode.isEnabled) apply4kMode(Tv4kMode.OFF, announce = false)
            macActive = true
            glue?.update4kAction(Tv4kMode.OFF, mac = true, macConfig = next)
            macStream.playback(true, SystemClock.elapsedRealtime())
            local.switchMacSource(episodeSource(episode), ticket, next)
        }
    }

    // Keep the pairing, saved sliders and source buffer. Only bypass the encoder while
    // the local playback clock cannot keep up. A seek or an ordinary pause never opts out.
    private fun bypassMacForSpeed(bypass: Boolean) {
        val local = player ?: return
        val ticket = macTicket ?: return
        val episode = macEpisode ?: return
        if (!macConnected || bypass == macSpeedBypass || !appliedMacConfig.isEnabled) return
        val next = if (bypass) MacAssistConfig(Mac4kLevel.OFF, MacHdrLevel.OFF) else appliedMacConfig
        macConfigJob?.cancel()
        macSpeedBypass = bypass
        macStream.resetRate()
        syncVideoOutput(next)
        Log.i("Mac4K", "Temporary speed bypass=$bypass")
        if (!switchBufferedMac(local, episode, ticket, next)) {
            macActive = next.isEnabled
            macStream.playback(macActive, SystemClock.elapsedRealtime())
            glue?.update4kAction(Tv4kMode.OFF, mac = true, macConfig = next)
            local.switchMacSource(episodeSource(episode), ticket, next)
        }
    }

    private fun switchBufferedMac(local: ExoPlayer, episode: EpisodeUrlAndHistory,
                                  ticket: MacTicket, next: MacAssistConfig): Boolean {
        val route = ticket.route ?: return false
        // Turning both sliders off may interrupt an in-flight switch. Keep the
        // original loader and let the decoder flush select the clear track.
        if (!local.isCurrentMediaItemSeekable || (local.playbackState != Player.STATE_READY &&
                (next.isEnabled || local.playbackState != Player.STATE_BUFFERING))) return false
        macActive = next.isEnabled
        glue?.update4kAction(Tv4kMode.OFF, mac = true, macConfig = next)
        if (route.applied == next && route.requested == next) return true
        macStream.playback(macActive, SystemClock.elapsedRealtime())
        route.requested = next
        // A one-millisecond offset prevents Media3 eliding a seek while paused.
        Log.i("Mac4K", "Changing quality on buffered source")
        local.seekPastSegment(local.currentPosition.coerceAtLeast(0L) + 1L)
        macConfigJob = viewLifecycleOwner.lifecycleScope.launch {
            kotlinx.coroutines.delay(500)
            if (route.applied == next || ticket.route !== route || macTicket !== ticket ||
                !macConnected || macEpisode !== episode || player !== local) return@launch
            Log.i("Mac4K", "Decoder did not reset, replacing source")
            local.switchMacSource(episodeSource(episode), ticket, next)
        }
        return true
    }

    private fun waitForMacSlot(issue: MacConnectionIssue) {
        macIssue = issue
        macReconnect.waitForSlot(SystemClock.elapsedRealtime())
        if (issue == MacConnectionIssue.HANDED_OFF || issue == MacConnectionIssue.BUSY ||
            issue == MacConnectionIssue.STANDBY) MacStandby.waitForRender()
        if (issue == MacConnectionIssue.HANDED_OFF && !announcedHandoff) {
            announcedHandoff = true
            requireContext().showShortToast(playerText("Mac 已轉為其他電視運算，繼續播放原片"))
        }
    }

    @Suppress("DEPRECATION")
    private fun connectMac(automatic: Boolean) {
        if (Build.VERSION.SDK_INT < 34 || macConnected || pairing.busy) return
        val local = player
        val episode = macEpisode
        val display = requireActivity().windowManager.defaultDisplay
        if (local == null || episode == null || !pairing.eligible(local, display, requireHdr = false)) {
            if (!automatic) macIssue = MacConnectionIssue.SOURCE
            return
        }
        cancelModeChange()
        val context = requireContext().applicationContext
        val priority = !automatic || firstMacPlayback
        val ready = if (automatic && MacStandby.waitingForRender) null else MacStandby.take(context, pairing)
        fun start(result: (MacTicket?, MacConnectionIssue?) -> Unit) {
            if (ready != null) result(ready, null)
            else {
                if (!MacStandby.waitingForRender) MacStandby.clear()
                pairing.connect(context, viewLifecycleOwner.lifecycleScope, automatic, priority = priority, result = result)
            }
        }
        start connect@{ ticket, failure ->
            if (player !== local || episode !== macEpisode) return@connect
            if (failure?.isAdmissionIssue == true) {
                firstMacPlayback = false
                waitForMacSlot(failure)
                return@connect
            }
            if (failure == MacConnectionIssue.REVOKED) {
                macIssue = failure
                return@connect
            }
            if (automatic) {
                if (!readyForAutomaticMac(local)) {
                    ticket?.discardChannel()
                    return@connect
                }
                if (ticket == null && macReconnect.pending) noteMacInterruption()
            } else if (menu != "quality") return@connect
            if (ticket == null || !pairing.eligible(local, display, requireHdr = false)) {
                if (!automatic) macIssue = failure ?: MacConnectionIssue.SOURCE
                return@connect
            }
            val owner = pairing.current() ?: return@connect
            val hdrSupported = pairing.supportsHdr10(display)
            val targetConfig = MacPairingStore.loadConfig(requireContext()).forDisplay(hdrSupported)
            if (MacStandby.waitingForRender) MacStandby.clear()
            if (priority && targetConfig.isEnabled) ticket.requestPriority(playback = true)
            firstMacPlayback = false
            if (current4kMode.isEnabled) apply4kMode(Tv4kMode.OFF, announce = false)
            bindMac(local, episode, ticket, owner, targetConfig)
            if (!automatic) MacPairingStore.setLocalPreference(context, false)
            macSuppressed = false
            if (macSearch == null) watchMac(local, episode)
            if (targetConfig.isEnabled) {
                if (!switchBufferedMac(local, episode, ticket, targetConfig)) {
                    macActive = true
                    glue?.update4kAction(Tv4kMode.OFF, mac = true, macConfig = targetConfig)
                    macStream.playback(true, SystemClock.elapsedRealtime())
                    local.switchMacSource(episodeSource(episode), ticket, targetConfig)
                }
            } else {
                macActive = false
                macReconnect.restored(SystemClock.elapsedRealtime())
                glue?.update4kAction(Tv4kMode.OFF, mac = true, macConfig = targetConfig)
            }
        }
    }

    private fun bindMac(local: ExoPlayer, episode: EpisodeUrlAndHistory, ticket: MacTicket,
                        owner: String, targetConfig: MacAssistConfig) {
        syncVideoOutput(targetConfig)
        macStream.newSpeedSession()
        macConfig = targetConfig
        appliedMacConfig = targetConfig
        macTicket = ticket
        ticket.fastPlayback = local.playbackParameters.speed > 1f
        MacStandby.acquired(ticket)
        macOwner = owner
        macNetwork = MacStandby.network(requireContext())
        macConnected = true
        macIssue = null
        macDisconnectedByUser = false
        macGuard?.cancel()
        macGuard = viewLifecycleOwner.lifecycleScope.launch {
            launch {
                while (isActive && macTicket === ticket && player === local) {
                    kotlinx.coroutines.delay(1000)
                    if (scrubbing || !macActive || local.playbackState == Player.STATE_IDLE || pairing.current() != owner) continue
                    when (macStream.lease(ticket.acceptedAtMs, SystemClock.elapsedRealtime())) {
                        MacStreamGuard.Lease.WAIT -> continue
                        MacStreamGuard.Lease.EXPIRED -> {
                            Log.w("Mac4K", "Renewal deadline reached")
                            recoverMacStream()
                            break
                        }
                        MacStreamGuard.Lease.RENEW -> {
                            val renewed = ticket.renew()
                            if (!isActive || macTicket !== ticket) break
                            if (renewed) Log.i("Mac4K", "Stream renewed")
                            else {
                                Log.w("Mac4K", "Renewal interrupted, retry pending")
                                kotlinx.coroutines.delay(3000)
                            }
                        }
                    }
                }
            }
            while (isActive && macTicket === ticket && player === local) {
                kotlinx.coroutines.delay(1000)
                val changed = pairing.current() != owner
                val now = SystemClock.elapsedRealtime()
                val busy = scrubbing || changed || menu != null || macConfigJob?.isActive == true
                val watching = local.isPlaying || (local.playWhenReady && local.playbackState == Player.STATE_BUFFERING)
                if (macSpeedBypass && !changed) {
                    if (macStream.retryAtSpeed(now, local.playbackParameters.speed,
                            !busy && local.isPlaying && local.isCurrentMediaItemSeekable, local.totalBufferedDuration)) {
                        bypassMacForSpeed(false)
                    }
                    continue
                }
                if (!macActive || !watching || busy) macStream.resetRate()
                else if (macStream.behind(now, local.currentPosition, local.playbackParameters.speed,
                        local.videoDecoderCounters?.droppedBufferCount ?: 0, local.totalBufferedDuration,
                        local.videoDecoderCounters?.renderedOutputBufferCount)) {
                    bypassMacForSpeed(true)
                    continue
                }
                if (changed || isResumed && watching && !scrubbing && macActive && macStream.stalled(now, ticket.lastFrameMs)) {
                    if (!changed && ticket.hasVideo && recovery.take(PlaybackRecovery.Failure.MAC_TRANSPORT, now)) {
                        Log.w("Mac4K", "Retrying stalled stream at current position")
                        macStream.playback(true, now)
                        local.switchMacSource(episodeSource(macEpisode ?: episode), ticket, appliedMacConfig)
                        continue
                    }
                    Log.w("Mac4K", if (changed) "Session changed" else "Continuous buffering timeout")
                    if (changed) restoreLocal(failed = macActive) else recoverMacStream()
                    break
                }
            }
        }
    }

    private fun noteMacInterruption() {
        if (macReconnect.interrupted(SystemClock.elapsedRealtime())) showMacInterruption()
    }

    private fun recoverMacStream() {
        val local = player ?: return
        val episode = macEpisode ?: return
        Log.i("Mac4K", "Resuming original video and refreshing Mac session")
        noteMacInterruption()
        restoreLocal()
        watchMac(local, episode)
    }

    private fun showMacInterruption() {
        if (menu == "quality") macIssue = MacConnectionIssue.INTERRUPTED
        else requireContext().showShortToast(playerText("MacBook 協作中斷，已切回原片"))
    }

    private fun restoreLocal(failed: Boolean = false) {
        val local = player ?: return
        val episode = macEpisode ?: return
        val wasActive = macActive
        clearMac()
        if (failed) showMacInterruption()
        if (wasActive) {
            local.switchMacSource(episodeSource(episode), null)
        }
    }

    private fun buildPlayer(): ExoPlayer {
        val preview = (activity as? PlaybackActivity)?.takePreviewPlayer()
        if (preview != null && viewModel.anime.detailWarm && MacStandby.expectsChannel &&
            Build.VERSION.SDK_INT >= 34 && supports4kOutput() &&
            !MacPairingStore.prefersLocal(requireContext()) && MacPairingStore.loadConfig(requireContext()).isEnabled) {
            // Reuse the resolved URL, position and comments, not the already
            // decoded SDR preview. Never attach it to the full-screen surface.
            macPreviewSource = viewModel.anime.previewHandoffId
            preview.release()
        } else preview?.let { transfer ->
            bufferControl = transfer.control ?: PreviewHandoffLoadControl.create(previewing = false)
            openingWarmSource = true
            trackSelector = transfer.trackSelector
            adoptedPreviewHandoffId = viewModel.anime.previewHandoffId
            previewMac = transfer.mac
            // Size the destination before Leanback attaches the already-running UHD decoder.
            if (previewMac != null) syncVideoOutput()
            previewQualityPromotionPending = transfer.mac == null && transfer.source.englishCaptions == null
            return transfer.player.apply {
                volume = 1f
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
                addListener(playerListener)
                addAnalyticsListener(analyticsListener)
                prepareGlue(this)
                playWhenReady = true
            }
        }
        val selector = episodeSelector(requireContext(), allowNativeUhd())
        bufferControl = PreviewHandoffLoadControl.create(previewing = false)
        trackSelector = selector
        return tvPlayerBuilder(requireContext())
            .setLoadControl(bufferControl)
            .setTrackSelector(selector)
            .setSeekBackIncrementMs(SEEK_INCREMENT_MS)
            .setSeekForwardIncrementMs(SEEK_INCREMENT_MS)
            .build()
            .apply {
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
                addListener(playerListener)
                addAnalyticsListener(analyticsListener)
                prepareGlue(this)
                playWhenReady = true
            }
    }

    private fun prepareGlue(localPlayer: ExoPlayer) {
        ProgressTransportControlGlue(
            context = requireContext(),
            activity = requireActivity(),
            impl = LeanbackPlayerAdapter(
                requireContext(),
                localPlayer,
                PLAYER_UPDATE_INTERVAL_MILLIS
            ),
            onPlayPauseAction = { action ->
                if (
                    action.index == PlayPauseAction.INDEX_PLAY &&
                    viewModel.videoUrl.value is Resource.Error
                ) {
                    failedPlaylistIndexes.clear()
                    viewModel.retryLoadEpisode()
                    true
                } else {
                    false
                }
            },
            updateProgress = progress@{
                if (player !== localPlayer) return@progress
                snapshotPlaybackPosition()
                if (!localPlayer.isPlaying && commentsEnabled) overlay?.invalidate()
                renderSkipSegment(localPlayer.currentPosition.coerceAtLeast(0L))
            },
            chooseEpisode = { openMenu("episode") },
            movieSubtitles = englishMovie,
            openComments = { openMenu("comments") },
            openSubtitles = if (englishSubtitles != null) ({ openMenu("subtitles") }) else null,
            playPreviousEpisode = viewModel::playPreviousEpisodeIfExists,
            playNextEpisode = ::advanceToNextEpisode,
            hasPreviousEpisode = viewModel::hasPreviousEpisode,
            hasNextEpisode = viewModel::hasNextEpisode,
            open4kModePicker = { openMenu("quality") },
            openSpeedPicker = { openMenu("speed") },
            previewSeek = { position, exact ->
                localPlayer.previewProgressFrame(position, exact, macTicket?.route?.takeIf { macActive })
            },
            confirmSeek = { position ->
                val route = macTicket?.route?.takeIf { macActive }
                localPlayer.finishProgressPreview(position, route, appliedMacConfig)
            }
        ).apply {
            title = ""
            subtitle = ""
            isSeekEnabled = true
            isControlsOverlayAutoHideEnabled = true
            host = VideoSupportFragmentGlueHost(this@AnimePlayerFragment)
            update4kAction(current4kMode)
            glue = this
        }
    }

    private fun snapshotPlaybackPosition() {
        player?.let {
            viewModel.onPlayPositionChange(
                glue?.seekOriginMs ?: it.currentPosition.coerceAtLeast(0L),
                it.contentDuration.coerceAtLeast(0L)
            )
        }
    }

    private fun destroyPlayer() {
        val parked = heldMacSource != null
        heldMacRelease?.cancel()
        heldMacRelease = null
        heldMacSource = null
        macOpening?.cancel()
        macOpening = null
        macPreviewSource = null
        previewMac?.release()
        previewMac = null
        val returning = macTicket?.takeIf { !parked && macConnected && !macSuppressed && !macDisconnectedByUser }
        val owner = macOwner
        sourceRefresh?.cancel()
        sourceRefresh = null
        cancelSilentRecovery()
        episodeHasRenderedFirstFrame = false
        flushAndHideQuickSeek()
        pendingWakeDirectionKey = null
        releaseNextBuffer()
        openingWarmSource = false
        nextAttempted = false
        clearMac()
        macSearch?.cancel()
        macSearch = null
        macEpisode = null
        cancelModeChange()
        closeStreamer()
        srCheck?.cancel()
        srCheck = null
        announceSr = false
        applyCenterKeyAction(centerKeyController.cancel())
        // Detach the host before releasing its decoder. Otherwise Leanback can
        // restart the old progress timer alongside the next player's callbacks.
        glue?.host = null
        player?.let {
            it.srRoute()?.fallback = null
            it.removeListener(playerListener)
            it.removeAnalyticsListener(analyticsListener)
            it.pause()
            it.release()
        }
        player = null
        if (returning != null && owner != null && context != null)
            MacStandby.recycle(requireContext(), pairing, owner, returning)
        if (scrubbing) resetSeekChrome()
        scrubbing = false
        adoptedPreviewHandoffId = null
        previewQualityPromotionPending = false
        trackSelector = null
        glue = null
        current4kMode = Tv4kMode.OFF
        appliedPlan = Tv4kMode.OFF.effectPlan
        drops.reset()
    }

    override fun showControlsOverlay(runAnimation: Boolean) {
        // Leanback also asks to show the transport when buffering or regaining focus.
        if (!quietPreviewEntry && menu != "quality") super.showControlsOverlay(runAnimation)
    }

    private fun openMenu(name: String) {
        if (menu != null) return
        pendingQualityBack = false
        flushAndHideQuickSeek()
        glue?.resetProgressSeek()
        applyCenterKeyAction(centerKeyController.cancel())
        cancelControlsAutoHide()
        // A menu shortcut and a pointer click need not focus the clicked chip.
        val dock = if (name == "speed") LeanbackR.id.controls_dock else LeanbackR.id.secondary_controls_dock
        val bar = view?.findViewById<ViewGroup>(dock)
            ?.findViewById<ViewGroup>(LeanbackR.id.control_bar)
        val slot = if (name == "speed") {
            (bar?.childCount ?: 0) - 1
        } else {
            glue?.secondaryActionSlot(name)?.takeIf { it >= 0 } ?: when (name) {
                "episode" -> 0
                "comments" -> 1
                else -> (bar?.childCount ?: 0) - 1
            }
        }
        menuTrigger = bar?.getChildAt(slot) ?: activity?.currentFocus
        cancelAutoNextForRemoteInteraction()
        if (areSkipActionsShown()) hideSkipUi(allowPlayerControlsRestore = false)
        glue?.host?.hideControlsOverlay(true)
        hidePlayerHeaderNow()
        menu = name
    }

    private fun playerText(text: String) =
        ChineseText.convert(text, TvLanguagePreferences.get(requireContext()).language.value)

    private fun clearComments() {
        commentJob?.cancel()
        commentJob = null
        episodeCommentsEmpty = false
        translationNotice = null
        creditedSource = null
        overlay?.submit(emptyList())
        commentCredit?.visibility = View.GONE
    }

    private fun loadComments(notify: Boolean = false) {
        clearComments()
        if (!commentsEnabled || !viewModel.allowComments) return
        val index = viewModel.playIndex
        val line = viewModel.currentPlaylistIndex()
        val language = TvLanguagePreferences.get(requireContext()).language.value
        val episode = if (language == TvLanguage.English && Build.VERSION.SDK_INT >= 23)
            viewModel.commentEpisode(index) else null
        if (episode != null) overlay?.beginCommentEpisode(episode)
        commentJob = viewLifecycleOwner.lifecycleScope.launch {
            com.jing.sakura.TvSession.awaitActive()
            fun current() = isActive && isAdded && index == viewModel.playIndex &&
                line == viewModel.currentPlaylistIndex() && commentsEnabled && viewModel.allowComments
            if (!current()) return@launch
            var primaryDone = false
            var primary: List<Cue>? = null
            var translationsDone = episode == null
            var hasTranslations = false
            fun checkEmpty() {
                if (!current() || !primaryDone || !translationsDone || hasTranslations || !primary.isNullOrEmpty()) return
                episodeCommentsEmpty = primary != null
                if (notify && translationNotice == null) requireContext().showShortToast(
                    if (primary == null) "彈幕暫時無法載入" else "本集暫無彈幕")
            }
            fun translationStatus(value: CommentTranslationStatus) {
                if (!current()) return
                val downloading = translationNotice == CommentTranslationStatus.Downloading.notice
                translationNotice = value.notice
                if (value.notice != null && menu != "comments" &&
                    (notify || downloading || value == CommentTranslationStatus.Downloading)) {
                    requireContext().showShortToast(value.notice)
                }
            }
            // Native English comments render independently of the optional model and its network request.
            if (episode != null) launch translate@{
                try {
                    val rows = viewModel.translationCandidates(episode)
                    if (!current()) return@translate
                    if (rows == null) translationStatus(CommentTranslationStatus.Failed)
                    else if (rows.isNotEmpty()) translatedComments.stream(rows,
                        position = {
                            withContext(Dispatchers.Main.immediate) {
                                com.jing.sakura.TvSession.awaitActive()
                                if (!current()) throw CancellationException("Episode changed")
                                player?.currentPosition ?: 0L
                            }
                        },
                        publish = { batch ->
                            withContext(Dispatchers.Main.immediate) {
                                if (!current()) throw CancellationException("Episode changed")
                                hasTranslations = true
                                overlay?.append(batch)
                                overlay?.setPlaying(player?.isPlaying == true)
                            }
                        },
                        status = { withContext(Dispatchers.Main.immediate) { translationStatus(it) } }
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    translationStatus(CommentTranslationStatus.Failed)
                } catch (_: LinkageError) {
                    translationStatus(CommentTranslationStatus.Failed)
                } finally {
                    translationsDone = true
                    checkEmpty()
                }
            }
            primary = try { viewModel.comments(index, language) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
            if (!current()) return@launch
            primaryDone = true
            creditedSource = primary?.firstNotNullOfOrNull { it.source }
            commentCredit?.text = creditedSource?.label
            commentCredit?.visibility = if (creditedSource == CommentSource.Taizen) View.VISIBLE else View.GONE
            if (episode == null) overlay?.submit(primary.orEmpty()) else overlay?.append(primary.orEmpty())
            overlay?.setPlaying(player?.isPlaying == true)
            checkEmpty()
        }
    }

    private fun planFor(local: ExoPlayer, mode: Tv4kMode): Tv4kEffectPlan {
        // Use the decoder format, not post-effect VideoSize, to avoid an upscale/bypass loop.
        val input = local.videoFormat
        if (SrSupport.streamer || mode == Tv4kMode.QUALITY && local.srRoute() != null)
            return Tv4kMode.OFF.effectPlan
        return mode.planFor(input?.width ?: 0, input?.height ?: 0, TvOptions.constrained,
            input != null && SrSupport.passthroughOnly(input))
    }

    private fun cancelModeChange() {
        modeChange?.cancel()
        modeChange = null
        pending4kMode = null
    }

    // A manual selection of Balanced must cancel a pending Quality retry, even if
    // the player stepped down while the remote input was being debounced.
    private fun alreadySelected(mode: Tv4kMode): Boolean =
        mode == current4kMode && (mode != Tv4kMode.BALANCED || Build.VERSION.SDK_INT < 34 ||
            streamer?.requestedMode != Tv4kMode.QUALITY)

    private fun savedLocalMode(): Tv4kMode {
        val name = MacPairingStore.store(requireContext()).getString("local_4k_preference", null)
        return Tv4kMode.entries.firstOrNull { it.name == name } ?: Tv4kMode.OFF
    }

    private fun restoreLocalPreference() {
        val mode = restoreLocalMode
        restoreLocalMode = Tv4kMode.OFF
        if (mode.isEnabled && !macConnected && !pairing.busy && !current4kMode.isEnabled &&
            pending4kMode == null && player?.playbackParameters?.speed == 1f &&
            (macDisconnectedByUser || MacPairingStore.prefersLocal(requireContext()) ||
                pairing.bound(requireContext()) == null)) {
            apply4kMode(mode, announce = false)
        }
    }

    private fun request4kMode(mode: Tv4kMode) {
        MacPairingStore.setLocalPreference(requireContext(), true)
        MacPairingStore.store(requireContext()).edit().putString("local_4k_preference", mode.name).apply()
        restoreLocalMode = Tv4kMode.OFF
        macSuppressed = true
        pairing.cancel()
        if (macActive) restoreLocal()
        cancelModeChange()
        if (alreadySelected(mode)) return
        pending4kMode = mode
        modeChange = viewLifecycleOwner.lifecycleScope.launch {
            // If returning from Mac 4K or still loading an episode, wait briefly for the local video
            // track format to settle instead of rejecting 4K prematurely while buffering.
            if (mode.isEnabled) {
                val deadline = SystemClock.uptimeMillis() + 6_000L
                while (SystemClock.uptimeMillis() < deadline) {
                    val p = player ?: break
                    val state = p.playbackState
                    if (p.videoFormat != null || state == Player.STATE_IDLE || state == Player.STATE_ENDED) break
                    kotlinx.coroutines.delay(120)
                }
            }
            modeChange = null
            pending4kMode = null
            if (!alreadySelected(mode)) apply4kMode(mode)
        }
    }

    private fun closeStreamer() {
        if (Build.VERSION.SDK_INT >= 34) streamer?.close()
        streamer = null
    }

    @androidx.annotation.RequiresApi(34)
    private fun applyStreamerMode(local: ExoPlayer, mode: Tv4kMode, announce: Boolean): Tv4kMode {
        if (streamer != null && current4kMode == mode && (!announce || alreadySelected(mode))) return mode
        closeStreamer()
        drops.reset()
        fun select(actual: Tv4kMode) {
            current4kMode = actual
            glue?.update4kAction(actual)
        }
        fun toast(message: String) = requireContext().showShortToast(playerText(message))

        // The direct decoder and the GL worker share the same SurfaceView. Do not
        // install Media3 effects or reselect the audio/video tracks on a mode switch.
        if (mode.streamerFilter == 0) {
            select(mode)
            if (announce) toast(getString(R.string.player_4k_mode_applied, getString(mode.labelRes)))
            return mode
        }
        val video = local.videoFormat
        val uhd = supports4kOutput()
        val holder = surfaceView?.holder
        if (!uhd || holder == null || video == null || !SrSupport.streamerVideo(video) ||
            local.audioFormat?.let { !SrSupport.clear(it) } == true ||
            local.playbackParameters.speed != 1f || local.isTunnelingEnabled || !SrSupport.resourcesAvailable(requireContext())) {
            Log.i("AniLuma4K", "streamer gate rejected: uhd=$uhd holder=${holder != null} " +
                "video=${video?.sampleMimeType} ${video?.width}x${video?.height}@${video?.frameRate} " +
                "color=${video?.colorInfo} init=${video?.initializationData?.size} " +
                "videoOk=${video != null && SrSupport.streamerVideo(video)} " +
                "audioClear=${local.audioFormat?.let { SrSupport.clear(it) }} " +
                "speed=${local.playbackParameters.speed} tunnel=${local.isTunnelingEnabled} " +
                "res=${SrSupport.resourcesAvailable(requireContext())}")
            select(Tv4kMode.OFF)
            if (announce) toast(getString(if (uhd) R.string.player_sr_unavailable
                else R.string.player_fast_4k_requires_4k_output))
            return Tv4kMode.OFF
        }
        // Keep the enhancement icon off until a 4K frame has been submitted and
        // the decoded timestamps confirm a supported frame rate.
        current4kMode = mode
        glue?.update4kAction(Tv4kMode.OFF)
        val playback = StreamerPlayback(local, holder, mode) { actual ->
            if (player !== local || streamer == null) return@StreamerPlayback
            val previous = current4kMode
            if (actual == Tv4kMode.OFF) closeStreamer()
            select(actual)
            // The slider already shows the applied level. A concurrent system toast forces
            // the animated overlay back through GPU composition during the mode change.
            if (actual != Tv4kMode.OFF && menu == "quality") return@StreamerPlayback
            when {
                actual == Tv4kMode.OFF -> toast(getString(R.string.player_sr_fallback))
                actual == Tv4kMode.QUALITY && previous == Tv4kMode.BALANCED ->
                    toast(getString(R.string.player_4k_mode_applied, getString(actual.labelRes)))
                actual != previous -> toast(getString(R.string.player_4k_mode_downgraded, getString(actual.labelRes)))
                announce -> toast(getString(R.string.player_sr_ready))
            }
        }
        streamer = playback
        try {
            playback.start()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not start the UHD output", error)
            closeStreamer()
            select(Tv4kMode.OFF)
            if (announce) toast(getString(R.string.player_sr_unavailable))
        }
        return current4kMode
    }

    private fun apply4kMode(mode: Tv4kMode, announce: Boolean = true): Tv4kMode {
        val localPlayer = player ?: return current4kMode
        if (Build.VERSION.SDK_INT >= 34 && SrSupport.streamer)
            return applyStreamerMode(localPlayer, mode, announce)
        val supports4kOutput = supports4kOutput()
        val route = localPlayer.srRoute()
        val input = localPlayer.videoFormat
        val trySr = route != null && mode == Tv4kMode.QUALITY && supports4kOutput
        val useSr = trySr && input != null && route?.canStart(input) == true &&
            SrSupport.audio(localPlayer.audioFormat) && localPlayer.playbackParameters.speed == 1f &&
            SrSupport.resourcesAvailable(requireContext())
        val effectiveMode = when {
            trySr && !useSr -> Tv4kMode.OFF
            useSr -> Tv4kMode.QUALITY
            else -> Tv4kRuntimePolicy.effectiveMode(mode, supports4kOutput, isLowRamDevice())
        }
        if (mode.isEnabled && !supports4kOutput) {
            requireContext().showShortToast(getString(R.string.player_fast_4k_requires_4k_output))
        }
        return runCatching {
            val previousMode = current4kMode
            val plan = planFor(localPlayer, effectiveMode)
            if (appliedPlan != plan) {
                val effects: List<Effect> = when (plan.strategy) {
                    Tv4kEffectStrategy.NONE -> emptyList()
                    Tv4kEffectStrategy.MATRIX, Tv4kEffectStrategy.LINES -> buildList {
                        if (plan.strategy == Tv4kEffectStrategy.LINES) add(AnimeLineEffect)
                        add(Presentation.createForWidthAndHeight(plan.targetWidth, plan.targetHeight,
                            Presentation.LAYOUT_SCALE_TO_FIT))
                    }
                    Tv4kEffectStrategy.LANCZOS -> listOf(
                        LanczosResample.scaleToFit(plan.targetWidth, plan.targetHeight)
                    )
                }
                localPlayer.setVideoEffects(effects)
                appliedPlan = plan
            }
            current4kMode = effectiveMode
            syncVideoOutput()
            drops.reset()
            val switchPath = (route?.requested == true) != useSr
            if (switchPath || previousMode.trackConstraint != effectiveMode.trackConstraint) {
                srCheck?.cancel()
                announceSr = false
                route?.fallback = if (!useSr) null else Runnable {
                    if (player === localPlayer) {
                        apply4kMode(Tv4kMode.OFF, announce = false)
                        requireContext().showShortToast(playerText(getString(R.string.player_sr_fallback)))
                    }
                }
                applyTrackConstraint(effectiveMode.trackConstraint, useSr)
                if (useSr && route != null) {
                    announceSr = announce
                    // Some HLS/audio combinations do not support an audio-synced hardware layer.
                    srCheck = viewLifecycleOwner.lifecycleScope.launch {
                        kotlinx.coroutines.delay(10_000)
                        if (player === localPlayer && !route.selected) route.fallback?.run()
                    }
                }
            }
            glue?.update4kAction(effectiveMode)
            Log.i(
                TAG,
                "TV effect mode=$effectiveMode strategy=${plan.strategy} " +
                    "target=${plan.targetWidth}x${plan.targetHeight} bypass=${plan.bypass}"
            )
            if (announce && trySr) {
                if (!useSr) requireContext().showShortToast(playerText(getString(R.string.player_sr_unavailable)))
                else if (route?.running == true)
                    requireContext().showShortToast(playerText(getString(R.string.player_sr_ready)))
            } else if (announce && mode.isEnabled && effectiveMode != mode && supports4kOutput) {
                requireContext().showShortToast(
                    getString(
                        R.string.player_4k_mode_downgraded,
                        getString(effectiveMode.labelRes)
                    )
                )
            } else if (announce && effectiveMode == mode) {
                requireContext().showShortToast(
                    getString(R.string.player_4k_mode_applied, getString(effectiveMode.labelRes))
                )
            }
            effectiveMode
        }.getOrElse { error ->
            Log.w(TAG, "Unable to apply TV quality mode $mode", error)
            if (!appliedPlan.bypass) runCatching { localPlayer.setVideoEffects(emptyList()) }
            current4kMode = Tv4kMode.OFF
            syncVideoOutput()
            appliedPlan = Tv4kMode.OFF.effectPlan
            drops.reset()
            route?.fallback = null
            srCheck?.cancel()
            announceSr = false
            applyTrackConstraint(Tv4kMode.OFF.trackConstraint)
            glue?.update4kAction(Tv4kMode.OFF)
            requireContext().showShortToast(getString(R.string.player_fast_4k_unavailable))
            Tv4kMode.OFF
        }
    }

    private fun downgrade4kMode() {
        val fallback = current4kMode.fallback()
        if (!current4kMode.isEnabled) return
        val applied = apply4kMode(fallback, announce = false)
        requireContext().showShortToast(
            getString(R.string.player_4k_mode_downgraded, getString(applied.labelRes))
        )
    }

    private val videoOutput = TvVideoOutput()

    @Suppress("DEPRECATION")
    private fun outputPlan() = tvVideoOutput(requireContext(), requireActivity().windowManager.defaultDisplay)

    private fun supports4kOutput() = outputPlan().supported

    private fun syncVideoOutput(activeMac: MacAssistConfig? =
        previewMac?.config ?: appliedMacConfig.takeIf { macActive && !macSpeedBypass }) {
        if (!isAdded || view == null || streamer != null) return
        if (!requestsUhdOutput(current4kMode, activeMac)) {
            videoOutput.release()
            return
        }
        videoOutput.apply(requireActivity().window, surfaceView?.holder, outputPlan())
    }

    private fun isLowRamDevice(): Boolean =
        (requireContext().getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
            ?.isLowRamDevice == true

    // Keep the normal HD preference, but do not discard the only available track
    // when a native UHD or HDR source exceeds that preference.
    private fun allowNativeUhd() = supports4kOutput()

    private fun refreshEnglishSubtitleTracks(localPlayer: ExoPlayer, tracks: androidx.media3.common.Tracks) {
        val options = tracks.extractSubtitleOptions()
        availableSubtitleOptions = options
        if (subtitleSelectionLockedForEpisode) {
            if (activeSubtitleLanguage != SUBTITLE_OFF) {
                val active = activeSubtitleOption
                if (active != null && options.none { it.groupIndex == active.groupIndex && it.trackIndex == active.trackIndex }) {
                    val refreshed = selectBestSubtitleOption(options, activeSubtitleLanguage)
                    if (refreshed != null) applySubtitleSelection(localPlayer, refreshed, refreshed.language)
                }
            }
            return
        }
        val preferred = TvOptions.englishSubtitleLanguage
        if (preferred == SUBTITLE_OFF) {
            activeSubtitleOption = null
            activeSubtitleLanguage = SUBTITLE_OFF
            englishSubtitles?.apply { setCues(emptyList()); visibility = View.GONE }
            glue?.updateSubtitleAction(SUBTITLE_OFF)
            return
        }
        val best = selectBestSubtitleOption(options, preferred)
        if (best != null) {
            val current = activeSubtitleOption
            if (current == null || current.groupIndex != best.groupIndex || current.trackIndex != best.trackIndex) {
                applySubtitleSelection(localPlayer, best, best.language)
            }
        }
    }

    private fun applySubtitleSelection(
        localPlayer: ExoPlayer,
        option: PlayerSubtitleOption?,
        languageCode: String
    ) {
        activeSubtitleOption = option
        activeSubtitleLanguage = languageCode
        val builder = (trackSelector?.buildUponParameters() ?: localPlayer.trackSelectionParameters.buildUpon())
            .applySubtitleChoice(option, languageCode)
        val built = builder.build()
        trackSelector?.setParameters(built) ?: run { localPlayer.trackSelectionParameters = built }
        englishSubtitles?.apply {
            applyEnglishSubtitleStyle(languageCode)
            if (option == null && languageCode == SUBTITLE_OFF) {
                setCues(emptyList())
                visibility = View.GONE
            } else {
                visibility = View.VISIBLE
                showEnglishCues(localPlayer.currentCues.cues)
            }
        }
        glue?.updateSubtitleAction(languageCode)
    }

    // TrackSelector reselects adaptive streams in place. Seeking here also
    // resets the skip/next-episode state and can trigger a second decoder flush.
    private fun applyTrackConstraint(constraint: Tv4kTrackConstraint, tunnel: Boolean = false) {
        val selector = trackSelector ?: return
        selector.setParameters(
            selector.buildUponParameters().setTunnelingEnabled(tunnel).apply {
                // Upscaling changes the output, not the resolution requested from an English stream.
                if (englishSubtitles != null) applySubtitleChoice(activeSubtitleOption, activeSubtitleLanguage)
                else {
                    setMaxVideoSize(constraint.maxWidth, constraint.maxHeight)
                    setMaxVideoBitrate(constraint.maxBitrate)
                    setExceedVideoConstraintsIfNecessary(allowNativeUhd())
                }
            }
        )
    }

    private fun PlaybackException.isVideoEffectFailure(): Boolean =
        errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED

    private fun trackFallbackEpisode(label: String) {
        val selected = viewModel.playList.getOrNull(viewModel.playIndex)
        val key = selected?.let { EnglishStream.decode(it.episodeId) }?.let { "${it.showId}:${it.number}" }
            ?: PlaybackSourceFallbackPolicy.episodeKey(label)
        if (fallbackEpisodeLabel != key) {
            fallbackEpisodeLabel = key
            failedPlaylistIndexes.clear()
        }
    }

    private fun rejectInvalidEnglishSource(active: ExoPlayer): Boolean {
        val id = viewModel.videoUrl.value.getOrNull()?.episode?.episodeId ?: return false
        val error = com.jing.sakura.repo.EnglishEditions.playbackError(
            id, active.currentTracks.hasEnglishDialogue(), active.duration
        ) ?: return false
        rejectEnglishSource(active, error)
        return true
    }

    private fun rejectEnglishSource(
        active: ExoPlayer,
        message: String,
        positionMs: Long = active.currentPosition,
        playWhenReady: Boolean = active.playWhenReady
    ) {
        englishSubtitles?.visibility = View.GONE
        active.pause()
        active.stop()
        viewModel.rejectEnglishSource(positionMs, playWhenReady, message)
    }

    private fun showPlaybackFailure(message: String) {
        quietPreviewEntry = false
        (activity as? PlaybackActivity)?.clearPreviewSnapshot()
        trackFallbackEpisode(viewModel.currentEpisodeLabel())
        failedPlaylistIndexes += viewModel.currentPlaylistIndex()
        val fallback = viewModel.sourceFallbackCandidates(failedPlaylistIndexes).firstOrNull()
        if (fallback != null && switchSource(fallback, manual = false)) return
        playerHeaderEpisode?.text = playerText(getString(R.string.player_retry_hint))
        showPlayerHeader()
        glue?.host?.showControlsOverlay(true)
        requireContext().showLongToast(getString(R.string.player_load_error_template, message))
    }

    private fun switchSource(fallback: PlaybackSourceFallback, manual: Boolean): Boolean {
        val line = viewModel.anime.playlists.getOrNull(fallback.playlistIndex) ?: return false
        if (fallback.episodeIndex !in line.episodeList.indices) return false
        val currentEpisode = viewModel.playList.getOrNull(viewModel.playIndex)
        val sameEpisode = currentEpisode != null &&
            PlaybackSourceFallbackPolicy.matchingEpisode(line, currentEpisode) == fallback.episodeIndex
        if (!manual && !sameEpisode) return false
        val current = player
        val position = if (sameEpisode) current?.currentPosition?.coerceAtLeast(0L) ?: 0L else null
        val resumePlaying = !manual || !sameEpisode || current?.playWhenReady != false || current.playerError != null
        if (manual) failedPlaylistIndexes.clear()
        cancelSilentRecovery()
        lookupRetryCount = 0
        snapshotPlaybackPosition()
        current?.pause()
        clearSkipState()
        if (!viewModel.switchToSourceFallback(fallback, position, resumePlaying)) return false
        // The new line may have a different episode count at the same index.
        glue?.refreshEpisodeActions()
        progressBarManager.show()
        playerHeaderEpisode?.text = loadingLabel()
        showPlayerHeader()
        return true
    }

    override fun setPlaybackSeekUiClient(client: PlaybackSeekUi.Client?) {
        if (scrubbing) resetSeekChrome()
        scrubbing = false
        if (client == null) return super.setPlaybackSeekUiClient(null)
        super.setPlaybackSeekUiClient(object : PlaybackSeekUi.Client() {
            override fun isSeekEnabled() = client.isSeekEnabled
            override fun getPlaybackSeekDataProvider() = client.playbackSeekDataProvider
            override fun onSeekPositionChanged(pos: Long) {
                if (glue?.isSuppressingNativeSeekUpdate == true) return
                client.onSeekPositionChanged(pos)
            }

            override fun onSeekStarted() {
                scrubbing = true
                resumeAfterScrub = player?.playWhenReady == true
                cancelControlsAutoHide()
                client.onSeekStarted()
            }

            override fun onSeekFinished(cancelled: Boolean) {
                val handled = glue?.finishSmoothProgressSeek(cancelled) == true
                client.onSeekFinished(cancelled && !handled)
                if (handled) player?.playWhenReady = resumeAfterScrub
                scrubbing = false
                animateSeekChrome(hide = false)
                scheduleControlsAutoHide()
            }
        })
    }

    fun handlePlaybackKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) quietPreviewEntry = false
        if (menu == "quality") {
            // The Streamer draws the panel in the player window. Never let Leanback
            // turn an unhandled panel key into a seek, a wake-up or an activity exit.
            if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    val back = qualityBack
                    if (back != null) back() else pendingQualityBack = true
                }
                return true
            }
            if (event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER ||
                isCenterKey(event.keyCode) || event.keyCode == KeyEvent.KEYCODE_MENU ||
                event.keyCode == KeyEvent.KEYCODE_TAB || event.keyCode == KeyEvent.KEYCODE_SPACE) {
                val panel = activity?.findViewById<ComposeView>(R.id.player_menu)
                if (panel != null && panel.hasFocus()) panel.dispatchKeyEvent(event)
                return true
            }
            return false
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            centerKeyController.onBackKey(event.action == KeyEvent.ACTION_DOWN, event.repeatCount)?.let {
                applyCenterKeyAction(it)
                return true
            }
        }
        if (menu != null) return false
        // Leanback temporarily removes both button rows during a seek. The progress
        // bar must finish/cancel it before Back or a skip prompt can take the key.
        val bar = playbackProgress
        if (scrubbing && bar != null && menu == null && !seasonFinaleVisible) {
            val down = event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
            if (event.keyCode == KeyEvent.KEYCODE_BACK || isCenterKey(event.keyCode) || down) {
                if (event.action == KeyEvent.ACTION_DOWN) glue?.freezeProgressSeek()
                bar.dispatchKeyEvent(if (event.keyCode == KeyEvent.KEYCODE_BACK) event
                    else KeyEvent(event.action, KeyEvent.KEYCODE_DPAD_CENTER))
                if (down && event.action == KeyEvent.ACTION_UP && !scrubbing) {
                    bar.post { bar.focusSearch(View.FOCUS_DOWN)?.requestFocus() }
                }
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) return true
        }
        if (seasonFinaleVisible) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) activity?.finish()
                return true
            }
            // Everything else belongs to the sheet's own focus targets.
            return false
        }
        if (pendingWakeDirectionKey != null) {
            if (event.keyCode == pendingWakeDirectionKey) {
                if (event.action == KeyEvent.ACTION_UP) pendingWakeDirectionKey = null
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN) pendingWakeDirectionKey = null
        }
        if (isCenterKey(event.keyCode) && centerKeyController.hasPendingPress) return handleCenterKey(event)

        val primaryFocused = skipSegmentButton?.hasFocus() == true
        val continueFocused = continueOutroButton?.hasFocus() == true
        val controlsVisible = areTransportControlsVisible()
        val isLeftRight = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        val isUpDown = event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN

        // When player UI is hidden (and no skip prompt owns focus), Left/Right silently seeks ±5s
        // without waking controls or the header; rapid taps accumulate cleanly.
        if (!controlsVisible && !scrubbing && !primaryFocused && !continueFocused && isLeftRight) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                cancelAutoNextForRemoteInteraction()
            }
            if (event.action == KeyEvent.ACTION_DOWN && !centerKeyController.isLocked) {
                view?.removeCallbacks(centerLongPressRunnable)
                applyCenterKeyAction(centerKeyController.cancel())
            }
            handleSilentQuickSeekKey(event)
            return true
        }

        if (handleTransientSkipPromptKey(event)) return true

        if (!controlsVisible && !scrubbing && !primaryFocused && !continueFocused && isUpDown) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                if (!centerKeyController.isLocked) cancelCenterKeyHold()
                pendingWakeDirectionKey = event.keyCode
                wakePlayerControls()
            }
            return true
        }

        updateControlsAutoHideFor(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            cancelAutoNextForRemoteInteraction()
            // Moving between Next and Continue only cancels the countdown. Down opens the controls.
            val choosingOutro = (primaryFocused || continueFocused) && activePlaybackSkip?.advancesEpisode == true
            if ((!choosingOutro || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) &&
                !scrubbing && !(isLeftRight && bar?.hasFocus() == true) &&
                !isCenterKey(event.keyCode) && event.keyCode != KeyEvent.KEYCODE_BACK) showPlayerHeader()
        }

        if (handleSkipFocusDirection(event, primaryFocused, continueFocused)) return true
        if (primaryFocused || continueFocused) {
            return handleSkipActionKey(event, continueFocused)
        }

        val wasScrubbing = scrubbing
        if (glue?.prepareProgressSeekKeyEvent(
                event, bar as? androidx.leanback.widget.SeekBar, scrubbing, controlsVisible
            ) == true
        ) {
            // Leanback hides its button children synchronously after onSeekStarted.
            // Restore them before drawing this frame and move just their shared row.
            if (!wasScrubbing && scrubbing) {
                if (!centerKeyController.isLocked) cancelCenterKeyHold()
                animateSeekChrome(hide = true)
            }
            flushAndHideQuickSeek()
            return true
        }

        if (isCenterKey(event.keyCode)) {
            // Defer the focused action until release, so a hold never clicks it as well.
            val chip = activity?.currentFocus as? ControlChip
            pendingCenterAction = when (PlaybackCenterKeyRoutingPolicy.route(
                controlsOverlayVisible = areTransportControlsVisible(), actionFocused = chip != null
            )) {
                CenterKeyRoute.GLOBAL_PLAYBACK -> null
                CenterKeyRoute.FOCUSED_CONTROL -> chip
            }
            return handleCenterKey(event)
        }

        if (event.action == KeyEvent.ACTION_DOWN && !centerKeyController.isLocked) {
            view?.removeCallbacks(centerLongPressRunnable)
            applyCenterKeyAction(centerKeyController.cancel())
        }
        return glue?.onKey(view, event.keyCode, event) == true
    }

    private fun handleTransientSkipPromptKey(event: KeyEvent): Boolean {
        val keyKind = when {
            isCenterKey(event.keyCode) -> PlaybackSkipPromptKeyKind.CONFIRM
            event.keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> {
                PlaybackSkipPromptKeyKind.DIRECTION
            }
            else -> return false
        }
        val action = when (event.action) {
            KeyEvent.ACTION_DOWN -> skipPromptKeyController.onKeyDown(
                keyId = event.keyCode,
                keyKind = keyKind,
                promptState = skipUiState.promptState(keyKind),
                playerControlsVisible = areTransportControlsVisible() &&
                    !(event.keyCode == KeyEvent.KEYCODE_DPAD_UP && playbackProgress?.hasFocus() == true),
                repeatCount = event.repeatCount,
                speedLocked = centerKeyController.isLocked
            )
            KeyEvent.ACTION_UP -> skipPromptKeyController.onKeyUp(event.keyCode)
            else -> PlaybackSkipPromptKeyAction.PASS_THROUGH
        }
        return when (action) {
            PlaybackSkipPromptKeyAction.PASS_THROUGH -> false
            PlaybackSkipPromptKeyAction.CONSUME -> true
            PlaybackSkipPromptKeyAction.REVEAL_PROMPT -> {
                wakePlayerControls()
                true
            }
            PlaybackSkipPromptKeyAction.ACTIVATE_SKIP -> {
                activateSkipSegment()
                true
            }
        }
    }

    private fun handleSkipActionKey(
        event: KeyEvent,
        continueFocused: Boolean
    ): Boolean = when (event.keyCode) {
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER -> {
            if (event.action == KeyEvent.ACTION_UP) {
                if (continueFocused) continueOutroButton?.performClick()
                else activateSkipSegment()
            }
            true
        }
        KeyEvent.KEYCODE_BACK -> {
            if (event.action == KeyEvent.ACTION_UP) restoreTransportFocus()
            true
        }
        else -> glue?.onKey(view, event.keyCode, event) == true
    }

    private fun handleCenterKey(event: KeyEvent): Boolean {
        val now = SystemClock.uptimeMillis()
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                applyCenterKeyAction(centerKeyController.onKeyDown(now, event.repeatCount))
                view?.removeCallbacks(centerLongPressRunnable)
                view?.post(centerLongPressRunnable)
            }
            KeyEvent.ACTION_UP -> {
                applyCenterKeyAction(if (event.isCanceled) centerKeyController.cancel()
                    else centerKeyController.onKeyUp(now))
                pendingCenterAction = null
                view?.removeCallbacks(centerLongPressRunnable)
                if (centerKeyController.isActive && !centerKeyController.isLocked) view?.post(centerLongPressRunnable)
            }
        }
        return true
    }

    private fun applyCenterKeyAction(action: CenterKeyAction) {
        val localPlayer = player ?: return
        when (action) {
            CenterKeyAction.NONE -> Unit
            CenterKeyAction.SHORT_PRESS -> {
                if (!areTransportControlsVisible() && skipUiState.promptState() == PlaybackSkipPromptState.HIDDEN) {
                    wakePlayerControls()
                    return
                }
                flushAndHideQuickSeek()
                scheduleControlsAutoHide()
                val chip = pendingCenterAction
                if (chip != null) {
                    if (chip.isAttachedToWindow && chip.hasFocus()) chip.performClick()
                    return
                }
                if (localPlayer.isPlaying) localPlayer.pause() else localPlayer.play()
                glue?.host?.showControlsOverlay(true)
                scheduleControlsAutoHide()
                showPlayerHeader()
            }
            CenterKeyAction.START_BOOST -> {
                flushAndHideQuickSeek()
                pendingCenterAction = null
                speedBeforeBoost = localPlayer.playbackParameters.speed
                wasPlayingBeforeBoost = localPlayer.isPlaying
                if (!wasPlayingBeforeBoost) localPlayer.play()
                localPlayer.setPlaybackSpeed(TEMPORARY_BOOST_SPEED)
                hidePlayerChromeForBoost()
                speedBoostIndicator?.showBoost(playbackProgress)
                updateBoostProgress(localPlayer, SystemClock.uptimeMillis())
            }
            CenterKeyAction.LOCK_BOOST -> {
                speedBoostIndicator?.lockBoost()
            }
            CenterKeyAction.STOP_BOOST -> {
                localPlayer.setPlaybackSpeed(speedBeforeBoost.coerceAtLeast(0.1f))
                if (!wasPlayingBeforeBoost) localPlayer.pause()
                speedBoostIndicator?.hideBoost()
                view?.removeCallbacks(centerLongPressRunnable)
            }
        }
    }

    private fun deferMacSeek() = macActive || (macReconnect.pending && !macSuppressed)

    private fun handleSilentQuickSeekKey(event: KeyEvent) {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return
        }
        val localPlayer = player ?: return
        val duration = localPlayer.contentDuration.takeIf { it > 0L }
            ?: localPlayer.duration.takeIf { it > 0L }
            ?: return
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                val step = quickSeekController.onKeyDown(
                    direction = direction,
                    repeatCount = event.repeatCount,
                    currentPositionMs = localPlayer.currentPosition.coerceAtLeast(0L),
                    durationMs = duration,
                    nowMs = SystemClock.uptimeMillis(),
                    coalesceFirst = deferMacSeek()
                ) ?: return
                quickSeekOverlay?.showStep(step.direction, step.displayedDeltaSec)
                view?.removeCallbacks(quickSeekCommitRunnable)
                if (step.commitImmediately) {
                    commitQuickSeekPosition(step.targetPositionMs)
                } else {
                    step.debounceCommitDelayMs?.let { delayMs ->
                        view?.postDelayed(quickSeekCommitRunnable, delayMs)
                    }
                }
            }
            KeyEvent.ACTION_UP -> {
                val flushTarget = quickSeekController.onKeyUp(direction) ?: return
                view?.removeCallbacks(quickSeekCommitRunnable)
                commitQuickSeekPosition(flushTarget)
            }
        }
    }

    private fun commitQuickSeekPosition(targetMs: Long) {
        val localPlayer = player ?: return
        val duration = localPlayer.contentDuration.takeIf { it > 0L }
            ?: localPlayer.duration.takeIf { it > 0L }
            ?: 0L
        val clamped = if (duration > 0L) targetMs.coerceIn(0L, duration) else targetMs.coerceAtLeast(0L)
        localPlayer.seekTo(clamped)
        glue?.syncQuickSeekPosition(clamped)
        if (duration > 0L) viewModel.onPlayPositionChange(clamped, duration)
    }

    private fun resetQuickSeekWithoutCommit() {
        view?.removeCallbacks(quickSeekCommitRunnable)
        quickSeekController.reset()
        quickSeekOverlay?.hideNow()
    }

    private fun flushAndHideQuickSeek() {
        view?.removeCallbacks(quickSeekCommitRunnable)
        quickSeekController.consumePendingCommit()?.let(::commitQuickSeekPosition)
        quickSeekController.reset()
        quickSeekOverlay?.hideNow()
    }

    private fun focusPlaybackProgress() {
        if (playbackProgress == null) bindPlaybackFocusTargets()
        val bar = playbackProgress ?: return
        val request = Runnable {
            if (!areTransportControlsVisible() || menu != null || seasonFinaleVisible || scrubbing ||
                skipSegmentActions?.hasFocus() == true) return@Runnable
            if (bar.isAttachedToWindow && bar.isFocusable) bar.requestFocus()
        }
        if (bar.isAttachedToWindow && bar.isFocusable) bar.requestFocus()
        bar.post(request)
    }

    private fun updateBoostProgress(current: ExoPlayer, now: Long) {
        speedBoostIndicator?.updateCharge(
            centerKeyController.charge(now), current.currentPosition,
            current.contentDuration.takeIf { it > 0L } ?: current.duration
        )
    }

    private fun hidePlayerChromeForBoost() {
        cancelControlsAutoHide()
        if (areSkipActionsShown()) hideSkipUi(allowPlayerControlsRestore = false)
        glue?.host?.hideControlsOverlay(false)
        hidePlayerHeaderNow()
    }

    private fun hidePlayerHeaderNow() {
        playerHeader?.removeCallbacks(hideHeaderRunnable)
        playerHeader?.let { chrome ->
            chrome.animate().cancel()
            chrome.alpha = 0f
            chrome.visibility = View.GONE
        }
    }

    private fun animateSeekChrome(hide: Boolean) {
        val row = view?.findViewById<ViewGroup>(R.id.transport_actions) ?: return
        if (hide) {
            row.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            for (id in intArrayOf(LeanbackR.id.controls_dock, LeanbackR.id.secondary_controls_dock)) {
                row.findViewById<ViewGroup>(id)?.getChildAt(0)?.visibility = View.VISIBLE
            }
        } else {
            row.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        }
        val duration = if (TvOptions.simpleMotion) 0L else if (hide) 190L else 240L
        val easing = if (hide) AccelerateInterpolator() else EmphasizedDecelerateInterpolator
        fun slide(part: View, offset: Float) {
            part.animate().cancel()
            if (!hide && part.visibility != View.VISIBLE) {
                part.translationY = offset
                part.alpha = 0f
                part.visibility = View.VISIBLE
            }
            part.animate().translationY(if (hide) offset else 0f)
                .alpha(if (hide) 0f else 1f)
                .setInterpolator(easing).setDuration(duration).start()
        }
        val density = resources.displayMetrics.density
        slide(row, row.height + 32f * density)
        playerHeader?.let { header ->
            header.removeCallbacks(hideHeaderRunnable)
            slide(header, -header.height - 36f * density)
            if (!hide) header.postDelayed(hideHeaderRunnable, PLAYER_HEADER_VISIBLE_MS)
        }
    }

    private fun resetSeekChrome() {
        view?.findViewById<ViewGroup>(R.id.transport_actions)?.apply {
            animate().cancel()
            translationY = 0f
            alpha = 1f
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        }
        hidePlayerHeaderNow()
    }

    private fun showPlayerHeader() {
        if (quietPreviewEntry || scrubbing || menu == "quality") return
        val header = playerHeader ?: return
        header.removeCallbacks(hideHeaderRunnable)
        header.let { chrome ->
            chrome.animate().cancel()
            if (chrome.visibility != View.VISIBLE) {
                chrome.translationY = -7f * resources.displayMetrics.density
                chrome.alpha = 0f
                chrome.visibility = View.VISIBLE
            }
            chrome.animate().translationY(0f)
                .alpha(1f)
                .setDuration(if (TvOptions.simpleMotion) 0L else HEADER_FADE_IN_MS)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
        header.postDelayed(hideHeaderRunnable, PLAYER_HEADER_VISIBLE_MS)
    }

    private fun bindPlaybackFocusTargets() {
        val root = view ?: return
        val dock = root.findViewById<ViewGroup>(LeanbackR.id.controls_dock)
        primaryControlsDock = dock
        playbackProgress = root.findViewById(LeanbackR.id.playback_progress)
        val focusables = ArrayList<View>()
        dock?.addFocusables(focusables, View.FOCUS_FORWARD, View.FOCUSABLES_ALL)
        lastPrimaryControl = focusables.maxByOrNull { candidate ->
            val location = IntArray(2)
            candidate.getLocationOnScreen(location)
            location[0] + candidate.width
        }
        val finalControl = lastPrimaryControl
        if (finalControl != null) {
            focusBindAttempts = 0
        } else if (focusBindAttempts < MAX_FOCUS_BIND_ATTEMPTS) {
            focusBindAttempts += 1
            root.postDelayed(::bindPlaybackFocusTargets, FOCUS_BIND_RETRY_MS)
        }
    }

    private fun isTransportControlFocused(): Boolean {
        val focused = requireActivity().currentFocus ?: return false
        return focused === playbackProgress ||
            focused === primaryControlsDock ||
            isDescendantOf(focused, primaryControlsDock) ||
            isDescendantOf(focused, view?.findViewById(LeanbackR.id.secondary_controls_dock))
    }

    private fun handleSkipFocusDirection(
        event: KeyEvent,
        primaryFocused: Boolean,
        continueFocused: Boolean
    ): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> PlaybackSkipDirection.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> PlaybackSkipDirection.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> PlaybackSkipDirection.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> PlaybackSkipDirection.RIGHT
            else -> return false
        }
        val zone = when {
            primaryFocused -> PlaybackSkipFocusZone.PRIMARY_ACTION
            continueFocused -> PlaybackSkipFocusZone.SECONDARY_ACTION
            playbackProgress?.hasFocus() == true -> PlaybackSkipFocusZone.PROGRESS
            isTransportControlFocused() -> PlaybackSkipFocusZone.TRANSPORT
            else -> return false
        }
        val actionsVisible = areSkipActionsShown()
        if (zone == PlaybackSkipFocusZone.TRANSPORT && direction != PlaybackSkipDirection.UP) return false
        if (zone == PlaybackSkipFocusZone.PROGRESS &&
            (!actionsVisible || direction != PlaybackSkipDirection.UP)) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (
                PlaybackSkipFocusPolicy.action(
                    zone = zone,
                    direction = direction,
                    actionsVisible = actionsVisible,
                    secondaryVisible = continueOutroButton?.visibility == View.VISIBLE
                )
            ) {
                PlaybackSkipFocusAction.KEEP_CURRENT -> Unit
                PlaybackSkipFocusAction.ENTER_PRIMARY -> {
                    lastTransportFocus = requireActivity().currentFocus
                    skipFocusWasAutomatic = false
                    setSkipActionsFocusable(true)
                    skipSegmentButton?.requestFocus()
                }
                PlaybackSkipFocusAction.ENTER_SECONDARY -> continueOutroButton?.requestFocus()
                PlaybackSkipFocusAction.ENTER_PROGRESS -> {
                    // One press moves exactly one row, even if the skip chip has auto-focused.
                    pendingWakeDirectionKey = event.keyCode
                    releaseSkipFocus()
                    if (!areTransportControlsVisible()) glue?.host?.showControlsOverlay(true)
                    focusPlaybackProgress()
                    scheduleControlsAutoHide()
                }
                PlaybackSkipFocusAction.RETURN_TO_PRIMARY_CONTROLS -> {
                    restoreTransportFocus(preferPrimaryControls = true)
                }
            }
        }
        return true
    }

    private fun isDescendantOf(view: View, ancestor: ViewGroup?): Boolean {
        var parent: android.view.ViewParent? = view.parent
        while (parent is View) {
            if (parent === ancestor) return true
            parent = (parent as android.view.ViewParent).parent
        }
        return false
    }

    private fun isCenterKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun areTransportControlsVisible(): Boolean =
        glue?.host?.isControlsOverlayVisible == true

    private fun restoreTransportFocus(
        showControls: Boolean = true,
        preferPrimaryControls: Boolean = false
    ) {
        releaseSkipFocus()
        if (showControls) {
            glue?.host?.showControlsOverlay(true)
            scheduleControlsAutoHide()
        }
        view?.post {
            val root = view ?: return@post
            if (skipFocusWasAutomatic || menu != null || seasonFinaleVisible || handledEndedEpisodeIndex >= 0) return@post
            val primaryControl = lastPrimaryControl?.takeIf {
                it.isAttachedToWindow && it.isFocusable
            }
            val target = if (preferPrimaryControls) {
                primaryControl
            } else {
                lastTransportFocus?.takeIf { it.isAttachedToWindow && it.isFocusable }
                    ?: primaryControl
            }
            if (target?.requestFocus() != true) root.requestFocus()
        }
    }

    private fun releaseSkipFocus() {
        skipFocusWasAutomatic = false
        setSkipActionsFocusable(false)
        skipSegmentButton?.clearFocus()
        continueOutroButton?.clearFocus()
    }

    private fun setSkipActionsFocusable(enabled: Boolean) {
        skipSegmentButton?.isFocusable = enabled
        continueOutroButton?.isFocusable =
            enabled && continueOutroButton?.visibility == View.VISIBLE
    }

    private fun updateControlsAutoHideFor(event: KeyEvent) {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> cancelControlsAutoHide()
            KeyEvent.ACTION_UP -> scheduleControlsAutoHide()
        }
    }

    private fun scheduleControlsAutoHide() {
        if (scrubbing) return
        val root = view ?: return
        root.removeCallbacks(hideControlsRunnable)
        if (player?.isPlaying == true) {
            root.postDelayed(
                hideControlsRunnable,
                PlaybackControlsAutoHidePolicy.IDLE_TIMEOUT_MS
            )
        }
    }

    private fun cancelControlsAutoHide() {
        view?.removeCallbacks(hideControlsRunnable)
    }

    private fun cancelAutoNextForRemoteInteraction() {
        if (skipUiState.onRemoteInteraction()) {
            skipSegmentButton?.cancelCountdown()
        }
        refreshTransientSkipAutoHideForRemoteInteraction()
    }

    private fun wakePlayerControls() {
        cancelAutoNextForRemoteInteraction()
        flushAndHideQuickSeek()
        glue?.host?.showControlsOverlay(true)
        showPlayerHeader()
        scheduleControlsAutoHide()
        val position = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        if (skipUiState.promptState() != PlaybackSkipPromptState.INACTIVE &&
            skipUiState.sameAction(activeSkipAt(position))) {
            renderSkipSegment(position, wake = true)
        } else {
            focusPlaybackProgress()
        }
    }

    private fun refreshTransientSkipAutoHideForRemoteInteraction() {
        if (skipUiState.promptState() == PlaybackSkipPromptState.VISIBLE) scheduleTransientSkipAutoHide()
    }

    private fun scheduleTransientSkipAutoHide() {
        val root = view ?: return
        root.removeCallbacks(hideTransientSkipRunnable)
        root.postDelayed(
            hideTransientSkipRunnable,
            PlaybackSkipUiStateMachine.TRANSIENT_SKIP_VISIBLE_MS
        )
    }

    private fun cancelTransientSkipAutoHide() {
        view?.removeCallbacks(hideTransientSkipRunnable)
    }

    private fun animateSkipActionFocus(target: View, hasFocus: Boolean) {
        target.isSelected = hasFocus
        val easing: android.view.animation.Interpolator
        if (hasFocus) easing = OvershootInterpolator(1.6f) else easing = DecelerateInterpolator()
        target.animate().cancel()
        target.animate()
            .scaleX(if (hasFocus) PlaybackSkipLayoutPolicy.FOCUS_SCALE else 1f)
            .scaleY(if (hasFocus) PlaybackSkipLayoutPolicy.FOCUS_SCALE else 1f)
            .translationZ(if (hasFocus) 6f * resources.displayMetrics.density else 0f)
            // A slight overshoot on the way up reads like the spring focus used elsewhere.
            .setInterpolator(easing)
            .setDuration(if (TvOptions.simpleMotion) 0L else if (hasFocus) 180L else 125L)
            .start()
        target.invalidate()
    }

    override fun onDestroyView() {
        cancelSilentRecovery()
        if (heldMacSource != null) destroyPlayer()
        view?.viewTreeObserver?.removeOnGlobalFocusChangeListener(progressFocusListener)
        view?.viewTreeObserver?.removeOnPreDrawListener(subtitlePosition)
        view?.removeCallbacks(centerLongPressRunnable)
        view?.removeCallbacks(quickSeekCommitRunnable)
        quickSeekController.reset()
        quickSeekOverlay?.hideNow()
        quickSeekOverlay = null
        pendingWakeDirectionKey = null
        clearSkipState()
        cancelControlsAutoHide()
        applyCenterKeyAction(centerKeyController.cancel())
        playerHeader?.removeCallbacks(hideHeaderRunnable)
        speedBoostIndicator?.hideBoost()
        skipSegmentButton?.setOnClickListener(null)
        skipSegmentButton?.onFocusChangeListener = null
        skipSegmentButton?.cancelCountdown()
        continueOutroButton?.setOnClickListener(null)
        continueOutroButton?.onFocusChangeListener = null
        skipSegmentActions = null
        skipSegmentButton = null
        continueOutroButton = null
        seasonFinaleView = null
        primaryControlsDock = null
        playbackProgress = null
        lastPrimaryControl = null
        lastTransportFocus = null
        skipFocusWasAutomatic = false
        focusBindAttempts = 0
        playerHeader = null
        playerHeaderTitle = null
        englishSubtitles = null
        playerHeaderEpisode = null
        speedBoostIndicator = null
        clearComments()
        commentCredit?.setOnClickListener(null)
        commentCredit = null
        overlay?.position = { 0L }
        overlay = null
        super.onDestroyView()
    }

    private fun activeSkipAt(positionMs: Long) = PlaybackSkipPolicy.activeSkip(
        viewModel.playbackSegments.value, positionMs, viewModel.hasNextEpisode(),
        player?.contentDuration?.coerceAtLeast(0L) ?: 0L,
        introEnabled = TvOptions.introPrompt, outroEnabled = TvOptions.outroPrompt
    )

    private fun renderSkipSegment(positionMs: Long, wake: Boolean = false) {
        if (!isResumed || viewModel.videoUrl.value !is Resource.Success ||
            scrubbing || handledEndedEpisodeIndex >= 0 || seasonFinaleVisible) return
        val button = skipSegmentButton ?: return
        val durationMs = player?.contentDuration?.coerceAtLeast(0L) ?: 0L
        if (durationMs > 0 && durationMs - positionMs in 1L..60_000L && warmedFinalePoster == null) {
            viewModel.finalePosterUrl()?.let { url ->
                warmedFinalePoster = url
                val app = requireContext().applicationContext
                viewLifecycleOwner.lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        com.jing.sakura.compose.screen.prefetchFinaleArt(app, url)
                    } catch (cancel: kotlinx.coroutines.CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // The sheet can retry through the regular image loader.
                    }
                }
            }
        }
        if (
            TvOptions.outroPrompt && !nearEndAutoAdvanceSuppressed &&
            PlaybackSkipPolicy.shouldAutoAdvanceAtEnd(
                positionMs,
                durationMs,
                viewModel.hasNextEpisode()
            )
        ) {
            advanceToNextEpisode()
            return
        }
        val active = activeSkipAt(positionMs)
        if (active == null) {
            scheduleSkipUiExit()
            return
        }
        cancelScheduledSkipUiExit()
        // Do not consume a new segment's first visible frame behind a menu,
        // during a hold, or before the episode has actually started showing video.
        if (menu != null || centerKeyController.defersSkipPrompt) return
        if (PlaybackSkipPolicy.shouldDeferInitialPrompt(
                hasRenderedFirstFrame = episodeHasRenderedFirstFrame,
                isPlaying = player?.isPlaying == true,
                wake = wake
            )
        ) return
        val appearing = !areSkipActionsShown()
        val decision = skipUiState.update(active, wake, appearing)
        activePlaybackSkip = decision.active
        if (!decision.isVisible) {
            if (areSkipActionsShown()) hideSkipUi(allowPlayerControlsRestore = false)
            return
        }
        val prompt = playerText(when {
            active.type == ActivePlaybackSkip.Type.INTRO -> getString(R.string.player_skip_intro)
            active.advancesEpisode -> nextEpisodeLabel()
            else -> getString(R.string.player_skip_outro)
        })
        if (button.text != prompt) button.text = prompt
        continueOutroButton?.visibility = if (active.advancesEpisode) View.VISIBLE else View.GONE
        if (skipSegmentButton?.hasFocus() != true && continueOutroButton?.hasFocus() != true) {
            setSkipActionsFocusable(false)
        }
        val actions = skipSegmentActions ?: return
        if (appearing) revealSkipActions(actions, button)
        if (decision.shouldRequestInitialFocus) {
            lastTransportFocus = if (wake) playbackProgress else requireActivity().currentFocus
            skipFocusWasAutomatic = true
            setSkipActionsFocusable(true)
            // The first frame of a new prompt may precede layout or a Leanback focus reset.
            button.requestFocus()
            button.postOnAnimation {
                if (!scrubbing && skipFocusWasAutomatic && skipUiState.sameAction(active) && areSkipActionsShown() &&
                    menu == null && !actions.hasFocus() && button.isAttachedToWindow) {
                    setSkipActionsFocusable(true)
                    if (!button.requestFocus()) {
                        skipFocusWasAutomatic = false
                        setSkipActionsFocusable(false)
                    }
                }
            }
        }
        if (decision.shouldStartCountdown) {
            button.cancelCountdown()
            button.startCountdown(PlaybackSkipUiStateMachine.AUTO_NEXT_COUNTDOWN_MS) {
                if (skipUiState.sameAction(active)) advanceToNextEpisode()
            }
            if (player?.isPlaying != true) button.pauseCountdown()
        }
        if (decision.shouldScheduleAutoHide && player?.isPlaying == true) scheduleTransientSkipAutoHide()
    }

    private fun hideSkipUi(allowPlayerControlsRestore: Boolean = true) {
        cancelTransientSkipAutoHide()
        cancelScheduledSkipUiExit()
        val shouldRestoreTransport = skipSegmentButton?.hasFocus() == true ||
            continueOutroButton?.hasFocus() == true
        val restoreWithoutShowingControls = skipFocusWasAutomatic
        // Keep the filled bar while the prompt fades, so it never flashes back to empty.
        skipSegmentButton?.freezeCountdown()
        dismissSkipActions()
        if (shouldRestoreTransport) {
            restoreTransportFocus(
                showControls = allowPlayerControlsRestore && !restoreWithoutShowingControls
            )
        } else {
            releaseSkipFocus()
        }
    }

    // Stopping a window can cancel a fade before its end callback hides the row.
    private fun clearSkipActionsNow() {
        cancelTransientSkipAutoHide()
        cancelScheduledSkipUiExit()
        skipPromptKeyController.reset()
        activePlaybackSkip = null
        skipSegmentActions?.let {
            it.animate().cancel()
            finishSkipActionsExit(it)
        }
        releaseSkipFocus()
    }

    private fun finishSkipAction() {
        clearSkipActionsNow()
        cancelControlsAutoHide()
        glue?.host?.hideControlsOverlay(false)
        hidePlayerHeaderNow()
    }

    private fun areSkipActionsShown(): Boolean =
        skipSegmentActions?.visibility == View.VISIBLE && !skipActionsExiting

    /** Rises into place on a decelerating curve, like a tvOS prompt, instead of popping in. */
    private fun revealSkipActions(actions: View, button: CountdownActionButton) {
        PlayerProgressStyler.positionPrompts(actions)
        actions.animate().cancel()
        button.clearIdleProgress()
        if (actions.visibility != View.VISIBLE) {
            actions.alpha = 0f
            actions.translationY = SKIP_ACTIONS_RISE_DP * resources.displayMetrics.density
        }
        // Interrupting a fade-out simply turns it around from where it is.
        skipActionsExiting = false
        actions.visibility = View.VISIBLE
        actions.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(if (TvOptions.simpleMotion) 0L else SKIP_ACTIONS_ENTER_MS)
            .setInterpolator(EmphasizedDecelerateInterpolator)
            .start()
    }

    private fun dismissSkipActions() {
        val actions = skipSegmentActions ?: return
        actions.animate().cancel()
        if (actions.visibility != View.VISIBLE || !actions.isAttachedToWindow) {
            finishSkipActionsExit(actions)
            return
        }
        skipActionsExiting = true
        actions.animate()
            .alpha(0f)
            .translationY(SKIP_ACTIONS_SINK_DP * resources.displayMetrics.density)
            .setDuration(if (TvOptions.simpleMotion) 0L else SKIP_ACTIONS_EXIT_MS)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction { if (skipActionsExiting) finishSkipActionsExit(actions) }
            .start()
    }

    private fun finishSkipActionsExit(actions: View) {
        skipActionsExiting = false
        actions.visibility = View.GONE
        actions.alpha = 1f
        actions.translationY = 0f
        continueOutroButton?.visibility = View.GONE
        skipSegmentButton?.cancelCountdown()
    }

    private fun nextEpisodeLabel(): String {
        val next = viewModel.playList.getOrNull(viewModel.playIndex + 1)?.episode.orEmpty()
        val number = favoriteEpisodeNumber(next)
        return if (number > 0) {
            getString(R.string.player_next_episode_numbered, number)
        } else {
            getString(R.string.player_next_episode)
        }
    }

    private fun clearSkipState() {
        skipUiState.reset()
        clearSkipActionsNow()
    }

    private fun scheduleSkipUiExit() {
        if (activePlaybackSkip == null && !areSkipActionsShown()) {
            if (viewModel.playbackSegments.value != null) {
                skipUiState.update(null)
            }
            return
        }
        val root = view ?: return
        val delayMs = skipExitGrace.scheduleExit(SystemClock.uptimeMillis())
        root.removeCallbacks(hideSkipUiAfterGraceRunnable)
        root.postDelayed(hideSkipUiAfterGraceRunnable, delayMs)
    }

    private fun cancelScheduledSkipUiExit() {
        view?.removeCallbacks(hideSkipUiAfterGraceRunnable)
        skipExitGrace.onSegmentActive()
    }

    private fun activateSkipSegment() {
        val active = activePlaybackSkip ?: return
        if (active.advancesEpisode) return advanceToNextEpisode()
        val local = player ?: return
        skipUiState.onActionTaken()
        finishSkipAction()
        local.seekPastSegment(active.targetMs)
    }

    private fun advanceToNextEpisode() {
        if (handledEndedEpisodeIndex >= 0 || seasonFinaleVisible) return
        val episodeIndex = viewModel.playIndex
        handledEndedEpisodeIndex = episodeIndex
        val hasNextEpisode = viewModel.hasNextEpisode()
        val playbackEnded = player?.playbackState == Player.STATE_ENDED
        val owner = viewLifecycleOwner
        skipUiState.onActionTaken()
        finishSkipAction()
        viewModel.completeCurrentEpisode {
            if (!isAdded || viewModel.playIndex != episodeIndex) return@completeCurrentEpisode
            if (hasNextEpisode) {
                viewModel.playNextEpisodeAdjacent()
            } else {
                owner.lifecycleScope.launch {
                    progressBarManager.show()
                    val content = try {
                        viewModel.resolveSeasonFinale(playbackEnded)
                    } finally {
                        progressBarManager.hide()
                    }
                    if (!isAdded || viewModel.playIndex != episodeIndex || seasonFinaleVisible) return@launch
                    val host = seasonFinaleView
                    if (content != null && host != null && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        showSeasonFinale(host, content)
                    } else {
                        activity?.finish()
                    }
                }
            }
        }
    }

    private fun showSeasonFinale(host: ComposeView, content: SeasonFinaleContent) {
        seasonFinaleVisible = true
        player?.pause()
        clearSkipState()
        cancelControlsAutoHide()
        view?.removeCallbacks(centerLongPressRunnable)
        flushAndHideQuickSeek()
        applyCenterKeyAction(centerKeyController.cancel())
        glue?.host?.hideControlsOverlay(false)
        hidePlayerHeaderNow()
        host.visibility = View.VISIBLE
        host.setAulamaTvContent {
            SeasonFinaleSheet(
                content = content,
                onSaveRating = viewModel::saveSeasonRating,
                onOpenAnime = { anime ->
                    activity?.let { hostActivity ->
                        DetailActivity.startActivity(hostActivity, anime)
                        (hostActivity as? PlaybackActivity)?.finishForReplacement() ?: hostActivity.finish()
                    }
                },
                onHome = {
                    activity?.let { hostActivity ->
                        hostActivity.startActivity(
                            Intent(hostActivity, MainActivity::class.java).addFlags(
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            )
                        )
                        (hostActivity as? PlaybackActivity)?.finishForReplacement() ?: hostActivity.finish()
                    }
                }
            )
        }
        host.post {
            if (seasonFinaleVisible && host.isAttachedToWindow && !host.hasFocus()) host.requestFocus()
        }
    }

    private fun playbackStateName(playbackState: Int): String = when (playbackState) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> "UNKNOWN($playbackState)"
    }

    companion object {
        private const val TAG = "AnimePlayerFragment"
        private const val TAG_EPISODE_CHOOSER = "episode_chooser"
        private const val TAG_4K_CHOOSER = "4k_chooser"
        private const val PLAYER_UPDATE_INTERVAL_MILLIS = 250
        private const val SEEK_INCREMENT_MS = 10_000L
        private const val EPISODE_PANEL_WIDTH_DP = 420
        private const val QUALITY_PANEL_WIDTH_DP = 400
        private const val FOUR_K_DOWNGRADE_COOLDOWN_MS = 5_000L
        private const val PLAYER_HEADER_VISIBLE_MS = 4_500L
        private const val HEADER_FADE_IN_MS = 220L
        private const val HEADER_FADE_OUT_MS = 360L
        private const val TEMPORARY_BOOST_SPEED = 2f
        private const val FOCUS_BIND_RETRY_MS = 120L
        private const val MAX_FOCUS_BIND_ATTEMPTS = 6
        private const val SKIP_ACTIONS_ENTER_MS = 320L
        private const val SKIP_ACTIONS_EXIT_MS = 180L
        private const val SKIP_ACTIONS_RISE_DP = 18f
        private const val SKIP_ACTIONS_SINK_DP = 8f
        private val EmphasizedDecelerateInterpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    }
}
