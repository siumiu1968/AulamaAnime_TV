package com.jing.sakura.player

import com.google.gson.JsonObject
import com.jing.sakura.repo.EnglishEditions
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/** Map each local edition to the episode's public Crunchyroll page, never its array index. */
internal object CrunchyrollEpisodes {
    private val slug = Regex("[a-z0-9][a-z0-9-]{0,200}")
    private val contentId = Regex("[A-Za-z0-9]{6,20}")
    private val episodeNumber = Regex("""^Episode 0*([1-9]\d{0,3}) - (.+)$""")
    private val multipleDashes = Regex("-+")
    private val alternate = Regex("""\b(dub(?:bed)?|recap special|director's cut)\b""", RegexOption.IGNORE_CASE)

    private fun JsonObject.field(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.rows(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { it.takeIf { row -> row.isJsonObject }?.asJsonObject }
        ?.filter { it.field("site") == "Crunchyroll" }.orEmpty()

    // Inspect catalogue links as identifiers only. Never fetch a URL supplied by an episode.
    private fun link(row: JsonObject, watch: Boolean): HttpUrl? {
        val url = row.field("url")?.toHttpUrlOrNull() ?: return null
        if (url.host !in setOf("www.crunchyroll.com", "crunchyroll.com") ||
            url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        val path = url.pathSegments.dropLastWhile { it.isEmpty() }
        if (watch || path.size != 1) {
            if (path.size != 3 || path[0] != (if (watch) "watch" else "series") ||
                !contentId.matches(path[1])) return null
        }
        return url.takeIf { path.lastOrNull()?.matches(slug) == true }
    }

    // These archived S1 discussions predate the new English episode titles.
    // The season, both catalogue IDs, the service and the episode number must all agree.
    private val titanSeasonOne = listOf(
        "to-you-in-2000-years---the-fall-of-shiganshina-part-1",
        "that-day---the-fall-of-shiganshina-part-2",
        "a-dim-light-amid-despair---humanitys-comeback-part-1",
        "the-night-of-the-closing-ceremony---humanitys-comeback-part-2",
        "first-battle---the-struggle-for-trost-part-1",
        "the-world-the-girl-saw---the-struggle-for-trost-part-2",
        "small-blade---the-struggle-for-trost-part-3",
        "i-can-hear-his-heartbeat---the-struggle-for-trost-part-4",
        "whereabouts-of-his-left-arm---the-struggle-for-trost-part-5",
        "response---the-struggle-for-trost-part-6",
        "idol---the-struggle-for-trost-part-7",
        "wound---the-struggle-for-trost-part-8",
        "primal-desire---the-struggle-for-trost-part-9",
        "cant-look-into-his-eyes-yet---eve-of-the-counterattack-part-1",
        "special-operations-squad---eve-of-the-counterattack-part-2",
        "what-needs-to-be-done-now---eve-of-the-counterattack-part-3",
        "female-titan---the-57th-exterior-scouting-mission-part-1",
        "forest-of-giant-trees---the-57th-exterior-scouting-mission-part-2",
        "bite---the-57th-exterior-scouting-mission-part-3",
        "erwin-smith---the-57th-exterior-scouting-mission-part-4",
        "crushing-blow---the-57th-exterior-scouting-mission-part-5",
        "the-defeated---the-57th-exterior-scouting-mission-part-6",
        "smile---assault-on-stohess-part-1",
        "mercy---assault-on-stohess-part-2",
        "wall---assault-on-stohess-part-3"
    )

    // The catalogue currently lists S2 numbers (13–17) under S1. Use only the
    // verified watch paths from the public S1 episode pages for this exact edition.
    private val dandadanSeasonOne = listOf(
        "G0DUMG92V/thats-how-love-starts-ya-know",
        "G14UVQMJN/thats-a-space-alien-aint-it",
        "GMKUE9W13/its-a-granny-vs-granny-clash",
        "G9DU9ZD0D/kicking-turbo-grannys-ass",
        "GG1UXWDJP/like-where-are-your-balls",
        "GEVUWJ739/a-dangerous-woman-arrives",
        "GQJUM0NJW/to-a-kinder-world",
        "G8WU7VVMV/ive-got-this-funny-feeling",
        "G50UMNZD5/merge-serpo-dover-demon-nessie",
        "GMKUEMX7X/have-you-ever-seen-a-cattle-mutilation",
        "GJWUQ72GN/first-love",
        "G0DUMWEM8/lets-go-to-the-cursed-house"
    )

    // These watch IDs were also listed under other seasons with identical episode numbers.
    // Index by the service's immutable ID; series slugs and display titles can change.
    private val verifiedEpisodes = buildMap<String, EnglishEpisode> {
        fun season(ani: Int, mal: Int, vararg ids: String) {
            ids.forEachIndexed { index, id -> put(id, EnglishEpisode(ani, mal, index + 1)) }
        }
        // FLCL Alternative
        season(21748, 35842,
            "GR3K37MVR", "GY24V1E5R", "GYZJ02DDR", "GRQWNKQPR", "G6W45Z2KR", "GY0XK1G26"
        )
        // Shugo Chara! S1
        season(2923, 2923,
            "GY8VJZ9WY", "GRDQ4E1KY", "G65VEZ5K6", "GYGGPX3PY", "GYE5P7N9R", "GR9PJZ4W6",
            "GR490DZ86", "GRJQ2J54Y", "GRK5P2G76", "GYVNX2056", "GRP812KKR", "G68VJ82W6",
            "GYDQ4Z0K6", "GR5VE82KR", "G6GGPDNP6", "G6E5P3E9Y", "GY9PJ8GWR", "GY490828R",
            "GYJQ2D746", "GYK5PWD7R", "G6VNXP95R", "GYP8197KY", "GR8VJ8WWR", "G6DQ4Z9KR",
            "GY5VE80KY", "GRGGPD1PR", "GRE5P3V96", "G69PJ8DWY", "G64908V8Y", "G6JQ2DW4R",
            "G6K5PW97Y", "GRVNXPW5Y", "G6P819WK6", "GY8VJ8VWY", "GRDQ4ZQKY", "G65VE8VK6",
            "GYGGPDGPY", "GYE5P359R", "GR9PJ8PW6", "GR4908986", "GRJQ2DQ4Y", "GY5VE8VDY",
            "GRGGPDGER", "GRE5P35N6", "G69PJ8VDY", "G64908PPY", "G6JQ2D0VR", "G6K5PWEPY",
            "GRVNXPDZY", "G6P8195G6", "GY8VJ8D8Y"
        )
        // Sound! Euphonium S3
        season(109731, 39894,
            "GWDU82VME", "GG1U2JW5N", "G0DUN2GW2", "GEVUZ7JQJ", "G7PU47PD2", "G9DUE0Z22",
            "GX9UQE14Q", "G4VUQ5K7W", "G14U47QP5", "GJWU2WN1D", "GN7UDMXJ8", "GK9U3EVN7",
            "GMKUX193Z"
        )
    }

    internal class Match(val watchKey: String, val threadIds: List<String>)

    internal fun match(media: JsonObject, episode: EnglishEpisode): Match? {
        if (episode.dub || episode.number < 1 || !EnglishEditions.sharesTimeline(episode) ||
            media.field("id")?.toIntOrNull() != episode.aniId ||
            media.field("isAdult") != "false") return null
        if (media.field("idMal")?.toIntOrNull() != episode.malId &&
            !(EnglishEditions.shared(episode) && media.get("idMal")?.isJsonNull == true)) return null
        val count = media.field("episodes")?.toIntOrNull()
        if (count != null && episode.number > count) return null
        val series = media.rows("externalLinks").mapNotNull { row ->
            link(row, false)?.pathSegments?.lastOrNull { it.isNotEmpty() }
        }.distinct().singleOrNull()
        val rows = media.rows("streamingEpisodes")
        val candidates = rows.mapNotNull { row ->
            val match = episodeNumber.matchEntire(row.field("title").orEmpty()) ?: return@mapNotNull null
            if (match.groupValues[1].toIntOrNull() != episode.number) return@mapNotNull null
            match.groupValues[2] to (link(row, true) ?: return@mapNotNull null)
        }
        if (candidates.isEmpty() && episode.aniId == 171018 && episode.malId == 57334 &&
            count == 12 && series == "dan-da-dan") {
            val path = dandadanSeasonOne[episode.number - 1]
            return Match(path, listOf(series + "__" + path.substringAfter('/')))
        }
        val (name, watch) = candidates.singleOrNull() ?: return null
        val paths = watch.pathSegments
        val canonical = paths[2]
        val verified = verifiedEpisodes[paths[1]]
        if (verified != null && verified != episode.copy(server = 1)) return null
        if (alternate.containsMatchIn(name)) return null
        val matches = rows.count {
            val other = link(it, true)?.pathSegments
            other != null && (other[1] == paths[1] || other[2] == canonical)
        }
        if (matches != 1) return null
        val watchKey = paths[1] + "/" + canonical
        if (series == null) return Match(watchKey, emptyList())
        val archived = when {
            episode.aniId == 16498 && episode.malId == 16498 && series == "attack-on-titan" && count == 25 ->
                titanSeasonOne.getOrNull(episode.number - 1)
            else -> name.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' || it == ' ' || it == '-' }
                .replace(' ', '-').takeIf {
                    slug.matches(it) && it.replace(multipleDashes, "-") == canonical.replace(multipleDashes, "-")
                }
        }
        return Match(watchKey, listOfNotNull(archived, canonical).distinct().map { series + "__" + it })
    }
}
