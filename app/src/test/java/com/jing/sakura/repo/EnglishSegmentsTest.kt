package com.jing.sakura.repo

import com.google.gson.JsonParser
import com.jing.sakura.auth.PlaybackSegments
import com.jing.sakura.auth.PlaybackSegmentsParser
import com.jing.sakura.player.PlaybackSkipPolicy
import org.junit.Assert.*
import org.junit.Test

class EnglishSegmentsTest {
    private val base = PlaybackSegments(66_000, 156_000, 1_326_000, 1_416_000, episodeLengthMs = 1_420_000)

    @Test fun measuredOpeningAndEndingKeepTheColdOpenAndPostCreditsOnTheSelectedCut() {
        val body = """{"item":{"timebase":"canonical","calibrated":true,"episodeLength":1448.722,
            "introStart":191.985,"introEnd":282.035,"outroStart":1317.714,"outroEnd":1407.681}}"""
        val measured = requireNotNull(PlaybackSegmentsParser.parse(body, requireCanonical = true))
        val hints = PlaybackSegments(0, 170_000, 1_332_741, 1_422_741)
        val cues = requireNotNull(EnglishSegments.resolve(hints, measured, 1_448_722))
        assertNull(PlaybackSkipPolicy.activeSkip(cues, 0, true))
        assertNull(PlaybackSkipPolicy.activeSkip(cues, 191_984, true))
        assertEquals(282_035L, PlaybackSkipPolicy.activeSkip(cues, 191_985, true)?.targetMs)
        assertNull(PlaybackSkipPolicy.activeSkip(cues, 282_035, true))
        val ending = requireNotNull(PlaybackSkipPolicy.activeSkip(cues, 1_320_000, true, 1_448_722))
        assertEquals(1_407_681L, ending.targetMs)
        assertFalse(ending.advancesEpisode)
        assertNull(PlaybackSkipPolicy.activeSkip(cues, 1_407_681, true))
        assertFalse(PlaybackSegmentsParser.parse(body)!!.calibrated)
        assertFalse(PlaybackSegmentsParser.parse(body.replace("true", "\"true\""), true)!!.calibrated)
        assertEquals(0L, EnglishSegments.resolve(hints, measured, 1_461_130)?.introStartMs)
        assertEquals(0L, EnglishSegments.resolve(hints, measured, null)?.introStartMs)
    }

    @Test fun measuredCutCannotAcquireAnotherOffsetOrResurrectAMissingOpening() {
        val measured = base.copy(calibrated = true)
        val native = PlaybackSegments(71_300, 161_300)
        val other = requireNotNull(EnglishSegments.resolve(native, measured, 1_425_300))
        assertNull(other.outroStartMs)
        assertFalse(other.hasVerifiedOffset)
        assertNull(EnglishSegments.resolve(native, measured.copy(blockedSegments = setOf("intro")), 1_420_010)?.introEndMs)
        assertNull(EnglishSegments.resolve(native, measured.copy(introEndMs = null), 1_420_010)?.introStartMs)
    }

    @Test fun archiveMarkersBelongToTheRequestedEpisodeAndChannel() {
        val root = JsonParser.parseString("""{"episode":3,"effectiveLanguage":"sub",
            "core":{"anilistId":123,"malId":321},"settlarSelection":"key",
            "skip":{"channel":"sub","dur":1420.09,"op":{"start":144.02,"end":234.02}}}""").asJsonObject
        assertEquals("key", EnglishProvider.verifySettlarBootstrap(root,123,321,3))
        assertNull(EnglishProvider.verifySettlarBootstrap(root,123,321,2))
        val line = requireNotNull(EnglishProvider.segments(root))
        assertEquals(144020L, line.introStartMs)
        assertEquals(234020L, line.introEndMs)
        assertEquals(1420090L, line.episodeLengthMs)
        assertNull(line.outroStartMs)
        root.getAsJsonObject("skip").addProperty("channel", "dub")
        assertNull(EnglishProvider.segments(root))
        root.addProperty("effectiveLanguage", "dub")
        assertNull(EnglishProvider.verifySettlarBootstrap(root,123,321,3))
    }

