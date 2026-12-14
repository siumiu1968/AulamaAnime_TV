package com.jing.sakura.home

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import com.jing.sakura.extend.showShortToast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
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
import com.jing.sakura.compose.screen.RegionBlockedScreen
import com.jing.sakura.compose.theme.setAulamaTvContent
import com.jing.sakura.compose.screen.SetupSoundtrack
import com.jing.sakura.data.AnimeData
import com.jing.sakura.update.TvUpdate
import com.jing.sakura.update.TvUpdateDialog
import com.jing.sakura.update.TvUpdateDownloadState
import com.jing.sakura.update.TvUpdateManager
import kotlinx.coroutines.CancellationException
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
    private val automaticUpdateCheckFinished = mutableStateOf(false)
    private val supportAudience = mutableStateOf<SupportAudience?>(null)
    private var receiverRegistered = false
    private var automaticUpdateCheck: Job? = null
    private lateinit var firstLaunchSupportStore: FirstLaunchSupportStore

    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val downloadId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            updateManager.handleDownloadComplete(downloadId)
        }
    }

    @OptIn(ExperimentalTvMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updateManager = TvUpdateManager(this)
        firstLaunchSupportStore = FirstLaunchSupportStore(this)
        supportAudience.value = firstLaunchSupportStore.pending()
        runCatching { registerDownloadReceiver() }
        val viewModel: HomeViewModel by viewModel()
        val authViewModel: AuthViewModel by viewModel()
        setAulamaTvContent {
            val awake = com.jing.sakura.TvSession.awake.collectAsState().value
            val top = com.jing.sakura.TvSession.foreground.collectAsState().value === this@MainActivity
            val active = awake && top
            val downloadState = updateManager.downloadState.collectAsState().value
            val authState = authViewModel.state.collectAsState().value
            val regionBlock = authRepository.regionBlock.collectAsState().value
            val audience = supportAudience.value
            val unobstructed = regionBlock == null && downloadState is TvUpdateDownloadState.Idle
            val signingIn = authState !is AuthUiState.Guest && authState !is AuthUiState.Authenticated &&
                authState !is AuthUiState.Checking
            SetupSoundtrack(
                enabled = unobstructed && (audience == SupportAudience.NewInstall || (audience == null && signingIn)),
                active = active
            )
            LaunchedEffect(active) {
                if (active) TvAudio.playOpeningOnce()
            }
            val welcomeAnime = remember { mutableStateOf(emptyList<AnimeData>()) }
            val nowShowing = authState is AuthUiState.Welcome && unobstructed && audience != SupportAudience.Upgrade
            LaunchedEffect(nowShowing, active) {
                if (!active || !nowShowing) return@LaunchedEffect
                while (true) {
                    try {
                        val rows = authRepository.fetchPublicSchedule().timeline.map { it.second }
                        welcomeAnime.value = welcomeBackdropAnime(rows, kotlin.random.Random.nextInt())
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // Keep the last good schedule on a transient outage.
                    }
                    delay(if (welcomeAnime.value.isEmpty()) 60_000L else WELCOME_CONTENT_REFRESH_INTERVAL_MS)
                }
            }
            if (audience != null && unobstructed) {
                FirstLaunchSetup(audience, onExit = ::finish, onDismiss = ::dismissFirstLaunchSupport)
                return@setAulamaTvContent
            }
            val regionRetrying = remember { mutableStateOf(false) }
            val composeScope = rememberCoroutineScope()
            LaunchedEffect(downloadState) {
                if (downloadState is TvUpdateDownloadState.Installing) {
                    availableUpdate.value = null
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                CompositionLocalProvider(
                    androidx.tv.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                    androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface
                ) {
                    when (authState) {
                        is AuthUiState.Authenticated -> HomeScreen(
                            viewModel = viewModel,
                            account = authState.account,
                            overlaysAllowed = regionBlock == null && availableUpdate.value == null && audience == null,
                            onLogin = authViewModel::startLogin,
                            onLogout = authViewModel::logout,
                            isCheckingForUpdate = isCheckingForUpdate.value,
                            onCheckForUpdate = ::checkForUpdateManually
                        )
                        AuthUiState.Guest -> HomeScreen(
                            viewModel = viewModel,
                            account = null,
                            overlaysAllowed = regionBlock == null && availableUpdate.value == null && audience == null,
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
                                welcomeAnime = welcomeAnime.value
                            )
                        }
                    }
                }
                when {
                    regionBlock != null -> {
                        RegionBlockedScreen(
                            countryCode = regionBlock.countryCode,
                            retrying = regionRetrying.value,
                            onExit = { finish() },
                            onRetry = {
                                if (!regionRetrying.value) {
                                    composeScope.launch {
                                        regionRetrying.value = true
                                        try {
                                            val probeResult = authRepository.probeRegionAccess(
                                                forceFreshConnection = true
                                            )
                                            if (probeResult == RegionAccessProbeResult.Allowed) {
                                                authViewModel.resumeAfterRegionAccess()
                                                viewModel.loadData(silent = false)
                                            }
                                        } finally {
                                            regionRetrying.value = false
                                        }
                                    }
                                }
                            }
                        )
                    }

                    availableUpdate.value != null -> {
                        val update = checkNotNull(availableUpdate.value)
                        TvUpdateDialog(
                            update = update,
                            downloadState = downloadState,
                            onDownload = {
                                runCatching { updateManager.download(update) }
                            },
                            onLater = { availableUpdate.value = null }
                        )
                    }
                }
            }
        }
        refreshAvailableUpdate()
        updateManager.resumePendingDownload()
    }

    override fun onResume() {
        super.onResume()
        if (::updateManager.isInitialized) {
            updateManager.resumePendingDownload()
            refreshAvailableUpdate()
        }
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            runCatching { unregisterReceiver(downloadReceiver) }
        }
        if (::updateManager.isInitialized) updateManager.close()
        super.onDestroy()
    }

    private fun registerDownloadReceiver() {
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(downloadReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(downloadReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun checkForUpdateManually() {
        if (isCheckingForUpdate.value) return
        isCheckingForUpdate.value = true
        lifecycleScope.launch {
            try {
                val update = updateManager.checkForUpdate()
                if (update != null) {
                    availableUpdate.value = update
                } else {
                    showShortToast("目前已是最新版本")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                showShortToast("檢查更新失敗，請稍後再試")
            } finally {
                isCheckingForUpdate.value = false
            }
        }
    }

    private fun refreshAvailableUpdate() {
        if (availableUpdate.value != null || automaticUpdateCheck?.isActive == true) return
        automaticUpdateCheckFinished.value = false
        automaticUpdateCheck = lifecycleScope.launch {
            try {
                delay(STARTUP_BACKGROUND_NETWORK_DELAY_MS)
                availableUpdate.value = runCatching { updateManager.checkForUpdate() }.getOrNull()
            } finally {
                automaticUpdateCheckFinished.value = true
            }
        }
    }

    private fun dismissFirstLaunchSupport() {
        firstLaunchSupportStore.markSeen()
        supportAudience.value = null
    }

    private companion object {
        const val STARTUP_BACKGROUND_NETWORK_DELAY_MS = 1_500L
    }
}
