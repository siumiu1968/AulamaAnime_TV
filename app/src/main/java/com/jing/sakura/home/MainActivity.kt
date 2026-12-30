package com.jing.sakura.home

import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import com.jing.sakura.extend.showShortToast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.jing.sakura.compose.screen.OPENING_HOME_MOVIE_MS
import com.jing.sakura.compose.screen.ReturnOpening
import com.jing.sakura.compose.screen.homeRevealReady
import com.jing.sakura.TvSession
import androidx.lifecycle.lifecycleScope
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import com.jing.sakura.R
import com.jing.sakura.TvAudio
import com.jing.sakura.auth.AuthUiState
import com.jing.sakura.auth.AuthViewModel
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.auth.RegionAccessProbeResult
import com.jing.sakura.compose.screen.DeviceLoginScreen
import com.jing.sakura.compose.screen.FirstLaunchSetup
import com.jing.sakura.compose.screen.FitWelcomeType
import com.jing.sakura.compose.screen.HomeScreen
import com.jing.sakura.compose.screen.OnEnglishScheduleClockChange
import com.jing.sakura.compose.screen.GuestImportDialog
import com.jing.sakura.compose.screen.PlayerGuide
import com.jing.sakura.compose.screen.RegionBlockedScreen
import com.jing.sakura.compose.theme.setAulamaTvContent
import com.jing.sakura.compose.screen.SetupSoundtrack
import com.jing.sakura.compose.screen.rememberWelcomeSlide
import com.jing.sakura.compose.screen.welcomeVersion
import com.jing.sakura.compose.screen.words
import com.jing.sakura.data.AnimeData
import com.jing.sakura.update.TvUpdate
import com.jing.sakura.update.TvUpdateDialog
import com.jing.sakura.update.TvUpdateDownloadState
import com.jing.sakura.update.TvUpdateManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel


class MainActivity : com.jing.sakura.CinemaActivity() {
    private val authRepository: AulamaAuthRepository by inject()
    private lateinit var updateManager: TvUpdateManager
    private val availableUpdate = mutableStateOf<TvUpdate?>(null)
    private val isCheckingForUpdate = mutableStateOf(false)
    private var deferredUpdate: TvUpdate? = null
    private var automaticUpdateCheck: Job? = null

