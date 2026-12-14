package com.jing.sakura.player

import com.jing.sakura.compose.common.TvLanguage

import org.junit.Assert.assertEquals
import org.junit.Test

class DanmakuTest {
    @Test fun sortsValidRowsAndFindsFirstMessageAfterSeek() {
        val cues = parseDanmaku("""{"items":[null,{},{"content":"  ","time":1},
            {"time":2.5,"content":"B","type":"bottom","color":"#ff4e8b"},
            {"time":-1,"content":"early"},{"time":"1.25","content":" A "},
            {"time":2.5,"content":"C","type":"top"}]}""", TvLanguage.Traditional)
        assertEquals(listOf("A","B","C"), cues.map { it.text })
        assertEquals(0xff4e8b, cues[1].rgb)
        assertEquals(1250L, cues[0].ms)
        assertEquals(0, firstCue(cues,0))
        assertEquals(1, firstCue(cues,2500))
        assertEquals(3, firstCue(cues,2501))
    }

    @Test fun localizesMixedCommentsOnceWithoutChangingPlaybackData() {
        val json = """{"items":[{"time":1.125,"content":"里面的台词真好听","type":"top","color":"#e81e63"},
          {"time":3,"content":"这个画面太帅了"},{"time":4,"content":"この动画が好き"},
          {"time":5,"content":"GG! 😺"},{"time":6,"content":"里面的台词真好听"}]}"""
        val variants = mapOf(
            TvLanguage.Cantonese to "裏面的台詞真好聽",
            TvLanguage.Traditional to "裡面的臺詞真好聽",
            TvLanguage.Simplified to "里面的台词真好听"
        )
        for ((language, first) in variants) {
            val cues = parseDanmaku(json, language)
            assertEquals(Cue(1125L, first, "top", 0xe81e63), cues.first())
            assertEquals(if (language == TvLanguage.Simplified) "这个画面太帅了" else "這個畫面太帥了", cues[1].text)
            assertEquals("この动画が好き", cues[2].text)
            assertEquals("GG! 😺", cues[3].text)
            assertEquals(first, cues.last().text)
        }
    }
}
