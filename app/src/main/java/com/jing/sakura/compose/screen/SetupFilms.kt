package com.jing.sakura.compose.screen

import android.content.res.AssetManager
import java.io.File
import java.io.InputStream

internal enum class SetupFilm(val nameOnDisk: String, val count: Int, val fps: Int) {
    Peek("tv_peek_frames.zip", 90, 30),
    Pull("tv_pull_frames.zip", 90, 30),
    Guide("tv_guide_frames.zip", 144, 24),
    PeekIdle("tv_peek_idle_frames.zip", 120, 20),
    GuideIdle("tv_guide_idle_frames.zip", 120, 20);

    val durationMs: Int get() = count * 1000 / fps

    fun open(assets: AssetManager): InputStream = assets.open("setup/$nameOnDisk")
}

// Older previews cached these files outside the APK. Never clear other user data.
internal fun clearLegacySetupFilms(cacheDir: File) {
    val directory = cacheDir.resolve("setup-films")
    if (!directory.isDirectory) return
    SetupFilm.entries.forEach { directory.resolve(it.nameOnDisk).delete() }
    directory.resolve("download.part").delete()
    directory.delete() // Only succeeds when the directory is empty.
}
