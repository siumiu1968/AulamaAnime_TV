package com.jing.sakura.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProviderParserTest {
    @Test
    fun onlyAValidMirrorKeyFromTheSelectedBackupCanFollowASourceChange() {
        fun read(provider: String, key: String) = PlaybackProviderParser.parseSource(
            """{"ok":true,"provider":"$provider","url":"https://example.org/stream.m3u8","danmakuTrack":"$key"}"""
        )?.danmakuTrack
        val key = "f61ba891c04fc23be2347123"
        assertEquals(key, read("age", key))
        assertEquals(key, read("sakura", key))
        assertNull(read("girigiri_chs", key))
        assertNull(read("xifan", key))
        assertNull(read("age", "https://example.org/private"))
        assertNull(read("age", ""))
    }

    @Test
    fun parsesTheSameSixProviderContractAsWeb() {
        val providers = PlaybackProviderParser.parseProviders(
            """{"ok":true,"providers":[
                {"id":"cycani","available":true,"matchedTitle":"主線","episodeCount":0,"lineCount":1},
                {"id":"girigiri_cht","available":true,"matchedTitle":"繁中版本","episodeCount":7,"lineCount":1},
                {"id":"girigiri_chs","available":false,"episodeCount":0,"lineCount":0,"reason":"未提供簡中"},
                {"id":"xifan","available":true,"matchedTitle":"稀飯","episodeCount":11,"lineCount":3},
                {"id":"sakura","available":true,"matchedTitle":"別名","episodeCount":12,"lineCount":3},
                {"id":"age","available":false,"episodeCount":0,"lineCount":0,"reason":"未配對"}
            ]}"""
        )

        assertEquals(
            listOf("cycani", "girigiri_cht", "girigiri_chs", "xifan", "sakura", "age"),
            providers.map { it.id }
        )
        assertTrue(providers[1].available)
        assertEquals(7, providers[1].episodeCount)
        assertFalse(providers[2].available)
        assertTrue(providers[3].available)
        assertEquals(11, providers[3].episodeCount)
    }

    @Test
    fun acceptsDirectExternalPlaybackButRejectsEmbedOnlyResponse() {
        val direct = PlaybackProviderParser.parseSource(
            """{"ok":true,"provider":"girigiri_cht","directUrl":"https://media.example/a.m3u8","sourceLine":"繁中"}"""
        )
        val xifan = PlaybackProviderParser.parseSource(
            """{"ok":true,"provider":"xifan","directUrl":"https://media.example/1.mp4","fallbackUrls":["https://media.example/1.mp4","http://insecure.example/2.mp4","https://media.example/2.mp4","https://media.example/3.m3u8","https://media.example/2.mp4"],"sourceLine":"XF"}"""
        )
        val embedOnly = PlaybackProviderParser.parseSource(
            """{"ok":true,"provider":"age","embedUrl":"https://embed.example/player"}"""
        )

        assertEquals("girigiri_cht", direct?.provider)
        assertEquals("https://media.example/a.m3u8", direct?.url)
        assertEquals("xifan", xifan?.provider)
        assertEquals(
            listOf("https://media.example/2.mp4", "https://media.example/3.m3u8"),
            xifan?.fallbackUrls
        )
        assertNull(embedOnly)
    }
}
