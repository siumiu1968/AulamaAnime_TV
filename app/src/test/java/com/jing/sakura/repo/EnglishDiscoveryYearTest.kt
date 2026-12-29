package com.jing.sakura.repo

import com.jing.sakura.data.NamedValue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EnglishDiscoveryYearTest {
    private val nav = """[{"years":[{"value":"2026"},{"value":"2027"},{"value":" "}]},
        {"years":[{"value":"2027"},{"value":"2025"},{"value":"none"}]}]"""

    @Test fun yearsFromHomeAreSharedAcrossFormatsWithoutAnotherRequest() = runBlocking {
        val source = EnglishSource(catalog = EnglishWebCatalog { url ->
            when (url.pathSegments.last()) {
                "home" -> """{"ok":true,"categories":$nav,"items":[]}"""
                "list" -> """{"ok":true,"page":1,"hasMore":false,"items":[]}"""
                else -> error("The public home categories were already available")
            }
        }.also { it.home {} })
        val years = source.getVideoCategories().single { it.key == "year" } as VideoCategoryGroup.NormalCategoryGroup
        assertEquals(listOf("", "2027", "2026", "2025"), years.categories.map { it.value })
    }

    @Test fun directDiscoverUsesTheSameYearWithGenreFormatAndPaging() = runBlocking {
        val source = EnglishSource(catalog = EnglishWebCatalog { url ->
            when (url.pathSegments.last()) {
                "categories" -> """{"ok":true,"categories":$nav}"""
                "list" -> {
                    assertEquals("2027", url.queryParameter("year"))
                    assertEquals("20", url.queryParameter("type_id"))
                    assertEquals("TV_SHORT", url.queryParameter("format"))
                    assertEquals("Comedy", url.queryParameter("class"))
                    assertEquals("2", url.queryParameter("page"))
                    """{"ok":true,"page":2,"hasMore":false,"items":[
                       {"id":"en:220004:64744","anilistId":220004,"malId":64744,"title":"Josemaru",
                       "year":"2027","format":"TV_SHORT","catalogOnly":true,"status":"Coming soon"},
                       {"id":"en:414:11","anilistId":414,"malId":11,"title":"Old TV Short",
                       "year":"2026","format":"TV_SHORT","catalogOnly":true,"status":"Coming soon"}]}"""
                }
                else -> error("Unexpected request")
            }
        })
        assertTrue(source.getVideoCategories().any { it.key == "year" })
        val page = source.queryByCategory(listOf(NamedValue("format", "TV Short"),
            NamedValue("genre", "Comedy"), NamedValue("year", "2027")), 2)
        assertEquals("Josemaru", page.animeList.single().title)
        assertEquals("en:220004:64744", page.animeList.single().id)
        assertFalse(page.hasNextPage)
    }

    @Test fun absentPublicYearsLeaveExistingFiltersAvailable() = runBlocking {
        val offline = EnglishSource(catalog = EnglishWebCatalog { null })
        assertEquals(listOf("format", "genre"), offline.getVideoCategories().map { it.key })
    }
}
