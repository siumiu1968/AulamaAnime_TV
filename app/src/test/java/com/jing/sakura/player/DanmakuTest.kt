package com.jing.sakura.player

import org.junit.Assert.assertEquals
import org.junit.Test

class DanmakuTest {
    @Test fun sortsValidRowsAndFindsFirstMessageAfterSeek() {
        val cues = parseDanmaku("""{"items":[null,{},{"content":"  ","time":1},
            {"time":2.5,"content":"B","type":"bottom","color":"#ff4e8b"},
            {"time":-1,"content":"early"},{"time":"1.25","content":" A "},
            {"time":2.5,"content":"C","type":"top"}]}""")
        assertEquals(listOf("A","B","C"), cues.map { it.text })
        assertEquals(0xff4e8b, cues[1].rgb)
        assertEquals(1250L, cues[0].ms)
        assertEquals(0, firstCue(cues,0))
        assertEquals(1, firstCue(cues,2500))
        assertEquals(3, firstCue(cues,2501))
    }
}
