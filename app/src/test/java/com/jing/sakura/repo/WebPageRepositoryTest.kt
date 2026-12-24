package com.jing.sakura.repo

import okhttp3.OkHttpClient
import com.jing.sakura.compose.common.TvLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class WebPageRepositoryTest {
    private val repository = WebPageRepository(OkHttpClient())

    @Test fun switchingLanguageAlsoSwitchesTheOnlyAvailableSource() {
        var selection = TvLanguage.English
        val repo = WebPageRepository(OkHttpClient(), language = { selection })
        assertEquals(EnglishSource.ID, repo.animationSources.single().sourceId)
        check(runCatching { repo.requireAnimationSource(CycaniSource.SOURCE_ID) }.isFailure)
        selection = TvLanguage.Traditional
        repo.resetSources()
        assertEquals(CycaniSource.SOURCE_ID, repo.animationSources.single().sourceId)
        check(runCatching { repo.requireAnimationSource(EnglishSource.ID) }.isFailure)
    }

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
