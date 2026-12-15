package com.jing.sakura.compose.screen

import android.content.res.AssetManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.jing.sakura.BuildConfig
import com.jing.sakura.SakuraApplication
import com.jing.sakura.TvOptions
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.toByteString

// Pin the same five films as the offline edition. Never load code or forward an account session.
private const val ASSETS = "https://raw.githubusercontent.com/siumiu1968/AulamaAnime_TV/" +
    "44f75d21904d0460fb12251ba850d2f0f5bac9f2/app/src/bundled/assets/setup/"

internal enum class SetupFilm(val nameOnDisk: String, val count: Int, val fps: Int, val bytes: Long, val sha256: String) {
    Peek("tv_peek_frames.zip", 90, 30, 1644564, "1640a97136836f970e8f4a94238b92509cc2eaae2ad2114fac3e7f7acd92d011"),
    Pull("tv_pull_frames.zip", 90, 30, 2653640, "26764612c2d513f0d65b754190f226a767efde23c01a9318c88d2f9f65e72d8f"),
    Guide("tv_guide_frames.zip", 144, 24, 3263404, "afbb323f020a94b8bce5215220ef5ef120a9faa3617a661954ecd52d0165b490"),
    PeekIdle("tv_peek_idle_frames.zip", 120, 20, 2969968, "175d09dc2669ef915f2e930713a255575d0c99a313940b83de0e6f1a8c5685d7"),
    GuideIdle("tv_guide_idle_frames.zip", 120, 20, 2938910, "232b6cff72b15299727a8c6f6e7e8c02a39585cb4c577810a2747e4ce73c5e99");

    val available get() = !BuildConfig.TV_LITE || cache.ready.contains(this)

    fun open(assets: AssetManager): InputStream =
        if (BuildConfig.TV_LITE) cache.open(this) else assets.open("setup/$nameOnDisk")
}

private val cache by lazy { SetupFilmCache(SakuraApplication.context.cacheDir.resolve("setup-films")) }

@Composable
internal fun SetupFilms(pending: Boolean, visible: Boolean) {
    val animate = pending && visible && motion() > 0
    val hidden = TvOptions.hideStarEntry
    LaunchedEffect(pending, animate, hidden) {
        // The settings version of Star uses only the QR code. Also prune after a process
        // death or an in-place switch from Lite to an edition with bundled assets.
        if (!pending || hidden || !BuildConfig.TV_LITE) cache.clear()
        else if (animate) cache.prepare()
    }
}

internal class SetupFilmCache(private val directory: File, private val source: String = ASSETS) {
    private val lock = Mutex()
    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(4, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(14, TimeUnit.SECONDS).build()
    }
    @Volatile var ready = emptySet<SetupFilm>()
        private set

    fun open(film: SetupFilm): InputStream {
        if (film !in ready) throw IOException("Setup film unavailable")
        return directory.resolve(film.nameOnDisk).inputStream()
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        lock.withLock {
            ready = emptySet()
            if (directory.exists()) {
                SetupFilm.entries.forEach { directory.resolve(it.nameOnDisk).delete() }
                directory.resolve(PART).delete()
                directory.delete()
            }
        }
    }

    // Fetch entrance and transition before idle loops. At most one temporary file is
    // written at a time. A late or missing film falls back to the built-in stills.
    suspend fun prepare() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!directory.isDirectory && !directory.mkdirs()) return@withLock
            val partial = directory.resolve(PART)
            try {
                for (film in SetupFilm.entries) {
                    currentCoroutineContext().ensureActive()
                    val file = directory.resolve(film.nameOnDisk)
                    if (!valid(file, film)) {
                        ready = ready - film
                        file.delete()
                        // Leave room for the app's database and preferences on nearly full boxes.
                        if (directory.usableSpace < film.bytes + 16L * 1024L * 1024L) break
                        if (!fetch(film, partial) || !partial.renameTo(file)) break
                    }
                    ready = ready + film
                }
            } finally {
                partial.delete()
            }
        }
    }

    private fun valid(file: File, film: SetupFilm): Boolean {
        if (file.length() != film.bytes) return false
        return try {
            file.inputStream().use { verify(it, film) }
        } catch (_: IOException) {
            false
        }
    }

    private suspend fun fetch(film: SetupFilm, partial: File): Boolean = suspendCancellableCoroutine { result ->
        val call = client.newCall(Request.Builder().url(source + film.nameOnDisk).build())
        result.invokeOnCancellation { call.cancel() }
        val downloaded = try {
            call.execute().use { response ->
                val body = response.body ?: return@use false
                if (!response.isSuccessful || body.contentLength() > film.bytes) return@use false
                partial.outputStream().use { verify(body.byteStream(), film, it) }
            }
        } catch (_: IOException) {
            false
        }
        result.resume(downloaded)
    }

    private fun verify(input: InputStream, film: SetupFilm, output: OutputStream? = null): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > film.bytes) return false
            digest.update(buffer, 0, count)
            output?.write(buffer, 0, count)
        }
        return total == film.bytes && digest.digest().toByteString().hex() == film.sha256
    }

    private companion object { const val PART = "download.part" }
}
