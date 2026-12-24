package com.jing.sakura.compose.common

import org.junit.Assert.assertEquals
import org.junit.Test

class TvLanguageTest {
    @Test
    fun derivesTheInitialLanguageFromTheSystemChineseLocale() {
        assertEquals(TvLanguage.Simplified, TvLanguage.fromSystemLanguageTag("zh-CN"))
        assertEquals(TvLanguage.Simplified, TvLanguage.fromSystemLanguageTag("zh-Hans-SG"))
        assertEquals(TvLanguage.Traditional, TvLanguage.fromSystemLanguageTag("zh-TW"))
        assertEquals(TvLanguage.Cantonese, TvLanguage.fromSystemLanguageTag("zh-Hant-HK"))
        assertEquals(TvLanguage.Cantonese, TvLanguage.fromSystemLanguageTag("yue-HK"))
        assertEquals(TvLanguage.English, TvLanguage.fromSystemLanguageTag("en-US"))
        assertEquals(TvLanguage.English, TvLanguage.fromSystemLanguageTag("en_GB"))
        assertEquals(TvLanguage.Traditional, TvLanguage.fromSystemLanguageTag("ja-JP"))
    }
}
