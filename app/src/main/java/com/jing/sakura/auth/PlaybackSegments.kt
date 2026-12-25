package com.jing.sakura.auth

import com.google.gson.JsonParser
import kotlin.math.roundToLong

data class PlaybackSegments(
    val introStartMs: Long? = null,
    val introEndMs: Long? = null,
    val outroStartMs: Long? = null,
    val outroEndMs: Long? = null,
    val outroAction: String = "skip",
    val offsetMs: Long = 0L
)

object PlaybackSegmentsParser {
    fun parse(body: String): PlaybackSegments? {
        return runCatching {
            val root = JsonParser.parseString(body).asJsonObject
            val item = root.getAsJsonObject("item")
            val editor = root.get("editor")?.takeIf { it.isJsonObject }?.asJsonObject
            val offsetSeconds = editor?.get("resolvedOffsetSeconds")?.takeUnless { it.isJsonNull }?.asDouble
                ?: item.get("resolvedSegmentOffsetSeconds")?.takeUnless { it.isJsonNull }?.asDouble
                ?: item.get("segmentOffsetSeconds")?.takeUnless { it.isJsonNull }?.asDouble
                ?: 0.0
            PlaybackSegments(
                introStartMs = secondsToMs(item.get("introStart")?.takeUnless { it.isJsonNull }?.asDouble),
                introEndMs = secondsToMs(item.get("introEnd")?.takeUnless { it.isJsonNull }?.asDouble),
                outroStartMs = secondsToMs(item.get("outroStart")?.takeUnless { it.isJsonNull }?.asDouble),
                outroEndMs = secondsToMs(item.get("outroEnd")?.takeUnless { it.isJsonNull }?.asDouble),
                outroAction = item.get("outroAction")?.takeUnless { it.isJsonNull }?.asString
                    ?.takeIf { it == "next" }
                    ?: "skip",
                offsetMs = signedSecondsToMs(offsetSeconds)
            )
        }.getOrNull()
    }

    private fun secondsToMs(seconds: Double?): Long? = seconds
        ?.takeIf { it.isFinite() && it >= 0.0 }
        ?.let { (it * 1000.0).toLong() }

    private fun signedSecondsToMs(seconds: Double?): Long = seconds
        ?.takeIf { it.isFinite() }
        ?.let { (it * 1000.0).roundToLong() }
        ?: 0L
}
