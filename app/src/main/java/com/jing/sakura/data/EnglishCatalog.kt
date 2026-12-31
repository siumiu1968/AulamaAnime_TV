package com.jing.sakura.data

import android.content.Context
import com.jing.sakura.http.isPublicPosterUrl
import com.jing.sakura.http.isCatalogCover
import androidx.annotation.Keep
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.Reader
import java.util.Locale

/** Display metadata only. Do not change the original IDs, history or favorite keys. */
@Keep
internal data class EnglishEntry(
    val original: String? = null,
    val year: Int? = null,
    val title: String? = null,
    val alias: String? = null,
    val summary: String? = null,
    val malId: Int? = null,
    val aniId: Int? = null,
    val episodes: Int? = null,
    val poster: String? = null
)

internal class EnglishCatalog private constructor(private val items: Map<String, EnglishEntry>) {
    // Several local providers may map to one season. Prefer the original catalogue art.
    private val byProviderIds = items.values.asSequence().filter { it.aniId != null && it.malId != null }
        .groupBy { it.aniId to it.malId }
    fun matched(ani: Int, mal: Int, year: String = ""): EnglishEntry? {
        val expected = year.toIntOrNull()
        val matches = byProviderIds[ani to mal]?.filter { expected == null || it.year == null || it.year == expected }
            ?: return null
        val best = matches.firstOrNull { it.poster?.let(::isPublicPosterUrl) == true }
            ?: matches.firstOrNull { it.poster?.let(::isCatalogCover) == true }
        val metadata = matches.firstOrNull { !it.summary.isNullOrBlank() } ?: matches.firstOrNull()
        return metadata?.copy(poster = best?.poster)
    }

    private fun key(text: String) = text.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
    private val aliases = buildMap<String, String> {
        for (entry in items.values) {
            val original = entry.original?.takeIf { it.isNotBlank() && ':' !in it } ?: continue
            val shortTitle = entry.title?.substringBefore(':')
            for (name in listOfNotNull(entry.title, entry.alias, shortTitle)) {
                val alias = key(name)
                if (alias.length < 3) continue
                // Different seasons/remakes can have identical English titles.
                val previous = get(alias)
                put(alias, if (previous == null || previous == original) original else "")
            }
        }
    }

    fun searchName(keyword: String): String = aliases[key(keyword)]?.takeIf(String::isNotBlank) ?: keyword

    fun lookup(id: String, year: String = ""): EnglishEntry? = items[id]?.takeUnless {
        val expected = year.toIntOrNull()
        expected != null && it.year != null && expected != it.year
    }

    // A name can identify multiple seasons. Only an exact catalogue ID can enable playback.
    private val byOriginal = items.values.filter { !it.original.isNullOrBlank() }.groupBy { it.original }

    fun display(id: String, year: String = "", title: String = "", summary: String = ""): EnglishEntry {
        // A native English provider has already named the season. Preserve its spelling verbatim.
        if (id.isEmpty()) return EnglishEntry(
            title = title.ifBlank { "Title unavailable" },
            summary = usableSynopsis(summary) ?: MISSING_SYNOPSIS
        )
        val entry = lookup(id, year)
        val alternative = if (entry == null && id !in items && cjk.containsMatchIn(title)) {
            byOriginal[title]?.filter { year.isBlank() || it.year == year.toIntOrNull() }
                ?.distinctBy { it.year to it.title }?.singleOrNull()
        } else null
        val localized = entry ?: alternative
        fun String?.usable() = this?.takeIf { it.isNotBlank() && !cjk.containsMatchIn(it) }
        return (entry ?: EnglishEntry()).copy(
            title = localized?.title?.takeUnless { it == id }.usable() ?: localized?.alias.usable() ?: title.usable()
                ?: "Title unavailable",
            summary = usableSynopsis(localized?.summary) ?: usableSynopsis(summary) ?: MISSING_SYNOPSIS
        )
    }

    companion object {
        private const val MISSING_SYNOPSIS = "No English synopsis available."
        internal fun usableSynopsis(text: String?): String? = text?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals(MISSING_SYNOPSIS, ignoreCase = true) && !cjk.containsMatchIn(it)
        }

        internal fun isAllowedCover(url: String) = isCatalogCover(url)
        private val cjk = Regex("[゠-ヿぁ-ゟ㐀-鿿豈-﫿]")
        val empty = EnglishCatalog(emptyMap())
        @Volatile private var loaded: EnglishCatalog? = null
        val current get() = loaded ?: empty

        internal fun read(reader: Reader): EnglishCatalog {
            val type = object : TypeToken<Map<String, EnglishEntry>>() {}.type
            val rows = Gson().fromJson<Map<String, EnglishEntry>?>(reader, type).orEmpty()
            // Only change the known stale tuple. A later catalogue revision must win.
            val fixes = mapOf(
                "2441" to (940 to 940),
                "3452" to (15061 to 15061),
                "3600" to (9213 to 9213),
                "2254" to (15963 to 15963),
                "4050" to (178754 to 59177),
                "gg:GV24951" to (209018 to 22839),
                "gg:GV6179" to (21858 to 33489),
                "gg:GV25945" to (101277 to 37433),
                "gg:GV25423" to (159831 to 54112)
            )
            return EnglishCatalog(rows.mapValues { (id, row) ->
                if (fixes[id] != (row.aniId to row.malId)) row else when (id) {
                    "2441" -> EnglishEntry(original = row.original, year = 2007, aniId = 2132, malId = 2132,
                        title = "Inukami! The Movie", episodes = 1)
                    "3452" -> EnglishEntry(original = row.original, year = 2015, aniId = 21307, malId = 15061,
                        title = "Aikatsu! 4", episodes = 26)
                    "3600" -> EnglishEntry(original = row.original, year = 2010, aniId = 10918, malId = 10918,
                        title = "Kowarekake no Orgel (Movie)", episodes = 1)
                    "2254" -> EnglishEntry(original = row.original, year = 2012, aniId = 10464, malId = 10464,
                        title = "Student Council's Discretion Level 2", episodes = 10)
                    "4050" -> EnglishEntry(original = row.original, year = 2025, aniId = 179999, malId = 59490,
                        title = "Kaiju No. 8: Hoshina's Day Off", episodes = 1)
                    "gg:GV6179" -> EnglishEntry(original = row.original, year = 2013, aniId = 14349, malId = 14349,
                        title = "Little Witch Academia", episodes = 1)
                    "gg:GV25945" -> EnglishEntry(original = row.original, year = 2018, aniId = 101478, malId = 37682,
                        title = "Okko's Inn", episodes = 1)
                    "gg:GV25423" -> EnglishEntry(original = row.original, year = row.year, title = row.title)
                    else -> EnglishEntry(original = row.original, year = 2014, aniId = 20831, malId = 22839,
                        title = "Cross Road", episodes = 1)
                }
            })
        }

        suspend fun load(context: Context): EnglishCatalog = loaded ?: withContext(Dispatchers.IO) {
            synchronized(this@Companion) {
                loaded ?: run {
                    val input = try {
                        context.assets.open("english-catalog.json")
                    } catch (_: FileNotFoundException) {
                        context.assets.open("english-sample.json")
                    }
                    input.bufferedReader().use(::read)
                }.also { loaded = it }
            }
        }
    }
}
