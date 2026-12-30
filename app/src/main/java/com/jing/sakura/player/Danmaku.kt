package com.jing.sakura.player

import com.github.houbb.opencc4j.util.ZhConverterUtil
import com.google.gson.JsonParser
import com.jing.sakura.compose.common.TvLanguage

internal enum class CommentSource(val label: String, val url: String) {
    Taizen("Comments from Taizen", "https://taizen.moe"),
    BoarChat("Comments from BoarChat", "https://boarchat.com/en/archives"),
    DanMage("Comments from DanMage", "https://www.danmage.com/")
}

internal data class Cue(
    val ms: Long, val text: String, val type: String, val rgb: Int,
    val source: CommentSource? = null, val translated: Boolean = false
)
private const val MAX_CUES = 12_000
internal fun parseDanmaku(json: String, language: TvLanguage): List<Cue> {
    return parseDanmakuItems(JsonParser.parseString(json).asJsonObject, language)
}

internal fun parseTranslationCandidates(json: String): List<Cue>? {
    val root = JsonParser.parseString(json).asJsonObject
    if (root["ok"]?.asBoolean != true || root["items"]?.isJsonArray != true) return null
    return parseDanmakuItems(root, TvLanguage.Simplified).filter { it.text.hasChineseScript() }
}

private fun parseDanmakuItems(root: com.google.gson.JsonObject, language: TvLanguage): List<Cue> {
    val rows = root.getAsJsonArray("items") ?: return emptyList()
    val cache = HashMap<String, String>()
    // The service sorts by time. Sample the full episode, including its final cue.
    val count = minOf(rows.size(), MAX_CUES)
    return (0 until count).asSequence().mapNotNull { i ->
        val row = rows[if (count == rows.size()) i else (i.toLong() * (rows.size() - 1) / (count - 1)).toInt()]
        if (!row.isJsonObject) return@mapNotNull null
        val obj = row.asJsonObject
        fun field(name: String) = obj.get(name)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val time = field("time").toDoubleOrNull()?.takeIf { it in 0.0..86400.0 } ?: return@mapNotNull null
        val body = field("content").trim().replace('\n',' ').replace('\r',' ').take(80)
        if (body.isBlank()) return@mapNotNull null
        val color = field("color").removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)
        val text = if (language == TvLanguage.Simplified) body else cache.getOrPut(body) {
            localizeDanmaku(body, language)
        }
        Cue((time*1000).toLong(), text, field("type"), color ?: 0xffffff)
    }.sortedBy { it.ms }.toList()
}

// Run on the episode loader, never inside the player's drawing loop. Match the web
// reader's kana exclusion so a Japanese message keeps its spelling.
internal fun localizeDanmaku(text: String, language: TvLanguage): String {
    if (language == TvLanguage.Simplified || text.none { it in '\u3400'..'\u9fff' } ||
        text.any { it in '\u3040'..'\u30ff' || it in '\u31f0'..'\u31ff' }) return text
    val variants = if (language == TvLanguage.Cantonese) hongKong else taiwan
    val traditional = ZhConverterUtil.toTraditional(text)
    return buildString(traditional.length) {
        var i = 0
        while (i < traditional.length) {
            val c = traditional[i]
            // Some feeds arrive pre-converted. Correct the check-in phrase only, never a
            // standalone 籤 or 纖 (e.g. 抽籤到我, 光纖到戶).
            if (c in "籤籖纖" && isCheckIn(traditional, i)) {
                append('簽')
                i++
                continue
            }
            val match = variants[c]?.firstOrNull { traditional.startsWith(it.first, i) }
            append(match?.second ?: c)
            i += match?.first?.length ?: 1
        }
    }
}

private val checkInSuffix = Regex("""[ \u3000]*(?:個[ \u3000]*)?到""")

private fun isCheckIn(text: String, index: Int): Boolean {
    if (!checkInSuffix.matchesAt(text, index + 1)) return false
    val previous = text.getOrNull(index - 1) ?: return true
    return previous !in '\u3400'..'\u9fff' || previous in "來我先也再補首集話年天日月號點分秒到" ||
        text.startsWith("打卡", index - 2) || text.startsWith("個到", index + 1)
}

private val hongKong by lazy { regionalVariants("HK") }
private val taiwan by lazy { regionalVariants("TW") }

private fun regionalVariants(region: String): Map<Char, List<Pair<String, String>>> {
    val stream = Cue::class.java.getResourceAsStream("/opencc/$region.txt") ?: return emptyMap()
    return stream.bufferedReader().useLines { rows ->
        rows.map { it.substringBefore(' ') to it.substringAfter(' ') }
            .sortedByDescending { it.first.length }
            .groupBy { it.first.first() }
    }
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
