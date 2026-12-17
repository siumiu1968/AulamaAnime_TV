package com.jing.sakura.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TvUpdateFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyPrunesUpdaterApksAndKeepsTheRetry() {
        val current = temp.newFile(updateFileName("4.0.1"))
        val previous = temp.newFile(updateFileName("3.3.8-beta.1"))
        val unrelated = temp.newFile("another-app.apk")
        val notes = temp.newFile("aulama-anime-tv-v3.3.8.txt")
        val nested = temp.newFolder("cache").resolve(previous.name).apply { writeText("unused") }

        pruneUpdateFiles(temp.root, current.name)
        assertTrue(current.exists())
        assertFalse(previous.exists())
        pruneUpdateFiles(temp.root, null)
        pruneUpdateFiles(temp.root, null)
        assertFalse(current.exists())
        assertTrue(unrelated.exists() && notes.exists() && nested.exists())
    }

    @Test fun refusesUnsafeOrMissingVersionNames() {
        assertEquals("aulama-anime-tv-v4.0.1.apk", updateFileName("4.0.1"))
        listOf("", "3/../../other", "4.0.1?query", "1".repeat(120)).forEach {
            assertTrue(runCatching { updateFileName(it) }.isFailure)
        }
    }

    @Test fun aSystemInstallerOrPermissionDialogNeverLeavesTheButtonsLocked() {
        assertTrue(TvUpdateDownloadState.Starting.busy)
        assertTrue(TvUpdateDownloadState.Downloading(10, 100, 10).busy)
        assertTrue(TvUpdateDownloadState.PreparingInstall.busy)
        assertTrue(TvUpdateDownloadState.CheckingSaved.busy)
        assertTrue(TvUpdateDownloadState.Verified {}.busy)
        assertFalse(TvUpdateDownloadState.ReadyToInstall().busy)
        assertFalse(TvUpdateDownloadState.ReadyToInstall("需要安裝權限").busy)
        assertFalse(TvUpdateDownloadState.Failed("安裝失敗").busy)
        assertFalse(TvUpdateDownloadState.Idle.busy)
    }
}
