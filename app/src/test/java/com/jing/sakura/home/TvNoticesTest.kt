package com.jing.sakura.home

import org.junit.Assert.assertEquals
import org.junit.Test

class TvNoticesTest {
    @Test fun excludesExpiredMalformedAndDuplicateNotices() {
        val items = readTvNotices("""{"items":[{},{"id":"1","title":"A","body":"One","until":100},
          {"id":"2","title":"B","body":"Two","until":101},{"id":"2","title":"B","body":"Two","until":0},
          {"id":"3","title":"C","body":"Three","until":0}]}""", 100)
        assertEquals(listOf("2","3"), items.map { it.id })
    }
}
