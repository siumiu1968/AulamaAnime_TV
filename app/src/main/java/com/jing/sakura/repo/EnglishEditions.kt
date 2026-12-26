package com.jing.sakura.repo

import android.content.Context
import com.google.gson.JsonParser
import com.jing.sakura.player.EnglishEpisode
import java.io.IOException
import java.io.Reader
import java.text.Normalizer
import java.util.Locale

/** A lookup key can identify several parts. Only an exact episode binding can load comments. */
internal class EnglishEditions private constructor(
    private val names: Map<String, Set<Pair<Int, Int>>>,
    private val episodes: Map<Pair<Int, Int>, List<Int>>
) {
    fun matches(title: String): Set<Pair<Int, Int>> = names[key(title)].orEmpty()

    fun commentId(episode: EnglishEpisode, count: Int): Int? =
        episodes[episode.aniId to episode.malId]?.takeIf { it.size == count }
            ?.getOrNull(episode.number - 1)?.takeIf { it > 0 }

    companion object {
        private fun key(title: String) = Normalizer.normalize(title, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)

        // The two Final Chapters have separate AniList entries and share a single MAL
        // collection. Keep the viewer's history on Special 2, even on a combined server.
        fun malFor(ani: Int, mal: Int?, format: String, count: Int): Int? =
            mal ?: when {
                ani == 162314 && format == "SPECIAL" && count == 1 -> 51535
                // MAL lists the 18 original Ranma episodes and 143 Nettou Hen episodes together.
                ani == 149939 && format == "TV" && count == 143 -> 210
                else -> null
            }

        // The catalogue counts individual segments. The streams contain complete broadcasts.
        fun streamCount(ani: Int?, mal: Int?, count: Int): Int = when {
            ani == 21804 && mal == 33255 && count == 120 -> 24
            ani == 144676 && mal == 50955 && count == 60 -> 12
            ani == 1689 && mal == 1689 && count == 3 -> 1
            else -> count
        }

        fun playback(episode: EnglishEpisode): EnglishEpisode? = when (episode.showId) {
            "en:162314:51535" -> if (episode.number == 1) episode.copy(aniId = 146984, number = 2) else null
            "en:146984:51535" -> episode.takeIf { it.number == 1 }
            "en:149939:210" -> episode.takeIf { it.number in 1..143 }
            "en:210:210" -> episode.takeIf { it.number in 1..18 }
            "en:21804:33255" -> episode.takeIf { it.number in 1..24 }
            "en:144676:50955" -> episode.takeIf { it.number in 1..12 }
            "en:1689:1689" -> episode.takeIf { it.number == 1 }
            else -> episode
        }

        // The standalone cut is also keyed as a one-episode special by the secondary provider.
        fun standalone(episode: EnglishEpisode): EnglishEpisode? =
            if (episode.showId == "en:146984:51535" && episode.number == 2 && episode.server == 2)
                episode.copy(aniId = 162314, number = 1) else null

        fun read(reader: Reader): EnglishEditions {
            val names = mutableMapOf<String, MutableSet<Pair<Int, Int>>>()
            val episodes = mutableMapOf<Pair<Int, Int>, List<Int>>()
            val seen = mutableSetOf<Pair<Int, Int>>()
            for (element in JsonParser.parseReader(reader).asJsonArray) {
                val row = element.asJsonArray
                val pair = row[0].asInt to row[1].asInt
                require(pair.first > 0 && pair.second > 0 && seen.add(pair))
                val ids = row[2].asJsonArray.map { it.asInt }
                require(ids.size <= 9999 && ids.all { it > 0 } && ids.distinct().size == ids.size)
                if (ids.isNotEmpty()) episodes[pair] = ids
                for (name in row[3].asJsonArray) {
                    val alias = key(name.asString)
                    if (alias.isNotEmpty()) names.getOrPut(alias) { linkedSetOf() }.add(pair)
                }
            }
            return EnglishEditions(names, episodes)
        }

        @Volatile private var loaded: EnglishEditions? = null
        fun load(context: Context): EnglishEditions = loaded ?: synchronized(this) {
            loaded ?: try {
                context.assets.open("english-editions.json").bufferedReader().use(::read)
            } catch (_: IOException) {
                EnglishEditions(emptyMap(), emptyMap())
            } catch (_: RuntimeException) {
                EnglishEditions(emptyMap(), emptyMap())
            }.also { loaded = it }
        }
    }
}
