package com.jing.sakura.update

import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import com.jing.sakura.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class TvUpdate(
    val version: String,
    val versionCode: Int?,
    val downloadUrl: String,
    val sha256: String,
    val notes: String
)

sealed interface TvUpdateCheckResult {
    data class Available(val update: TvUpdate) : TvUpdateCheckResult
    data object UpToDate : TvUpdateCheckResult
}

sealed interface TvUpdateDownloadState {
    data object Idle : TvUpdateDownloadState
    data object Starting : TvUpdateDownloadState
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val percent: Int?
    ) : TvUpdateDownloadState
    data object PreparingInstall : TvUpdateDownloadState
    data class ReadyToInstall(val message: String? = null) : TvUpdateDownloadState
    data class Failed(val message: String) : TvUpdateDownloadState
}

internal val TvUpdateDownloadState.busy: Boolean get() =
    this is TvUpdateDownloadState.Starting || this is TvUpdateDownloadState.Downloading ||
        this is TvUpdateDownloadState.PreparingInstall

internal data class TvDownloadSnapshot(
    val status: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val reason: Int
) {
    val percent: Int?
        get() = if (totalBytes > 0L) {
            ((downloadedBytes.toDouble() / totalBytes.toDouble()) * 100.0)
                .toInt()
                .coerceIn(0, 100)
        } else {
            null
        }
}

internal class TvDownloadStallTracker(
    initialTimeMs: Long,
    private val timeoutMs: Long
) {
    private var highestDownloadedBytes = 0L
    private var lastProgressTimeMs = initialTimeMs

    fun hasStalled(downloadedBytes: Long, nowMs: Long): Boolean {
        if (downloadedBytes > highestDownloadedBytes) {
            highestDownloadedBytes = downloadedBytes
            lastProgressTimeMs = nowMs
            return false
        }
        return nowMs - lastProgressTimeMs >= timeoutMs
    }
}

class TvUpdateManager(private val activity: ComponentActivity) {
    private val downloadManager by lazy {
        runCatching { activity.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager }.getOrNull()
    }
    private val files = TvUpdateFiles(activity)
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(false)
        .build()
    private val channelPreferences = TvUpdateChannelPreferences.get(activity)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _downloadState = MutableStateFlow<TvUpdateDownloadState>(TvUpdateDownloadState.Idle)
    val downloadState: StateFlow<TvUpdateDownloadState> = _downloadState.asStateFlow()
    private var monitorJob: Job? = null
    private var permissionRequest: TvUpdate? = null
    private val cleanup = scope.launch(Dispatchers.IO) { runCatching { files.prune() } }

    suspend fun checkForUpdate(): TvUpdate? =
        when (val result = checkForUpdateDetailed()) {
            is TvUpdateCheckResult.Available -> result.update
            TvUpdateCheckResult.UpToDate -> null
        }

    suspend fun checkForUpdateDetailed(): TvUpdateCheckResult = withContext(Dispatchers.IO) {
        val channel = channelPreferences.channel.value
        val route = tvUpdateRoute(channel)
        TvUpdateChecker(
            client = client,
            primary = route.primary,
            fallback = route.fallback,
            currentVersionCode = BuildConfig.VERSION_CODE,
            currentVersionName = BuildConfig.VERSION_NAME,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            preferLite = BuildConfig.TV_LITE,
            userAgent = "Aulama-Anime-TV/${BuildConfig.VERSION_NAME} (${channel.storageValue})"
        ).checkForUpdateDetailed().also {
            if (channelPreferences.channel.value != channel) throw CancellationException("Update channel changed")
        }
    }

    fun download(update: TvUpdate) {
        if (_downloadState.value.busy) return
        // Some TV settings activities never return a result. A fresh press must still retry.
        permissionRequest = null
        monitorJob?.cancel()
        _downloadState.value = TvUpdateDownloadState.Starting
        monitor(update, userInitiated = true)
    }

    fun resumePendingDownload(update: TvUpdate) {
        if (monitorJob?.isActive != true && _downloadState.value == TvUpdateDownloadState.Idle) {
            monitor(update, userInitiated = false)
        }
    }

    fun onReturnToApp() {
        val update = permissionRequest ?: return
        permissionRequest = null
        if (canInstall()) download(update)
    }

    fun defer() {
        monitorJob?.cancel()
        permissionRequest = null
        _downloadState.value = TvUpdateDownloadState.Idle
    }

    fun close() = scope.cancel()

