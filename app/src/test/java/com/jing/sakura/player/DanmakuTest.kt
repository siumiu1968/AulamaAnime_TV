package com.jing.sakura.player

import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.repo.CycaniSource
import okhttp3.OkHttpClient
import okio.ByteString.Companion.encodeUtf8

import org.junit.Assert.assertEquals
import org.junit.Test

class DanmakuTest {
    @Test fun episodeRouteUsesThePlaybackLineIndependentOfDisplayLanguage() {
        val source = CycaniSource(OkHttpClient())
        fun route(json: String) = source.danmakuRoute("cycapi:" + json.encodeUtf8().base64())
        assertEquals("cycani" to "52391", route("""{"ws":"52391"}"""))
        assertEquals("girigiri_chs" to null, route("""{"xp":"girigiri_chs","xi":2,"ws":"52391"}"""))
        assertEquals("xifan" to null, route("""{"xp":"xifan","xi":1}"""))
        assertEquals("sakura" to null, route("""{"xp":"sakura","xi":5}"""))
        assertEquals("cycani" to null, route("""{"ws":"https://example.test","xp":"bad"}"""))
        assertEquals("cycani" to null, source.danmakuRoute("cycapi:!"))
    }
    @Test fun busyEpisodeRetainsTheEndingWithinTheMemoryLimit() {
        val json = (0..16_546).joinToString(",", """{"items":[""", "]}") { """{"time":$it,"content":"abc"}""" }
        val cues = parseDanmaku(json, TvLanguage.Cantonese)
        assertEquals(12_000, cues.size)
        assertEquals(0L, cues.first().ms)
        assertEquals(16_546_000L, cues.last().ms)
    }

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

    @Test fun checkInsHandleSimplifiedAndPreconvertedCommentsWithoutChangingOtherWords() {
        for (language in listOf(TvLanguage.Cantonese, TvLanguage.Traditional)) {
            val comments = listOf("签到", "簽到", "籤到", "纖到", "籖到", "纤到", "2026年籤到！",
                "打卡纖到", "我来签个到", "第3集 籤 到", "每日签到+1", "籤到籤到")
            val expected = listOf("簽到", "簽到", "簽到", "簽到", "簽到", "簽到", "2026年簽到！",
                "打卡簽到", "我來簽個到", "第3集 簽 到", "每日簽到+1", "簽到簽到")
            assertEquals(expected, comments.map { localizeDanmaku(it, language) })
            val unchanged = "抽籤到我了，書籤到了，標籤到期，光纖到戶，纖維，纖細"
            val regional = if (language == TvLanguage.Cantonese) unchanged.replace('戶', '户') else unchanged
            assertEquals(regional, localizeDanmaku(unchanged, language))
            assertEquals("籤到かな", localizeDanmaku("籤到かな", language))
        }
        assertEquals("签到，籤到", localizeDanmaku("签到，籤到", TvLanguage.Simplified))
    }
}
