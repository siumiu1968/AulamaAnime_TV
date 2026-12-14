package com.jing.sakura.player

import com.google.gson.JsonParser

internal data class Cue(val ms: Long, val text: String, val type: String, val rgb: Int)
internal fun parseDanmaku(json: String): List<Cue> {
    val rows = JsonParser.parseString(json).asJsonObject.getAsJsonArray("items") ?: return emptyList()
    return rows.asSequence().take(12000).mapNotNull { row ->
        if (!row.isJsonObject) return@mapNotNull null
        val obj = row.asJsonObject
        fun field(name: String) = obj.get(name)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val time = field("time").toDoubleOrNull()?.takeIf { it in 0.0..86400.0 } ?: return@mapNotNull null
        val body = field("content").trim().replace('\n',' ').replace('\r',' ').take(80)
        if (body.isBlank()) return@mapNotNull null
        val color = field("color").removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)
        Cue((time*1000).toLong(), body, field("type"), color ?: 0xffffff)
    }.sortedBy { it.ms }.toList()
}

internal fun firstCue(rows: List<Cue>, start: Long): Int {
    var lo = 0
    var hi = rows.size
    while (lo < hi) {
        val mid = (lo+hi) ushr 1
        if (rows[mid].ms < start) lo = mid+1 else hi = mid
    }
    return lo
}
