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
    private val audio get() = if (dub) "dub" else "sub"
    fun manifest(serverName: String): String =
        "https://api.aniflow.cc/meu8/mal/$malId/$number/$audio?server=$serverName"
    fun hlsInfo(type: String = audio): String =
        "https://vipstreams.pk/api/anime/hls?id=$aniId&ep=$number&type=$type"
    fun settlarBootstrap(type: String = audio): String =
        "https://anipm.pk/api/anime/playback-bootstrap/anilist/$aniId?ep=$number&lang=$type&routes=e4"
    val aniZipMappings get() = "https://api.ani.zip/mappings?anilist_id=$aniId"
    val captions get() = hlsInfo("sub")
}

internal object EnglishStream {
    /** Sentinel indicating subtitles are embedded natively in the HLS master playlist. */
    const val EMBEDDED_CAPTIONS = "urn:aulama:captions:embedded"

    private val key = Regex("""en([12])(d?):([1-9][0-9]{0,8}):([1-9][0-9]{0,8}):([1-9][0-9]{0,3})""")
    fun decode(id: String): EnglishEpisode? = key.matchEntire(id)?.destructured?.let { (srv, dubFlag, ani, mal, ep) ->
        EnglishEpisode(ani.toInt(), mal.toInt(), ep.toInt(), dubFlag == "d", srv.toInt())
    }
}
