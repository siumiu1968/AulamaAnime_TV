package com.jing.sakura.repo

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class WebPageRepositoryTest {
    private val repository = WebPageRepository(OkHttpClient())

    @Test
    fun restartDropsSourceCachesWithoutChangingTheSelectedSource() {
        val old = repository.requireAnimationSource(CycaniSource.SOURCE_ID)
        repository.resetSources()
        val current = repository.requireAnimationSource(old.sourceId)
        assertNotSame(old, current)
        assertSame(current, repository.animationSources.single())
    }

    @Test
    fun keepsKnownRemotePlaybackSource() {
        assertEquals(CycaniSource.SOURCE_ID, repository.resolveAnimationSourceId(CycaniSource.SOURCE_ID))
    }

    @Test
    fun fallsBackToOnlyConfiguredSourceForLegacyRemoteCommand() {
        assertEquals(
            CycaniSource.SOURCE_ID,
            repository.resolveAnimationSourceId("legacy-encoded-episode-payload")
        )
    }
}
