package com.jing.sakura.update

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Environment
import com.jing.sakura.BuildConfig
import java.io.File
import kotlin.concurrent.thread

// Only APKs written by this updater, inside this app's own download directory.
private val updateApkName = Regex("""aulama-anime-tv-v[0-9][a-zA-Z0-9._+-]{0,69}\.apk""")

internal fun updateFileName(version: String): String =
    "aulama-anime-tv-v$version.apk".also { require(updateApkName.matches(it)) }

internal fun pruneUpdateFiles(directory: File?, keep: String?) {
    directory?.listFiles()?.forEach { file ->
        if (file.name != keep && updateApkName.matches(file.name) && file.isFile) file.delete()
    }
}

internal class TvUpdateFiles(context: Context) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("tv_update", Context.MODE_PRIVATE)
    private val directory get() = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
    private val pendingId get() = preferences.getLong("pending_download_id", -1L)

    // Some release channels reuse versionCode. Record the installed package timestamp
    // before the download so that a replacement can be distinguished from a cancelled install.
    private fun installTime(): Long = runCatching {
        @Suppress("DEPRECATION")
        app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    private fun sameInstallation(): Boolean {
        if (preferences.getInt("downloader_version_code", -1) != BuildConfig.VERSION_CODE) return false
        val before = preferences.getLong("downloader_install_time", 0L)
        if (before == 0L) return true
        val current = installTime()
        return current == 0L || before == current
    }

    // The package receiver and first activity can run in either order. Keep the previous
    // build with the replacement timestamp before discarding the download record.
    internal fun previousBuild(current: Long): Int? = synchronized(lock) {
        val before = preferences.getLong("downloader_install_time", 0L)
        val code = preferences.getInt("downloader_version_code", -1)
        when {
            before > 0L && current > before && code > 0 -> code
            current > 0L && preferences.getLong("replacement_time", 0L) == current ->
                preferences.getInt("previous_build", -1).takeIf { it > 0 }
            else -> null
        }
    }

    // The installer may kill the process without returning a result. Treat a changed
    // installed build as the receipt, never the fact that the installer was opened.
    fun prune() = synchronized(lock) {
        val name = preferences.getString("pending_download_name", null)
        if (sameInstallation() && pendingId >= 0L && name != null && updateApkName.matches(name)) {
            pruneUpdateFiles(directory, name)
        } else {
            if (pendingId >= 0L) {
                val current = installTime()
                previousBuild(current)?.let { previous ->
                    preferences.edit().putLong("replacement_time", current).putInt("previous_build", previous).apply()
                }
            }
            discard()
        }
    }

    fun find(update: TvUpdate): Long? = synchronized(lock) {
        pendingId.takeIf { id ->
            id >= 0L && sameInstallation() &&
                preferences.getString("pending_download_sha256", null).equals(update.sha256, ignoreCase = true) &&
                preferences.getString("pending_download_name", null) == updateFileName(update.version)
        }
    }

    fun enqueue(manager: DownloadManager, request: DownloadManager.Request, update: TvUpdate): Long = synchronized(lock) {
        discard()
        val name = updateFileName(update.version)
        request.setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, name)
        val id = manager.enqueue(request)
        preferences.edit()
            .putLong("pending_download_id", id)
            .putString("pending_download_name", name)
            .putString("pending_download_sha256", update.sha256)
            .putInt("downloader_version_code", BuildConfig.VERSION_CODE)
            .putLong("downloader_install_time", installTime())
            .apply()
        id
    }

    fun discard(expectedId: Long = pendingId) = synchronized(lock) {
        if (pendingId != expectedId) return@synchronized
        if (expectedId >= 0L) {
            runCatching { (app.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager)?.remove(expectedId) }
            preferences.edit().remove("pending_download_id").remove("pending_download_name")
                .remove("pending_download_sha256").remove("downloader_version_code")
                .remove("downloader_install_time").apply()
        }
        pruneUpdateFiles(directory, null)
    }

    private companion object {
        val lock = Any()
    }
}

class TvUpdateCleanupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val result = goAsync()
        thread(name = "TV update cleanup") {
            try {
                runCatching { TvUpdateFiles(context).prune() }
            } finally {
                result.finish()
            }
        }
    }
}
