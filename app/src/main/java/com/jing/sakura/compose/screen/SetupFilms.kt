package com.jing.sakura.compose.screen

import android.content.res.AssetManager
import java.io.File
import java.io.InputStream

internal enum class SetupFilm(
    val nameOnDisk: String, val count: Int, val fps: Int,
    private val alternateStarts: Int = 0, private val startLength: Int = 0
) {
    Peek("tv_peek_frames.zip", 90, 30),
    Pull("tv_pull_frames.zip", 90, 30),
    Guide("tv_guide_frames.zip", 144, 24),
    PeekIdle("tv_peek_idle_frames.zip", 120, 20),
    GuideIdle("tv_guide_idle_frames.zip", 120, 20),
    RubEyes("tv_rub_frames.zip", 108, 18),
    Push("tv_shove_frames.zip", 55, 24),
    Paws("tv_play_frames.zip", 144, 18),
    RunOff("tv_trot_frames.zip", 30, 25, alternateStarts = 9, startLength = 8);

    val durationMs: Int get() = count * 1000 / fps

    // Alternative opening poses precede the regular film in the archive.
    // All takes converge on the same frame, so the rest is stored only once.
    val fileCount get() = count + alternateStarts * startLength

    fun fileIndex(frame: Int, take: Int = 0): Int {
        val offset = if (take > 0 && frame < startLength) take - 1 else alternateStarts
        return frame + offset * startLength
    }

    // Each range uses the nearest rendered pose. The actor plants a different
    // foot during the push, so an interruption cannot always start from rest.
    fun exitTake(frame: Int): Int = when (this) {
        Push -> when (frame) {
            in 0..10 -> 4   // approaching
            in 11..19 -> 5  // stepping forward
            in 20..25 -> 1  // both palms on the copy
            in 26..35 -> 6  // extended arms
            in 36..44 -> 7  // releasing
            else -> 0
        }
        Paws -> when (frame) {
            in 11..36 -> 9  // head tilt
            in 52..80, in 104..109 -> 2
            in 81..85, in 100..103 -> 8
            in 86..99 -> 3  // one foot in the air
            else -> 0
        }
        else -> 0
    }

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
