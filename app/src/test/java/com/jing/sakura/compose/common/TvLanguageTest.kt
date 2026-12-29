package com.jing.sakura.compose.common

import com.jing.sakura.home.SetupOrigin
import org.junit.Assert.assertEquals
import org.junit.Test

class TvLanguageTest {
    @Test
    fun upgradesKeepThePreviousDefaultUntilTheViewerChoosesALanguage() {
        val english = TvLanguage.fromSystemLanguageTag("en-US")
        val hongKong = TvLanguage.fromSystemLanguageTag("zh-HK")
        val mainland = TvLanguage.fromSystemLanguageTag("zh-CN")
        assertEquals(TvLanguage.English, english.defaultFor(SetupOrigin.NewInstall))
        assertEquals(TvLanguage.Cantonese, hongKong.defaultFor(SetupOrigin.NewInstall))
        for (origin in listOf(SetupOrigin.LegacyUpgrade, SetupOrigin.Returning, SetupOrigin.UnknownUpgrade)) {
            assertEquals(TvLanguage.Traditional, english.defaultFor(origin))
            assertEquals(TvLanguage.Simplified, mainland.defaultFor(origin))
        }
        assertEquals(TvLanguage.Traditional, hongKong.defaultFor(SetupOrigin.LegacyUpgrade))
        assertEquals(TvLanguage.Cantonese, hongKong.defaultFor(SetupOrigin.Returning))
    }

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
