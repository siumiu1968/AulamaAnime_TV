package com.jing.sakura.repo

import com.google.gson.JsonObject
import com.jing.sakura.player.EnglishEpisode

/** Explicit contradictions and holes in a returned episode package are never playable. */
internal object EnglishRouteCheck {
    private fun JsonObject.field(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.agrees(key: String, expected: String) =
        !has(key) || field(key) == expected
    private fun JsonObject.child(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    fun valid(response: JsonObject, episode: EnglishEpisode, bootstrap: Boolean, editions: EnglishEditions? = null): Boolean {
        val ani = episode.aniId.toString()
        val mal = episode.malId.toString()
        val number = episode.number.toString()
        val language = if (episode.dub) "dub" else "sub"
        if (!response.agrees("anilistId", ani) || !response.agrees("malId", mal) ||
            !response.agrees("episode", number) || !response.agrees("ep", number) ||
            !response.agrees("effectiveLanguage", language) || !response.agrees("language", language)) return false
        if (response.field("source") == "anilist" && !response.agrees("id", ani)) return false
        if (!bootstrap) return true
        if (!response.agrees("source", "anilist") || !response.agrees("id", ani)) return false
        val core = response.child("core") ?: return false
        if (core.field("anilistId") != ani) return false
        // A catalogue with no secondary ID needs both our independent episode mapping
        // and the provider's exact AniList episode key. Never ignore an ID disagreement.
        val missingMal = core.get("malId")?.isJsonNull == true
        if (missingMal) {
            if (!EnglishEditions.shared(episode) && editions?.indexed(episode) != true) return false
        } else if (!core.agrees("malId", mal)) return false
        val requireKey = missingMal || EnglishEditions.requiresEditionKey(episode)
        if (requireKey && response.field("episode") != number) return false
        var verifiedKey = false
        for (key in listOf("anipmPackages", "packages")) {
            if (!response.has(key)) continue
            val pack = response.child(key) ?: return false
            if (!pack.agrees("anilistId", ani)) return false
            if (!pack.has("episodes")) continue
            val row = pack.child("episodes")?.child(number) ?: return false
            val expected = "a${ani}e$number"
            if (!row.agrees("key", expected) || row.field(language) != "true") return false
            if (row.field("key") == expected) verifiedKey = true
        }
        return !requireKey || verifiedKey
    }
}
