package com.jing.sakura.auth

import com.google.gson.JsonParser
import com.jing.sakura.player.EnglishStream
import com.jing.sakura.repo.CycaniSource
import com.jing.sakura.repo.EnglishSource
import okio.ByteString.Companion.decodeBase64

internal data class HistoryRoute(val provider: String, val section: String? = null)

/** Read only a verified provider or web section. A category or line name is not a provider ID. */
internal fun historyRoute(animeId: String, episodeId: String, index: Int): HistoryRoute? {
    if (EnglishSource.pair(animeId) != null) {
        val saved = EnglishStream.decode(episodeId)?.takeIf { it.showId == animeId } ?: return null
        return HistoryRoute("en${saved.server}")
    }
    if (!episodeId.startsWith("cycapi:") || index !in 0..9999) return null
    return runCatching {
        val raw = episodeId.substringAfter(':').decodeBase64()?.utf8() ?: return null
        val data = JsonParser.parseString(raw).asJsonObject
        val provider = data["xp"]?.asString.orEmpty()
        if (provider.isNotEmpty()) {
            if (provider !in PlaybackProviderParser.EXTERNAL_PROVIDERS ||
                data["xa"]?.asString != animeId || data["xi"]?.asString?.toIntOrNull() != index) return null
            HistoryRoute(provider)
        } else {
            val section = data["ws"]?.asString?.takeIf { it.matches(Regex("[0-9]{1,12}")) } ?: return null
            HistoryRoute(CycaniSource.SOURCE_ID, section)
        }
    }.getOrNull()
}
