package com.jing.sakura.player

// Episode IDs contain only the two public media identifiers and a season-relative
// episode number. Never persist temporary media URLs in history or the detail cache.
internal data class EnglishEpisode(val aniId: Int, val malId: Int, val number: Int, val dub: Boolean = false) {
    val showId get() = "en:$aniId:$malId"
    val id get() = (if (dub) "en1d:" else "en1:") + "$aniId:$malId:$number"
    private val audio get() = if (dub) "dub" else "sub"
    fun manifest(server: String): String =
        "https://api.aniflow.cc/meu8/mal/$malId/$number/$audio?server=$server"
    fun hlsInfo(type: String = audio): String =
        "https://vipstreams.pk/api/anime/hls?id=$aniId&ep=$number&type=$type"
    val captions get() = hlsInfo("sub")
}

internal object EnglishStream {
    private val key = Regex("""en1d?:([1-9][0-9]{0,8}):([1-9][0-9]{0,8}):([1-9][0-9]{0,3})""")
    fun decode(id: String): EnglishEpisode? = key.matchEntire(id)?.destructured?.let { (ani, mal, ep) ->
        EnglishEpisode(ani.toInt(), mal.toInt(), ep.toInt(), id.startsWith("en1d:"))
    }
}