    @Test fun primaryMeasuresOnlyCompleteVodPlaylists() {
        val m3u = "#EXTM3U\n#EXTINF:5.375,\na.ts\n#EXTINF:4.75,\nb.ts\n#EXT-X-ENDLIST\n"
        assertEquals(10125L, EnglishSegments.playlistLength(m3u))
        assertNull(EnglishSegments.playlistLength(m3u.substringBefore("#EXT-X-ENDLIST")))
        assertNull(EnglishSegments.playlistLength(m3u.replace("4.75", "NaN")))
        assertNull(EnglishSegments.playlistLength("<html>error</html>"))
    }

    @Test fun applyOnlyThisEpisodesVerifiedDeltaAndNeverBorrowTheChineseLineOffset() {
        val native = PlaybackSegments(71_300, 161_300, null, null)
        val result = requireNotNull(EnglishSegments.resolve(native, base.copy(offsetMs = 5000), 1_425_300))
        assertEquals(5300L, result.offsetMs)
        assertTrue(result.hasVerifiedOffset)
        assertEquals(71300L, result.introStartMs)
        assertEquals(1331300L, result.outroStartMs)
        assertEquals(1421300L, result.outroEndMs)
        val exempt = requireNotNull(EnglishSegments.resolve(null, base, 1_420_050))
        assertEquals(0L, exempt.offsetMs)
        assertEquals(66000L, exempt.introStartMs)
        assertFalse(PlaybackSkipPolicy.activeSkip(exempt, 1_330_000, true, 1_420_050)!!.advancesEpisode)
    }

    @Test fun aDifferentCutOrAnUnverifiedGuessCannotImportCentralTimings() {
        assertNull(EnglishSegments.resolve(null, base, 1_432_000))
        assertNull(EnglishSegments.resolve(null, base, null))
        val native = PlaybackSegments(77_000, 167_000)
        assertNull(EnglishSegments.resolve(native, base, 1_460_000)?.outroStartMs)
        assertNull(EnglishSegments.resolve(native, base, 1_425_000)?.outroStartMs)
        assertEquals(77_000L, EnglishSegments.resolve(native, null, null)?.introStartMs)
        assertNull(EnglishSegments.resolve(null, base.copy(episodeLengthMs = null), 1_420_000))
    }

    @Test fun equalLengthWithAnEarlierSharedEndingDoesNotSkipDialogue() {
        val primary = PlaybackSegments(0, 89_000, 1_460_000, 1_549_000)
        val shared = PlaybackSegments(null, null, 1_378_647, 1_470_000,
            episodeLengthMs = 1_559_949, blockedSegments = setOf("intro"))
        val actual = requireNotNull(EnglishSegments.resolve(primary, shared, 1_559_920))
        assertNull(actual.introStartMs)
        assertNull(PlaybackSkipPolicy.activeSkip(actual, 1_380_000, true, 1_559_920))
        assertEquals(1_460_000L, actual.outroStartMs)
        assertEquals(1_549_000L, actual.outroEndMs)
    }

    @Test fun aTruncatedOpeningRequiresIndependentAgreementFromTheOtherThreeBoundaries() {
        val primary = PlaybackSegments(15_000, 95_000, 1_362_000, 1_451_000)
        val shared = PlaybackSegments(4_000, 96_000, 1_345_015, 1_435_015, episodeLengthMs = 1_452_284)
        val actual = requireNotNull(EnglishSegments.resolve(primary, shared, 1_466_510))
        assertEquals(110_226L, actual.introEndMs)
        assertFalse(actual.hasVerifiedOffset)
        assertEquals(primary.outroStartMs, actual.outroStartMs)
        assertEquals(95_000L, EnglishSegments.resolve(primary, shared.copy(outroEndMs = null), 1_466_510)?.introEndMs)
        assertEquals(95_000L, EnglishSegments.resolve(primary, shared.copy(outroStartMs = 1_328_000), 1_466_510)?.introEndMs)
        assertEquals(95_000L, EnglishSegments.resolve(primary, shared, 1_452_284)?.introEndMs)
    }

