package com.jing.sakura.repo

import com.jing.sakura.data.AnimeDetailPageData
import com.jing.sakura.data.AnimePageData
import com.jing.sakura.data.HomePageData
import com.jing.sakura.data.NamedValue
import com.jing.sakura.data.Resource
import com.jing.sakura.data.UpdateTimeLine
import com.jing.sakura.auth.AulamaAuthRepository
import okhttp3.OkHttpClient
import com.jing.sakura.compose.common.TvLanguage

class WebPageRepository(
    private val okHttpClient: OkHttpClient,
    private val authRepository: AulamaAuthRepository? = null,
    private val language: () -> TvLanguage = { TvLanguage.Traditional }
) {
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

    suspend fun searchAnimation(keyword: String, page: Int, sourceId: String): AnimePageData =
        requireAnimationSource(sourceId).searchAnimation(keyword, page)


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
