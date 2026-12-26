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