    @Test fun noOutroAndMixedOpeningOverrideTheProvidersSuggestion() {
        val body = """{"item":{"timebase":"canonical","episodeLength":1420.1,
            "introStart":0,"introEnd":80,"blockedSegments":["outro"]}}"""
        val canonical = requireNotNull(PlaybackSegmentsParser.parse(body, requireCanonical = true))
        assertNull(PlaybackSegmentsParser.parse(body.replace("canonical","girigiri_cht"), requireCanonical = true))
        assertNull(PlaybackSegmentsParser.parse("""{"item":null}""", requireCanonical = true))
        val result = requireNotNull(EnglishSegments.resolve(base.copy(introStartMs = null, introEndMs = null), canonical, 1_420_100L))
        assertNull(result.outroStartMs)
        assertEquals(0L, result.introStartMs)
        assertEquals(80000L, PlaybackSkipPolicy.activeSkip(result, 0L, true, 1_420_100L)?.targetMs)
        assertNull(PlaybackSkipPolicy.activeSkip(result, 80_000L, true, 1_420_100L))
        assertNull(EnglishSegments.resolve(base, canonical.copy(blockedSegments = setOf("intro", "outro")), 1_420_100L)?.introStartMs)
    }

    @Test fun niaListonEp12ShiftsFiveSecondBumperSkipArchiveBackToCleanStreamDuration() {
        val anipmSkip = PlaybackSegments(
            introStartMs = 117_040L,
            introEndMs = 207_000L,
            outroStartMs = 1_344_920L,
            outroEndMs = 1_434_960L,
            episodeLengthMs = 1_444_940L
        )
        val resolved = requireNotNull(EnglishSegments.resolve(anipmSkip, null, 1_439_980L))
        assertEquals(-4_960L, resolved.offsetMs)
        assertTrue(resolved.hasVerifiedOffset)
        assertEquals(112_080L, resolved.introStartMs)
        assertEquals(202_040L, resolved.introEndMs)
        assertEquals(1_339_960L, resolved.outroStartMs)
        assertEquals(1_430_000L, resolved.outroEndMs)
        assertEquals(1_439_980L, resolved.episodeLengthMs)
    }

    @Test fun durationAutoAlignHandlesPositiveAndNegativeBumpersAndProtectsZeroIntro() {
        // Playing stream has +5s logo bumper relative to clean 1420s base
        val longer = requireNotNull(EnglishSegments.resolve(null, base, 1_425_000L))
        assertEquals(5_000L, longer.offsetMs)
        assertTrue(longer.hasVerifiedOffset)
        assertEquals(71_000L, longer.introStartMs)
        assertEquals(1_331_000L, longer.outroStartMs)

        // Playing stream is 5s shorter than a 1445s source whose OP starts at 00:00 -> leading-edge guard keeps 00:00
        val opAtZero = PlaybackSegments(0L, 90_000L, 1_340_000L, 1_430_000L, episodeLengthMs = 1_445_000L)
        val unchanged = EnglishSegments.alignByDurationDelta(opAtZero, 1_440_000L)
        assertEquals(0L, unchanged.introStartMs)
        assertEquals(0L, unchanged.offsetMs)

        // Small encoding drift <= 1.5s is ignored
        val jitter = EnglishSegments.alignByDurationDelta(base, 1_421_200L)
        assertEquals(0L, jitter.offsetMs)
        assertEquals(66_000L, jitter.introStartMs)
    }
}
