package com.jing.sakura.player

// Episode IDs contain only the two public media identifiers, optional server slot, and a
// season-relative episode number. Never persist temporary media URLs in history or the detail cache.
internal data class EnglishEpisode(
    val aniId: Int,
    val malId: Int,
    val number: Int,
    val dub: Boolean = false,
    val server: Int = 1
) {
    val showId get() = "en:$aniId:$malId"
    val id get() = "en$server${if (dub) "d" else ""}:$aniId:$malId:$number"
    // High School DxD Hero has 12 regular episodes. Only the second line
    // carries Life 0. Keep stored IDs in the original provider's numbering.
    val hasBackupPrologue get() = aniId == 97767 && malId == 34281

    // These backup playlists join adjacent shorts. A minute in a double bill
    // is not a position in the identically numbered standalone short.
    val backupDoubleBills: Int get() = when {
        aniId == 750 && malId == 750 -> 6
        aniId == 127149 && malId == 44248 -> 2
        aniId == 18661 && malId == 18661 -> 1
        else -> 0
    }

    fun subtitleOn(line: Int): EnglishEpisode? {
        if (line !in 1..2 || server !in 1..2 || number < 1) return null
        if (backupDoubleBills > 0 && (server != line || (line == 2 && number > backupDoubleBills))) return null
        val regular = if (hasBackupPrologue && server == 2) number - 1 else number
        if (hasBackupPrologue && (regular !in 0..12 || (regular == 0 && line == 1))) return null
        val slot = if (hasBackupPrologue && line == 2) regular + 1 else regular
        return copy(number = slot, server = line, dub = false)
    }

    // Legacy history keys may include "d". They must never request an unsubtitled stream.
    fun hlsInfo(): String =
        "https://vipstreams.pk/api/anime/hls?id=$aniId&ep=$number&type=sub"
    fun settlarBootstrap(): String =
        "https://anipm.pk/api/anime/playback-bootstrap/anilist/$aniId?ep=$number&lang=sub&routes=e4"
}

internal object EnglishStream {
    /** Sentinel indicating subtitles are embedded natively in the HLS master playlist. */
    const val EMBEDDED_CAPTIONS = "urn:aulama:captions:embedded"

    private val key = Regex("""en([12])(d?):([1-9][0-9]{0,8}):([1-9][0-9]{0,8}):([1-9][0-9]{0,3})""")
    fun decode(id: String): EnglishEpisode? = key.matchEntire(id)?.destructured?.let { (srv, dubFlag, ani, mal, ep) ->
        EnglishEpisode(ani.toInt(), mal.toInt(), ep.toInt(), dubFlag == "d", srv.toInt())
    }
}
