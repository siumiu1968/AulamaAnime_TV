package com.jing.sakura.player

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class EnglishDanmakuTest {
    private val ep = EnglishEpisode(113415, 40748, 19)
    private val duration = 24 * 60_000L
    private fun json(s: String) = JsonParser.parseString(s).asJsonObject
    private fun topic(title: String = "[Spoilers] Example - Episode 19 Discussion") =
        """{"id":25364,"title":"$title","mediaCategories":[{"id":113415,"idMal":40748}]}"""
    private fun page(vararg topics: String) = json("""{"threads":[${topics.joinToString()}]}""")

    @Test fun exactThreadSurvivesServerSwitchButNeverAnotherSeasonOrEpisode() {
        val list = page(topic(), topic("Example - Episode 119 Discussion"))
        assertEquals(25364, EnglishDanmaku.thread(list, ep))
        assertEquals(25364, EnglishDanmaku.thread(list, ep.copy(server = 2)))
        assertNull(EnglishDanmaku.thread(list, ep.copy(number = 18)))
        assertNull(EnglishDanmaku.thread(list, ep.copy(number = 20)))
        assertNull(EnglishDanmaku.thread(list, ep.copy(aniId = 1)))
        assertNull(EnglishDanmaku.thread(list, ep.copy(malId = 1)))
        assertNull(EnglishDanmaku.thread(page(topic(), topic()), ep))
        assertNull(EnglishDanmaku.thread(page(topic("Example - Episodes 18–19 Discussion")), ep))
        assertNull(EnglishDanmaku.thread(page(topic("Example - Episode 19.5 Discussion")), ep))
        assertNull(EnglishDanmaku.thread(page(topic("Example - Episode 19 Discussion (Dub)")), ep))
        assertNull(EnglishDanmaku.thread(page(topic().replace("40748}", "40748},{\"id\":1}")), ep))
    }

    @Test fun longSeriesAndSplitSeasonsUseExactNumbersRegardlessOfThreadOrdering() {
        val onePiece = topic("One Piece - Episode 1100 Discussion").replace("113415", "21").replace("40748", "21")
        val long = page(onePiece, onePiece.replace("1100", "100"), onePiece.replace("1100", "SP1"))
        assertEquals(25364, EnglishDanmaku.thread(long, EnglishEpisode(21, 21, 1100)))
        assertNull(EnglishDanmaku.thread(long, EnglishEpisode(21, 21, 110)))
        val second = topic("PriPara - Episode 1 Discussion").replace("113415", "20985").replace("40748", "null")
        assertEquals(25364, EnglishDanmaku.thread(page(second), EnglishEpisode(20985, 23135, 1)))
        assertNull(EnglishDanmaku.thread(page(second), EnglishEpisode(21559, 23135, 1)))
        assertNull(EnglishDanmaku.thread(page(second), EnglishEpisode(20985, 1, 1)))
        assertNull(EnglishDanmaku.thread(page(topic().replace("40748", "null")), ep))
    }

    @Test fun extractsRealTimecodesAndPreservesOriginalWords() {
        fun cue(line: String) = EnglishDanmaku.timedLine(line, duration)
        assertEquals(Cue(1015000, "The animation from 16:55 is amazing!", "scroll", 0xffffff),
            cue("The animation from 16:55 is amazing!"))
        assertEquals("I love this scene!", cue("[02:10] I love this scene!")?.text)
        assertEquals("What a fight!", cue("What a fight! (10:10)")?.text)
        assertEquals(61000L, cue("1:01 Wow!")?.ms)
        assertEquals(0L, cue("00:00 That was hilarious!")?.ms)
        assertEquals(3_723_000L, EnglishDanmaku.timedLine("1:02:03 This is so good", 4_000_000L)?.ms)
    }

    @Test fun ignoresWrongLanguageSpoilersClockTimesAndAmbiguousPositions() {
        for (line in listOf("This is so good!", "05:10 這段也太強了", "01:01 What a fight! 真的",
            "5:10 esto es muy bonito", "01:20 me he perdido", "02:10 me has hecho llorar",
            "01:01 これはすごい", "01:01", "02:14 hello",
            "01:30 ~!this is a spoiler!~", "01:30 This is a spoiler", "01:30 >!This is a secret!<",
            "I love this at 07:04 PM", "I love this at 7:04am", "Monday 05:01 I love this",
            "25:10 What a scene", "24:00 I love it", "0:60 I love this", "02:03 - 02:09 That was amazing",
            "-1:30 That was great", "02:30 [I love this](https://example.org)", "0:01 @user I love it",
            "01:02 I love this\u202e", "06:04 <script>what a fight</script>")) {
            assertNull(line, EnglishDanmaku.timedLine(line, duration))
        }
    }

    @Test fun malformedAndDuplicateCommentsDoNotLeakFromAnotherEpisode() {
        val data = json("""{"threadComments":[null,false,{"threadId":25,"comment":"01:00 I love it"},
          {"threadId":26,"comment":"01:22 This was amazing!"},
          {"threadId":26,"comment":"01:22 THIS WAS AMAZING!"},
          {"threadId":26,"comment":"~!hidden\n02:22 What a fight!\n!~"},
          {"threadId":26,"comment":"00:03 That was funny!\nA regular reply."},
          {"threadId":26,"comment":"one regular post","createdAt":123}]}""")
        assertEquals(listOf(3000L,82000L), EnglishDanmaku.parse(data,26,duration)?.map { it.ms })
        assertNull(EnglishDanmaku.parse(JsonObject(), 26, duration))
        assertEquals(emptyList<Cue>(), EnglishDanmaku.parse(json("""{"threadComments":[]}"""), 26, duration))
    }

    @Test fun backupRequiresTheSamePublicAnimeAndEpisodeAndAnOriginalTimedComment() {
        val sample = """{"ok":true,"series":{"id":113415,"isAdult":false},"episode":19,"comments":[
            {"source":"taizen","body":"00:03 I love this scene","parent_id":null},
            {"source":"taizen","body":"00:04 I love it","spoiler":true},
            {"source":"taizen","body":"00:05 I love it","parent_id":"other"},
            {"source":"import","body":"00:06 I love it"},
            {"source":"taizen","body":"I love it","created_at":"2026-01-01T10:30:00Z"}]}"""
        val data = json(sample)
        val matched = EnglishDanmaku.taizen(data, ep, duration)
        assertEquals(listOf(3000L), matched?.map { it.ms })
        assertEquals(CommentSource.Taizen, matched?.single()?.source)
        assertNull(EnglishDanmaku.taizen(data, ep.copy(number = 18), duration))
        assertNull(EnglishDanmaku.taizen(data, ep.copy(aniId = 1), duration))
        assertNull(EnglishDanmaku.taizen(json(sample.replace("false", "true")), ep, duration))
        assertNull(EnglishDanmaku.taizen(json("""{"status":"READY","items":[]}"""), ep, duration))
    }
}
