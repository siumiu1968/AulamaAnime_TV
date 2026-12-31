package com.jing.sakura.player

import com.google.gson.JsonParser
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.repo.EnglishProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishSubtitleSelectionTest {

    @Test
    fun normalizesAndInfersMultiLanguageCodesAndLabels() {
        assertEquals("en", SubtitleLanguageCatalog.inferLanguage("eng", "English"))
        assertEquals("es-419", SubtitleLanguageCatalog.inferLanguage("es", "Spanish (Latin America)"))
        assertEquals("pt-br", SubtitleLanguageCatalog.inferLanguage("", "Portuguese (Brazil)"))
        assertEquals("ar", SubtitleLanguageCatalog.inferLanguage("ara", "Arabic"))
        assertEquals("vi", SubtitleLanguageCatalog.inferLanguage("vie", "Vietnamese"))
        assertEquals("th", SubtitleLanguageCatalog.inferLanguage("tha", "Thai"))
        assertEquals("ru", SubtitleLanguageCatalog.inferLanguage("rus", "Russian"))
        assertEquals("pl", SubtitleLanguageCatalog.inferLanguage("pol", "Polish"))
        assertEquals("EN", SubtitleLanguageCatalog.shortBadge("en"))
        assertEquals("ES", SubtitleLanguageCatalog.shortBadge("es-419"))
        assertEquals("Off", SubtitleLanguageCatalog.shortBadge(SUBTITLE_OFF))
        assertTrue(SubtitleLanguageCatalog.usesSystemBoldFallback("ar"))
        assertTrue(SubtitleLanguageCatalog.usesSystemBoldFallback("th"))
        assertFalse(SubtitleLanguageCatalog.usesSystemBoldFallback("en"))
        assertFalse(SubtitleLanguageCatalog.usesSystemBoldFallback("vi"))
        assertFalse(SubtitleLanguageCatalog.usesSystemBoldFallback("ru"))
        assertFalse(SubtitleLanguageCatalog.usesSystemBoldFallback("pl"))
    }

    @Test
    fun collectsAllDialogueLanguagesFromSettlarAndVipstreamsWhileSkippingAssAndForced() {
        val settlarSession = JsonParser.parseString(
            """{
              "subtitles": [
                {"url":"https://media.settlar.io/v1/object/en-ass","label":"English","srclang":"en","default":false,"pick":"ass"},
                {"url":"https://media.settlar.io/v1/object/en-plain","label":"English","srclang":"en","default":true,"pick":"plain"},
                {"url":"https://media.settlar.io/v1/object/es-plain","label":"Spanish (Latin America)","srclang":"es","default":false,"pick":"plain"},
                {"url":"https://media.settlar.io/v1/object/pt-plain","label":"Portuguese (Brazil)","srclang":"pt","default":false,"pick":"plain"},
                {"url":"https://media.settlar.io/v1/object/fr-plain","label":"French","srclang":"fr","default":false,"pick":"both"},
                {"url":"https://media.settlar.io/v1/object/ar-plain","label":"Arabic","srclang":"ar","default":false,"pick":"plain"},
                {"url":"https://media.settlar.io/v1/object/signs","label":"English (Signs/Songs)","srclang":"en","default":false,"pick":"plain"},
                {"url":"https://media.settlar.io/v1/object/forced","label":"Spanish","srclang":"es","forced":true,"pick":"plain"},
                {"url":"https://evil.example/sub.vtt","label":"German","srclang":"de","pick":"plain"}
              ]
            }"""
        ).asJsonObject
        val settlarTracks = EnglishProvider.allSettlarCaptions(settlarSession)
        assertEquals("en", settlarTracks.first().language)
        assertEquals(setOf("en", "ar", "fr", "pt-br", "es-419"), settlarTracks.map { it.language }.toSet())
        assertTrue(settlarTracks.first().isDefault)
        assertEquals("https://media.settlar.io/v1/object/en-plain", EnglishProvider.settlarCaptions(settlarSession))

        val vipInfo = JsonParser.parseString(
            """{
              "language":"sub",
              "url":"https://vipstreams.pk/api/media?url=https%3A%2F%2Fcdn.example%2Fmaster.m3u8",
              "tracks":[
                {"kind":"captions","label":"English","file":"https://vipstreams.pk/api/media?url=https%3A%2F%2Fcdn.example%2Fen.vtt","default":true},
                {"kind":"captions","label":"Spanish","file":"https://vipstreams.pk/api/media?url=https%3A%2F%2Fcdn.example%2Fes.vtt"},
                {"kind":"captions","label":"French","file":"https://vipstreams.pk/api/media?url=https%3A%2F%2Fcdn.example%2Ffr.ass"},
                {"kind":"captions","label":"Vietnamese","file":"https://vipstreams.pk/api/media?url=https%3A%2F%2Fcdn.example%2Fvi.vtt"},
                {"kind":"thumbnails","label":"Thumbnails","file":"https://vipstreams.pk/api/media?url=https%3A%2F%2Fcdn.example%2Ft.vtt"}
              ]
            }"""
        ).asJsonObject
        val stream = requireNotNull(EnglishProvider.subtitledStream(vipInfo))
        assertEquals(listOf("en", "es", "vi"), stream.subtitleTracks.map { it.language })
    }

    @Test
    fun selectsExactPrimaryOrEnglishFallbackAndHonorsOffPreference() {
        val options = listOf(
            PlayerSubtitleOption(0, 0, "en", "English", "English", "en", isDefault = true),
            PlayerSubtitleOption(1, 0, "en", "English (SDH)", "English (SDH)", "en", isDefault = false),
            PlayerSubtitleOption(2, 0, "es-419", "Spanish (Latin America)", "Español (Latinoamérica)", "es-419"),
            PlayerSubtitleOption(3, 0, "pt-br", "Portuguese (Brazil)", "Português (Brasil)", "pt-br"),
            PlayerSubtitleOption(4, 0, "vi", "Vietnamese", "Tiếng Việt", "vi")
        )
        assertEquals("es-419", selectBestSubtitleOption(options, "es")?.language)
        assertEquals("pt-br", selectBestSubtitleOption(options, "pt")?.language)
        assertEquals("vi", selectBestSubtitleOption(options, "vi")?.language)
        // Missing language falls back gracefully to clean default English (not SDH)
        val fallback = selectBestSubtitleOption(options, "de")
        assertEquals("en", fallback?.language)
        assertEquals("English", fallback?.displayLabel)
        // Explicit Off stays off
        assertNull(selectBestSubtitleOption(options, SUBTITLE_OFF))
    }

    @Test
    fun settingsPreferenceMapsStoredCodesIncludingRegionalVariantsAndOff() {
        assertEquals(SubtitleLanguagePreference.ENGLISH, SubtitleLanguagePreference.fromKey(null))
        assertEquals(SubtitleLanguagePreference.SPANISH, SubtitleLanguagePreference.fromKey("es-419"))
        assertEquals(SubtitleLanguagePreference.PORTUGUESE, SubtitleLanguagePreference.fromKey("pt-br"))
        assertEquals(SubtitleLanguagePreference.VIETNAMESE, SubtitleLanguagePreference.fromKey("vi"))
        assertEquals(SubtitleLanguagePreference.OFF, SubtitleLanguagePreference.fromKey("off"))
    }

    @Test
    fun controlChipUsesCompactSubsCaptionWithoutLanguageSuffix() {
        assertEquals("Subs", ControlChip.compactChipLabel("Subtitles", TvLanguage.English))
        assertEquals("Subs", ControlChip.compactChipLabel("Subtitles · EN", TvLanguage.English))
        assertEquals("Subs", ControlChip.compactChipLabel("Subtitles · ES", TvLanguage.English))
        assertEquals("Subs", ControlChip.compactChipLabel("Subtitles · Off", TvLanguage.English))
        assertEquals("Eps", ControlChip.compactChipLabel("Episodes", TvLanguage.English))
        assertEquals("1.25×", ControlChip.compactChipLabel("播放速度 1.25×", TvLanguage.English))
    }
}