    private fun canInstall(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
        activity.packageManager.canRequestPackageInstalls()

    private fun offerInstallation(update: TvUpdate, uri: Uri, launch: Boolean) {
        // Keep retry and Later available even when an OEM installer sends no result,
        // the task is recreated, or the user cancels the permission screen.
        _downloadState.value = TvUpdateDownloadState.ReadyToInstall()
        if (!launch || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        try {
            if (!canInstall()) {
                permissionRequest = update
                _downloadState.value = TvUpdateDownloadState.ReadyToInstall("請允許安裝更新，或選擇稍後再試")
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
            } else {
                activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_MIME_TYPE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
        } catch (_: Exception) {
            permissionRequest = null
            _downloadState.value = TvUpdateDownloadState.ReadyToInstall("無法開啟安裝程式，請檢查安裝權限")
        }
    }

    private fun startDownload(update: TvUpdate): Long {
        val manager = requireNotNull(downloadManager)
        require(SHA256_PATTERN.matches(update.sha256.lowercase()))
        PRODUCTION_TV_UPDATE_URL_POLICY.requireDownloadUrl(update.downloadUrl)
        val request = DownloadManager.Request(Uri.parse(update.downloadUrl))
            .setTitle("Aulama Anime TV ${update.version}")
            .setDescription("下載完成後即可安裝")
            .setMimeType(APK_MIME_TYPE)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
        return files.enqueue(manager, request, update)
    }

    private fun monitor(update: TvUpdate, userInitiated: Boolean) {
        monitorJob = scope.launch {
            try {
                cleanup.join()
                val id = withContext(Dispatchers.IO) {
                    val saved = files.find(update)
                    val reusable = saved?.takeIf { querySnapshot(it)?.status in RESUMABLE_DOWNLOAD_STATUSES }
                    reusable ?: if (userInitiated) startDownload(update) else null
                } ?: return@launch
                val stall = TvDownloadStallTracker(SystemClock.elapsedRealtime(), DOWNLOAD_STALL_TIMEOUT_MS)
                while (true) {
                    val snapshot = withContext(Dispatchers.IO) { querySnapshot(id) }
                    val failure = when (snapshot?.status) {
                        DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> {
                            if (stall.hasStalled(snapshot.downloadedBytes, SystemClock.elapsedRealtime())) {
                                "下載超過 90 秒沒有進度，請檢查網絡後重試"
                            } else {
                                _downloadState.value = TvUpdateDownloadState.Downloading(
                                    snapshot.downloadedBytes, snapshot.totalBytes, snapshot.percent)
                                delay(DOWNLOAD_POLL_INTERVAL_MS)
                                continue
                            }
                        }
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            _downloadState.value = TvUpdateDownloadState.PreparingInstall
                            val uri = withContext(Dispatchers.IO) { verifiedUri(id, update) }
                            if (uri != null) {
                                offerInstallation(update, uri, userInitiated)
                                return@launch
                            }
                            "更新檔案驗證失敗，請重新下載"
                        }
                        DownloadManager.STATUS_FAILED -> downloadFailureMessage(snapshot.reason)
                        else -> "找不到下載項目，請重新下載"
                    }
                    withContext(Dispatchers.IO) { files.discard(id) }
                    _downloadState.value = TvUpdateDownloadState.Failed(failure)
                    return@launch
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _downloadState.value = TvUpdateDownloadState.Failed("下載服務暫時無法使用，請稍後重試")
            }
        }
    }

    private fun querySnapshot(downloadId: Long): TvDownloadSnapshot? {
        val cursor: Cursor = downloadManager?.query(
            DownloadManager.Query().setFilterById(downloadId)
        ) ?: return null
        return cursor.use {
            if (!it.moveToFirst()) return@use null
            TvDownloadSnapshot(
                status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                downloadedBytes = it.getLong(
                    it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                ).coerceAtLeast(0L),
                totalBytes = it.getLong(
                    it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                ).coerceAtLeast(0L),
                reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            )
        }
    }

    private fun verifiedUri(id: Long, update: TvUpdate): Uri? {
        val uri = downloadManager?.getUriForDownloadedFile(id) ?: return null
        val digest = runCatching { activity.contentResolver.openInputStream(uri)?.use(::sha256Hex) }.getOrNull()
        return uri.takeIf { digest != null && digest.equals(update.sha256, ignoreCase = true) }
    }

    private fun downloadFailureMessage(reason: Int): String = when (reason) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "儲存空間不足，請清理空間後再試"
        DownloadManager.ERROR_CANNOT_RESUME -> "下載連線中斷，請重新下載"
        DownloadManager.ERROR_HTTP_DATA_ERROR,
        DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "下載伺服器暫時未能回應，請稍後再試"
        DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "更新檔案已存在，請重新下載"
        else -> "下載失敗，請檢查網絡後再試"
    }

    companion object {
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val DOWNLOAD_POLL_INTERVAL_MS = 500L
        private const val DOWNLOAD_STALL_TIMEOUT_MS = 90_000L
        private val RESUMABLE_DOWNLOAD_STATUSES = setOf(
            DownloadManager.STATUS_PENDING,
            DownloadManager.STATUS_RUNNING,
            DownloadManager.STATUS_PAUSED,
            DownloadManager.STATUS_SUCCESSFUL
        )
    }
}

internal data class TvUpdateRoute(
    val primary: TvUpdateEndpoint,
    val fallback: TvUpdateEndpoint
)

internal fun tvUpdateRoute(channel: TvUpdateChannel): TvUpdateRoute {
    val primaryUrl = when (channel) {
        TvUpdateChannel.Stable -> "https://aulama.org/anime/tv-update.json"
        TvUpdateChannel.Preview -> "https://aulama.org/anime/tv-update-beta.json"
    }
    return TvUpdateRoute(
        primary = TvUpdateEndpoint(primaryUrl, TvUpdateSourceFormat.AULAMA_MANIFEST),
        fallback = TvUpdateEndpoint(
            "https://api.github.com/repos/siumiu1968/AulamaAnime_TV/releases/latest",
            TvUpdateSourceFormat.GITHUB_RELEASE
        )
    )
}

internal fun sha256Hex(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (read > 0) digest.update(buffer, 0, read)
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}
