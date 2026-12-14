package com.jing.sakura.home

import com.google.gson.JsonParser

internal data class TvNotice(val id: String, val title: String, val body: String, val until: Long)
internal fun readTvNotices(json: String, now: Long): List<TvNotice> {
    val payload = JsonParser.parseString(json).asJsonObject.getAsJsonArray("items") ?: return emptyList()
    return payload.asSequence().take(8).mapNotNull { item ->
        if (!item.isJsonObject) return@mapNotNull null
        fun read(name: String) = item.asJsonObject[name]?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        val id = read("id")
        val title = read("title")
        val text = read("body")
        val until = read("until").toLongOrNull() ?: return@mapNotNull null
        if (id.isBlank() || id.length > 128 || title.isBlank() || text.isBlank() || (until != 0L && until <= now)) null
        else TvNotice(id,title.take(160),text.take(8000),until)
    }.distinctBy { it.id }.toList()
}
