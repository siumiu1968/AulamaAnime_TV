package com.jing.sakura.repo

import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePageData
import com.jing.sakura.data.HomePageData
import com.jing.sakura.data.NamedValue
import com.jing.sakura.data.Resource
import com.jing.sakura.data.UpdateTimeLine
import com.jing.sakura.auth.AulamaAuthRepository
import com.jing.sakura.history.LocalEpisodeLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import com.jing.sakura.compose.common.TvLanguage

class WebPageRepository(
    private val okHttpClient: OkHttpClient,
    private val authRepository: AulamaAuthRepository? = null,
    cacheDirectory: java.io.File? = null,
    private val language: () -> TvLanguage = { TvLanguage.Traditional }
) {
    internal val episodeLinks = LocalEpisodeLinks(cacheDirectory) { authRepository?.catalogBody(it) }
    private fun createSources() = listOf<AnimationSource>(CycaniSource(okHttpClient, authRepository), EnglishSource(authRepository))
        .associateBy { it.sourceId }
    internal val activeSourceId get() = sourceFor(language())
    internal companion object {
        fun sourceFor(language: TvLanguage) = if (language == TvLanguage.English) EnglishSource.ID else CycaniSource.SOURCE_ID
    }

    @Volatile private var animationSourceMap = createSources()
    val animationSources get() = listOf(requireAnimationSource(activeSourceId))

    internal fun resetSources() {
        // In-flight responses can only refill the old navigation and artwork caches.
        animationSourceMap = createSources()
    }

    fun requireAnimationSource(sourceId: String): AnimationSource =
        animationSourceMap[sourceId]?.takeIf { it.sourceId == activeSourceId } ?: throw IllegalArgumentException("Inactive source")

    fun resolveAnimationSourceId(sourceId: String): String =
        sourceId.takeIf { it == activeSourceId } ?: activeSourceId

    suspend fun fetchHomePage(sourceId: String): HomePageData =
        requireAnimationSource(sourceId).fetchHomePageData()

    suspend fun fetchHomePageProgressively(
        sourceId: String,
        onPartial: suspend (HomePageData) -> Unit
    ): HomePageData {
        val source = requireAnimationSource(sourceId)
        return if (source is ProgressiveHomePageSource) {
            source.fetchHomePageDataProgressively(onPartial)
        } else {
            source.fetchHomePageData()
        }
    }

    suspend fun fetchDetailPage(animeId: String, sourceId: String): AnimeDetailPageData =
        requireAnimationSource(sourceId).fetchDetailPage(animeId)

    suspend fun searchAnimation(keyword: String, page: Int, sourceId: String): AnimePageData {
        val source = requireAnimationSource(sourceId)
        val english = sourceId == EnglishSource.ID
        val term = keyword.trim()
        val crossLanguage = if (english) term.any { it in '一'..'鿿' }
            else term.length >= 3 && term.any { it in 'a'..'z' || it in 'A'..'Z' }
        if (page != 1 || authRepository == null || !crossLanguage) return source.searchAnimation(keyword, page)
        return coroutineScope {
            val translated = async { authRepository.translatedSearch(term, english) }
            val result = try {
                source.searchAnimation(keyword, page)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (translated.await().isEmpty()) throw error
                AnimePageData(page, false, emptyList())
            }
            val cards = translated.await()
            result.copy(animeList = (result.animeList + cards).distinctBy { it.id })
        }
    }


    suspend fun fetchVideoUrl(
        episodeId: String,
        sourceId: String,
        animeId: String
    ): Resource<AnimationSource.VideoUrlResult> =
        requireAnimationSource(sourceId).fetchVideoUrl(animeId, episodeId)

    suspend fun fetchUpdateTimeline(sourceId: String): UpdateTimeLine =
        requireAnimationSource(sourceId).fetchUpdateTimeline()


    suspend fun getVideoCategories(sourceId: String): List<VideoCategoryGroup> =
        requireAnimationSource(sourceId).getVideoCategories()

    suspend fun queryByCategory(
        categories: List<NamedValue<String>>,
        page: Int,
        sourceId: String
    ): AnimePageData =
        requireAnimationSource(sourceId).queryByCategory(categories = categories, page = page)
}
