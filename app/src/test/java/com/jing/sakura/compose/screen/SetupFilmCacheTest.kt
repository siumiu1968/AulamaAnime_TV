package com.jing.sakura.compose.screen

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
                repeat(film.count) { i ->
                    assertEquals(i.toString().padStart(3, '0') + ".webp", zip.nextEntry.name)
                    assertTrue(zip.read() >= 0)
                }
                assertNull(zip.nextEntry)
            }
        }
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
