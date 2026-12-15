package com.jing.sakura.compose.screen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipInputStream

class SetupFilmCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun everyAnimationIsAvailableOfflineWithItsExpectedFrames() {
        val assets = File("src/main/assets/setup")
        assertEquals(SetupFilm.entries.map { it.nameOnDisk }.toSet(), assets.list()!!.toSet())
        for (film in SetupFilm.entries) {
            ZipInputStream(assets.resolve(film.nameOnDisk).inputStream().buffered()).use { zip ->
                repeat(film.fileCount) { i ->
                    assertEquals(i.toString().padStart(3, '0') + ".webp", zip.nextEntry.name)
                    assertTrue(zip.read() >= 0)
                }
                assertNull(zip.nextEntry)
            }
        }
    }

    @Test fun greetingEndsInTheFirstRestingPose() {
        fun frame(film: SetupFilm, index: Int) =
            ZipInputStream(File("src/main/assets/setup", film.nameOnDisk).inputStream().buffered()).use { zip ->
                repeat(index + 1) { checkNotNull(zip.nextEntry) }
                zip.readBytes()
            }

        val paws = frame(SetupFilm.Paws, 0)
        assertArrayEquals(paws, frame(SetupFilm.Push, SetupFilm.Push.count - 1))
        val run = SetupFilm.RunOff
        assertArrayEquals(paws, frame(run, run.fileIndex(0)))
        val starts = listOf(
            SetupFilm.Push to 23, SetupFilm.Paws to 66, SetupFilm.Paws to 97,
            SetupFilm.Push to 6, SetupFilm.Push to 15, SetupFilm.Push to 30,
            SetupFilm.Push to 40, SetupFilm.Paws to 83, SetupFilm.Paws to 29
        )
        starts.forEachIndexed { index, (film, anchor) ->
            assertEquals(index + 1, film.exitTake(anchor))
            assertArrayEquals(frame(film, anchor), frame(run, run.fileIndex(0, index + 1)))
        }
        for (film in listOf(SetupFilm.Push, SetupFilm.Paws)) {
            val used = (0 until film.count).map(film::exitTake)
            assertTrue(used.all { it in 0..starts.size })
        }
        for (take in 0..starts.size) {
            val path = (0 until run.count).map { run.fileIndex(it, take) }
            assertTrue(path.zipWithNext().all { (left, right) -> right > left })
            assertEquals(run.fileIndex(8), path[8])
            assertEquals(run.fileCount - 1, path.last())
        }
        assertEquals(3000, SetupFilm.Peek.durationMs)
        assertArrayEquals(frame(SetupFilm.Peek, SetupFilm.Peek.count - 1), frame(SetupFilm.PeekIdle, 0))
    }

    @Test fun upgradingCleansUpCompletedAndInterruptedDownloads() {
        val cache = tmp.newFolder("setup-films")
        SetupFilm.entries.forEach { cache.resolve(it.nameOnDisk).writeText("cached") }
        cache.resolve("download.part").writeText("partial")
        clearLegacySetupFilms(tmp.root)
        clearLegacySetupFilms(tmp.root)
        assertFalse(cache.exists())
    }

    @Test fun cleanupPreservesUnrelatedFiles() {
        val cache = tmp.newFolder("setup-films")
        val unrelated = cache.resolve("other.zip").apply { writeText("keep") }
        val outside = tmp.newFile(SetupFilm.Peek.nameOnDisk)
        cache.resolve(SetupFilm.Peek.nameOnDisk).writeText("cached")
        clearLegacySetupFilms(tmp.root)
        assertEquals("keep", unrelated.readText())
        assertTrue(outside.exists())
        assertEquals(listOf(unrelated), cache.listFiles()!!.toList())
    }
}
