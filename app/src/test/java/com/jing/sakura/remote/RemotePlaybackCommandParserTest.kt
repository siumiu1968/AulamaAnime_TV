package com.jing.sakura.remote

import com.jing.sakura.data.AnimePlayList
import com.jing.sakura.data.AnimePlayListEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePlaybackCommandParserTest {
    @Test
    fun parsesExactResumePosition() {
        val command = RemotePlaybackCommandParser.parse(
            """
                {"command":{
                  "id":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                  "type":"open_anime",
                  "animeId":"12723",
                  "sourceId":"cycani",
                  "episodeIndex":3,
                  "currentTimeSeconds":125.75,
                  "senderKind":"macos"
                }}
            """.trimIndent()
        ) as RemotePlaybackCommand.OpenAnime

        assertEquals("macos", command.senderKind)
        assertEquals("12723", command.animeId)
        assertEquals(3, command.episodeIndex)
        assertEquals(125.75, command.currentTimeSeconds ?: -1.0, 0.0)
    }

    @Test
    fun remainsCompatibleWithCommandsWithoutPosition() {
        val command = RemotePlaybackCommandParser.parse(
            """
                {"command":{
                  "id":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                  "type":"open_anime",
                  "animeId":"12723",
                  "sourceId":"cycani",
                  "episodeIndex":0
                }}
            """.trimIndent()
        ) as RemotePlaybackCommand.OpenAnime

        assertNull(command.currentTimeSeconds)
        assertNull(command.senderKind)
    }

    @Test fun honoursRequestedLineAndDoesNotClampMissingEpisodes() {
        val ep = AnimePlayListEpisode("第1集", "first")
        val lines = listOf(AnimePlayList("cyc線路", listOf(ep)), AnimePlayList("xf線路", listOf(ep)))
        val cast = RemotePlaybackCommand.OpenAnime("id", "cw:1", "xifan", 0)
        assertEquals(1, castPlaylistIndex(lines, 0, cast))
        assertEquals(0, castPlaylistIndex(lines, 0, cast.copy(sourceId = "legacy")))
        assertNull(castPlaylistIndex(lines, 0, cast.copy(episodeIndex = 1)))
        assertNull(castPlaylistIndex(emptyList(), -1, cast))
    }

    @Test
    fun rejectsNegativeResumePosition() {
        val command = RemotePlaybackCommandParser.parse(
            """
                {"command":{
                  "id":"cccccccccccccccccccccccccccccccc",
                  "type":"open_anime",
                  "animeId":"12723",
                  "sourceId":"cycani",
                  "episodeIndex":0,
                  "currentTimeSeconds":-1
                }}
            """.trimIndent()
        )

        assertTrue(command is RemotePlaybackCommand.Invalid)
    }
}