    private var leaving = false
    private var leftApp = false
    private var restarting = false

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        leaving = true
    }

    override fun onStop() {
        leftApp = leaving && availableUpdate.value == null && !isChangingConfigurations && TvSession.foreground.value == null
        leaving = false
        super.onStop()
    }

    override fun onRestart() {
        super.onRestart()
        if (leftApp) {
            leftApp = false
            TvSession.interact()
        }
    }

    @OptIn(ExperimentalTvMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updateManager = TvUpdateManager(this)
        val supportStore = FirstLaunchSupportStore(this)
        val initialAudience = supportStore.pending()
        val viewModel: HomeViewModel by viewModel()
        val authViewModel: AuthViewModel by viewModel()
        setAulamaTvContent {
            val awake = com.jing.sakura.TvSession.awake.collectAsState().value
            val top = com.jing.sakura.TvSession.foreground.collectAsState().value === this@MainActivity
            val active = awake && top
            val downloadState = updateManager.downloadState.collectAsState().value
            val authState = authViewModel.state.collectAsState().value
            val guestPrompt = authViewModel.guestPrompt.collectAsState().value
            val regionBlock = authRepository.regionBlock.collectAsState().value
            // The store, not a restored 4.0 Activity bundle, owns the current setup route.
            var audience by remember { mutableStateOf(initialAudience) }
            val enteredApp = authState is AuthUiState.Guest || authState is AuthUiState.Authenticated
            var canReturnToIntro by remember(enteredApp) { mutableStateOf(false) }
            val unobstructed = regionBlock == null && downloadState is TvUpdateDownloadState.Idle
            var guidePending by remember { mutableStateOf(supportStore.playerGuidePending) }
            val showGuide = guidePending && audience == null && enteredApp && unobstructed && guestPrompt == null
            val signingIn = !enteredApp && authState !is AuthUiState.Checking
            SetupSoundtrack(
                enabled = unobstructed && (audience == SupportAudience.NewInstall || (audience == null && signingIn)),
                active = active
            )
            var openingDone by remember { mutableStateOf(!shouldShowOpening()) }
            var openingAudioPlayed by remember { mutableStateOf(openingDone) }
            var homeReady by remember(enteredApp) { mutableStateOf(false) }
            val opening = !openingDone && audience == null && unobstructed
            LaunchedEffect(active, openingDone, audience, unobstructed) {
                if (active && !openingAudioPlayed) {
                    openingAudioPlayed = true
                    if (audience != null || !unobstructed) {
                        openingDone = true
                        markOpeningHandled()
                    }
                    // The cue has a 320 ms silent lead to let cold audio outputs settle.
                    if (unobstructed && audience != SupportAudience.Upgrade) TvAudio.playOpening()
                }
            }
            val reload = { restartFromSettings(viewModel) }
            // Start public artwork behind the opening on both fresh and returning installs.
            val prepareWelcome = unobstructed && (authState is AuthUiState.Welcome ||
                (authState is AuthUiState.Checking && authRepository.session.value == null && !authRepository.trialActive))
            val english = com.jing.sakura.compose.common.LocalTvLanguage.current == com.jing.sakura.compose.common.TvLanguage.English
            if (english && enteredApp) OnEnglishScheduleClockChange(active) {
                viewModel.refreshSyncedContent(force = true)
            }
            var welcomeAnime by remember(prepareWelcome, english) { mutableStateOf(emptyList<AnimeData>()) }
            LaunchedEffect(prepareWelcome, active, english) {
                if (!active || !prepareWelcome) return@LaunchedEffect
                val cache = HomeCatalogCache(cacheDir)
                if (!english && welcomeAnime.isEmpty()) {
                    welcomeAnime = withContext(Dispatchers.IO) { cache.readWelcome() }
                }
                while (true) {
                    try {
                        val rows = if (english) com.jing.sakura.repo.EnglishSource(authRepository).fetchHomePageData().seriesList.map { it.value }
                            else authRepository.fetchPublicSchedule().timeline.map { it.second }
                        val posters = welcomeBackdropAnime(rows, welcomeContentSeed(System.currentTimeMillis()))
                        if (posters.isNotEmpty()) {
                            welcomeAnime = posters
                            if (!english) withContext(Dispatchers.IO) { cache.saveWelcome(posters) }
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // Keep the last good schedule on a transient outage.
                    }
                    delay(if (welcomeAnime.isEmpty()) 60_000L else WELCOME_CONTENT_REFRESH_INTERVAL_MS)
                }
            }
            val welcomeSlide = if (prepareWelcome) rememberWelcomeSlide(
                welcomeAnime, active, visible = audience == null && !opening && authState is AuthUiState.Welcome
            ) else null
            // Keep the task alive in the background when pressing Back on the root screen.
            BackHandler(!opening && !showGuide && audience == null && regionBlock == null &&
                guestPrompt == null && availableUpdate.value == null) {
                moveTaskToBack(true)
            }
            // Back from login revisits the support page, never the post-login guide.
            BackHandler(canReturnToIntro && audience == null && authState is AuthUiState.Welcome &&
                unobstructed && availableUpdate.value == null) {
                TvAudio.effect()
                audience = SupportAudience.NewInstall
            }
            val setup = audience
            if (setup != null && unobstructed) {
                fun completeSetup(skipGuide: Boolean) {
                    supportStore.markSeen(skipGuide)
                    if (skipGuide) guidePending = false
                    canReturnToIntro = setup == SupportAudience.NewInstall
                    audience = null
                }
                FirstLaunchSetup(setup, onExit = {
                    if (setup == SupportAudience.Upgrade) completeSetup(skipGuide = true) else finish()
                }) { completeSetup(skipGuide = false) }
                return@setAulamaTvContent
            }
            // With no evidence of the previous version, leave focus and navigation untouched.
            if (active && !opening && unobstructed && (enteredApp || authState is AuthUiState.Welcome) &&
                guestPrompt == null && availableUpdate.value == null && supportStore.updateHintPending) {
                val hint = words(
                    "已更新至 $welcomeVersion，播放教學在設定內",
                    "已更新到 $welcomeVersion，播放教學喺設定入面",
                    "已更新至 $welcomeVersion，播放教程在设置中",
                    en = "Updated to $welcomeVersion. Find the player guide in Settings."
                )
                LaunchedEffect(Unit) {
                    showShortToast(hint)
                    supportStore.markSeen()
                }
            }
            // Fetch as soon as the session is known. Only mount a new screen when the
            // opening can keep drawing independently, or once the pen has stopped.
            // A warm return keeps the mounted screen and its focus.
            val home = if (enteredApp) viewModel else null
            var showDestination by remember { mutableStateOf(!opening) }
            var drawDestination by remember { mutableStateOf(!opening) }
            val composeScope = rememberCoroutineScope()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent { opening }
                    .background(MaterialTheme.colorScheme.background)
            ) {
                CompositionLocalProvider(
                    androidx.tv.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                    androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface
                ) {
                    when {
                        opening && (!showDestination || authState is AuthUiState.Checking) -> Unit
                        showGuide -> PlayerGuide(
                            active = active && !opening,
                            initialPage = supportStore.pendingGuidePage,
                            onPageChange = supportStore::rememberGuidePage
                        ) {
                            supportStore.finishPlayerGuide()
                            guidePending = false
                        }
                        home != null -> HomeScreen(
                            viewModel = home,
                            account = (authState as? AuthUiState.Authenticated)?.account,
                            onReload = reload, onExit = ::exitFromSettings,
                            onLeaveHome = { moveTaskToBack(true) },
                            opening = opening, onReadyChanged = { homeReady = it },
                            drawHome = !opening || drawDestination,
                            overlaysAllowed = !opening && regionBlock == null && availableUpdate.value == null && audience == null && guestPrompt == null,
                            onLogin = authViewModel::startLogin,
                            onLogout = authViewModel::logout,
                            isCheckingForUpdate = isCheckingForUpdate.value,
                            onCheckForUpdate = ::checkForUpdateManually
                        )
                        else -> FitWelcomeType(1.26f) {
                            DeviceLoginScreen(
                                state = authState,
                                onLogin = authViewModel::startLogin,
                                onGuest = authViewModel::continueAsGuest,
                                onCancel = authViewModel::cancelLogin,
                                onRetry = authViewModel::retryLogin,
                                welcomeSlide = welcomeSlide?.value
                            )
                        }
                    }
                }
                if (opening) {
                    val destinationReady = if (showGuide) active && drawDestination else if (enteredApp) {
                        homeRevealReady(active, drawDestination, homeReady, coldStart = true)
                    } else signingIn
                    ReturnOpening(
                        active = active,
                        ready = showDestination && destinationReady,
                        onPrepare = { draw ->
                            showDestination = true
                            if (draw) drawDestination = true
                        }
                    ) {
                        openingDone = true
                        markOpeningHandled()
                    }
                }
                when {
                    regionBlock != null -> {
                        val session by authRepository.session.collectAsState()
                        var canSkip by remember(session, regionBlock) { mutableStateOf(false) }
                        var retrying by remember { mutableStateOf(false) }
                        var skipping by remember { mutableStateOf(false) }
                        var result by remember { mutableStateOf<RegionAccessProbeResult?>(null) }
                        LaunchedEffect(session, regionBlock, active, retrying) {
                            if (active && session != null && !retrying) {
                                canSkip = authRepository.canSkipRegion()
                            }
                        }
                        fun attempt(skip: Boolean) {
                            if (retrying) return
                            retrying = true
                            skipping = skip
                            result = null
                            composeScope.launch {
                                try {
                                    val started = android.os.SystemClock.uptimeMillis()
                                    val outcome = if (skip) authRepository.skipRegionRestriction()
                                        else authRepository.probeRegionAccess(forceFreshConnection = true)
                                    if (outcome == RegionAccessProbeResult.Allowed) {
                                        authViewModel.resumeAfterRegionAccess()
                                        viewModel.loadData(silent = false)
                                    } else {
                                        delay(420L - (android.os.SystemClock.uptimeMillis() - started))
                                        if (skip && outcome == RegionAccessProbeResult.Blocked) canSkip = false
                                        result = outcome
                                    }
                                } finally {
                                    retrying = false
                                }
                            }
                        }
                        RegionBlockedScreen(
                            countryCode = regionBlock.countryCode,
                            retrying = retrying,
                            onExit = { finish() },
                            onRetry = { attempt(false) },
                            canSkip = canSkip,
                            onSkip = { attempt(true) },
                            skipping = skipping,
                            result = result
                        )
                    }

                    !opening && guestPrompt != null && authState is AuthUiState.Authenticated &&
                        downloadState is TvUpdateDownloadState.Idle -> {
                        val refresh = { viewModel.refreshSyncedContent(force = true) }
                        GuestImportDialog(authState.account.name, guestPrompt,
                            decide = { authViewModel.decideGuestImport(it, refresh) },
                            pause = { authViewModel.pauseImport(refresh) })
                    }

                    !opening && !showGuide && availableUpdate.value != null -> {
                        val update = checkNotNull(availableUpdate.value)
                        LaunchedEffect(update) { updateManager.resumePendingDownload(update) }
                        TvUpdateDialog(
                            update = update,
                            downloadState = downloadState,
                            onDownload = { updateManager.download(update) },
                            onLater = {
                                deferredUpdate = update
                                updateManager.defer()
                                availableUpdate.value = null
                            }
                        )
                    }
                }
            }
        }
        refreshAvailableUpdate()
    }

    override fun onResume() {
        super.onResume()
        leaving = false
        if (::updateManager.isInitialized) {
            updateManager.onReturnToApp()
            refreshAvailableUpdate()
        }
    }

    override fun onDestroy() {
        if (::updateManager.isInitialized) updateManager.close()
        super.onDestroy()
    }

    private fun restartFromSettings(home: HomeViewModel) {
        if (restarting || isFinishing || isDestroyed) return
        restarting = true
        resetOpeningForRestart()
        home.prepareForRestart()
        // A new task re-runs account bootstrap, catalogue loading, update checks
        // and the normal logo + sound sequence, without restoring the old screen.
        startActivity(
            Intent.makeRestartActivityTask(componentName),
            ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()
        )
    }

    private fun exitFromSettings() {
        if (isFinishing || isDestroyed) return
        resetOpeningForRestart()
        if (::updateManager.isInitialized) updateManager.close()
        finishAndRemoveTask()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            android.os.Process.killProcess(android.os.Process.myPid())
        }, 150L)
    }

    private fun checkForUpdateManually() {
        if (isCheckingForUpdate.value) return
        automaticUpdateCheck?.cancel()
        isCheckingForUpdate.value = true
        lifecycleScope.launch {
            try {
                val update = updateManager.checkForUpdate()
                if (update != null) {
                    availableUpdate.value = update
                } else {
                    val lang = com.jing.sakura.compose.common.TvLanguagePreferences.get(this@MainActivity).language.value
                    showShortToast(com.jing.sakura.compose.common.ChineseText.convert("目前已是最新版本", lang))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                val lang = com.jing.sakura.compose.common.TvLanguagePreferences.get(this@MainActivity).language.value
                showShortToast(com.jing.sakura.compose.common.ChineseText.convert("檢查更新失敗，請稍後再試", lang))
            } finally {
                isCheckingForUpdate.value = false
            }
        }
    }

    private fun refreshAvailableUpdate() {
        if (availableUpdate.value != null || automaticUpdateCheck?.isActive == true || isCheckingForUpdate.value) return
        automaticUpdateCheck = lifecycleScope.launch {
            // Avoid competing with the opening and first cover loads on a cold start.
            if (shouldShowOpening()) delay(OPENING_HOME_MOVIE_MS.toLong())
            delay(STARTUP_BACKGROUND_NETWORK_DELAY_MS)
            val update = try {
                updateManager.checkForUpdate()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (update != null && update.sha256 != deferredUpdate?.sha256) availableUpdate.value = update
        }
    }

    companion object {
        private const val STARTUP_BACKGROUND_NETWORK_DELAY_MS = 1_500L

        @Volatile
        private var openingHandledInProcess = false

        internal fun shouldShowOpening(): Boolean = !openingHandledInProcess

        internal fun markOpeningHandled() {
            openingHandledInProcess = true
        }

        internal fun resetOpeningForRestart() {
            openingHandledInProcess = false
        }
    }
}
