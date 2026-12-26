package com.jing.sakura.repo

import android.content.Context
import com.google.gson.JsonParser
import com.jing.sakura.player.EnglishEpisode
import com.jing.sakura.player.EnglishStream
import java.io.IOException
import java.io.Reader
import java.text.Normalizer
import java.util.Locale

/** Chinese catalogue references identify editions and episodes, never English comments. */
internal class EnglishEditions private constructor(
    private val names: Map<String, Set<Pair<Int, Int>>>,
    private val episodes: Map<Pair<Int, Int>, List<Int>>
) {
    fun matches(title: String): Set<Pair<Int, Int>> = names[key(title)].orEmpty()

    private fun catalogueSlot(episode: EnglishEpisode) =
        if (episode.hasBackupPrologue) episode.subtitleOn(2)?.number ?: 0 else episode.number

    fun indexed(episode: EnglishEpisode): Boolean =
        episodes[episode.aniId to episode.malId]?.getOrNull(catalogueSlot(episode) - 1) != null

    fun catalogueEpisodeId(episode: EnglishEpisode, count: Int): Int? =
        episodes[episode.aniId to episode.malId]?.takeIf { it.size == count }
            ?.getOrNull(catalogueSlot(episode) - 1)?.takeIf { it > 0 }

    companion object {
        private fun key(title: String) = Normalizer.normalize(title, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)

        // These exact AniList seasons are separate parts of one MAL collection.
        // A shared MAL ID identifies the collection, never the playback offset.
        private data class Part(
            val mal: Int, val size: Int, val format: String = "TV",
            val combinedId: Int? = null, val offset: Int = 0
        )
        private val parts = mapOf(
            162314 to Part(51535, 1, "SPECIAL", 146984, 1), // Final Chapters 2
            148179 to Part(48624, 1, "MOVIE", 132232, 1), // Penguindrum: I Love You
            171099 to Part(55357, 1, "MOVIE", 165253, 1), // Bocchi the Rock! Re:Re:
            114721 to Part(40438, 6, "ONA", 111964, 6), // OBSOLETE Part II
            108339 to Part(1520, 2, "OVA", 1520, 10), // Black Jack FINAL
            98542 to Part(32717, 50, "TV", 21648, 50), // Aikatsu Stars! year two
            129608 to Part(567, 13, "TV", 567, 13), // The Big O II
            118168 to Part(37980, 12, "ONA", 104187, 24), // Welcome to the JAPARI PARK 2
            129595 to Part(1935, 1, "OVA", 1935, 1), // Megazone 23 Part II
            129591 to Part(1935, 2, "OVA", 1935, 2), // Part III A and B
            210482 to Part(61469, 11, "ONA"), // Steel Ball Run 2nd and 3rd stages
            149939 to Part(210, 143), // Ranma Nettou Hen
            20985 to Part(23135, 51), 21559 to Part(23135, 51), // PriPara
            20181 to Part(15061, 51), 20794 to Part(15061, 51), 21307 to Part(15061, 26), // Aikatsu!
            146310 to Part(2043, 37) // Cat's Eye 2
        )

        fun malFor(ani: Int, mal: Int?, format: String, count: Int): Int? {
            val part = parts[ani] ?: return mal
            return part.mal.takeIf {
                (mal == null || mal == it) && part.format == format && part.size == count
            }
        }

        fun shared(episode: EnglishEpisode): Boolean = parts[episode.aniId]?.let {
            it.mal == episode.malId && episode.number in 1..it.size
        } == true

        // Only override an exact, finished edition. A source may carry a single feature,
        // several parts of a movie, or numbered broadcasts excluding episode zero.
        private data class Cut(val mal: Int, val listed: Int, val streams: Int)
        private val cuts = mapOf(
            68 to Cut(68, 23, 24), 20562 to Cut(973, 24, 26), // DVD editions, including the extra episodes
            124132 to Cut(42894, 1, 2), // Natsume's two stories are streamed separately
            21555 to Cut(32271, 12, 11), // Dies irae: the prologue is separate
            21221 to Cut(30911, 13, 12), // both lines start with Capital of Seraphim
            19603 to Cut(22297, 13, 12), // UBW starts at Winter Days, not the separate prologue
            9656 to Cut(9656, 13, 12), 21452 to Cut(32032, 13, 12),
            146065 to Cut(51179, 13, 12), 134623 to Cut(49040, 25, 24),
            177697 to Cut(58883, 18, 17),
            173335 to Cut(57820, 13, 12), 195153 to Cut(61917, 13, 12), // separate episode zero
            20657 to Cut(23277, 13, 12), 21180 to Cut(30727, 12, 11), // Saekano's previews are separate
            3077 to Cut(3077, 104, 103), // The Laughing Salesman's pilot is separate
            21126 to Cut(30485, 13, 12), // CHAOS;CHILD combines 0 and 1
            21804 to Cut(33255, 120, 24), 144676 to Cut(50955, 60, 12),
            1689 to Cut(1689, 3, 1), 101231 to Cut(37396, 3, 1),
            2182 to Cut(2182, 9, 1), // Robot Carnival
            31 to Cut(31, 1, 2), // Death, Rebirth
            9055 to Cut(9055, 4, 2), // Tamayura OVA double bills
            146921 to Cut(51473, 1, 2), // Arifureta OVA, two independently timed files
            20978 to Cut(23293, 1, 2), 182158 to Cut(59957, 1, 4),
            174654 to Cut(58082, 24, 12), 185992 to Cut(61271, 2, 1)
        )
        fun streamCount(ani: Int?, mal: Int?, count: Int): Int =
            cuts[ani]?.takeIf { it.mal == mal && it.listed == count }?.streams ?: count

        fun lineCount(ani: Int, mal: Int, server: Int, count: Int): Int = when {
            ani == 97767 && mal == 34281 && server == 1 -> minOf(count, 12)
            ani == 124132 && mal == 42894 && server == 2 -> minOf(count, 1)
            server == 2 -> EnglishEpisode(ani, mal, 1).backupDoubleBills.takeIf { it > 0 }?.coerceAtMost(count) ?: count
            else -> count
        }

        private val combined = parts.entries.filter { it.value.combinedId != null }
            .groupBy { requireNotNull(it.value.combinedId) }
        private val bounded = mapOf(
            20593 to Part(21855, 5), 1577 to Part(1577, 4), 849 to Part(849, 14),
            210 to Part(210, 18), 20742 to Part(23135, 38), 15061 to Part(15061, 50),
            2043 to Part(2043, 36), 190327 to Part(61469, 1),
            170068 to Part(56885, 12, "ONA"), // Frieren shorts, including 4.5, before the sequel
            652 to Part(652, 9), 655 to Part(655, 13), 248 to Part(248, 12),
            470 to Part(470, 13), 2131 to Part(2131, 2)
        )

        // 2009 chronological order. Positive entries are the original 2006 broadcast
        // numbers, negatives are the 14 new episodes in their own provider playlist.
        private val haruhi = intArrayOf(
            2, 3, 5, 10, 13, 14, 4, -1, 7, 6, 8,
            -2, -3, -4, -5, -6, -7, -8, -9, -10, -11, -12, -13, -14, 1, 12, 11, 9
        )

        fun splitMovie(episode: EnglishEpisode): Boolean =
            cuts[episode.aniId]?.let { it.mal == episode.malId && it.listed == 1 && it.streams > 1 } == true

        private val bundled = setOf(1689, 21804, 144676, 101231, 2182, 174654, 185992, 9055, 98576,
            32, 248, 470, 652, 655, 2131, 98868, 98240, 20730, 104580)
        private val distinctPlaylists = setOf(1372, 1577, 4382, 849, 20593, 98576, 170068)
        private val zeroBased = mapOf(10464 to 10464, 5042 to 5042)

        fun episodeZeroFirst(episode: EnglishEpisode) = zeroBased[episode.aniId] == episode.malId ||
            (episode.hasBackupPrologue && episode.server == 2)

        private fun combinedPremiere(episode: EnglishEpisode) =
            episode.aniId == 918 && episode.malId == 918 && episode.number == 1

        fun sharesTimeline(episode: EnglishEpisode): Boolean {
            if ((episode.server == 2 && episode.backupDoubleBills > 0) ||
                episode.hasBackupPrologue || (episode.aniId == 68 && episode.number >= 15) ||
                (episode.aniId == 20562 && episode.number >= 17)) return false
            if (fullSpecial(episode) || splitMovie(episode) || episodeZeroFirst(episode) ||
                combinedPremiere(episode) || episode.aniId == 170068 ||
                (episode.aniId == 21126 && episode.number == 1)) return false
            // Individual discussion timestamps cannot be moved onto a bundled feature.
            return episode.aniId !in bundled
        }

        // The server can resolve line-specific episode numbers even when the
        // original discussion thread is numbered by individual releases.
        fun canRequestSegments(episode: EnglishEpisode): Boolean =
            sharesTimeline(episode) || episode.hasBackupPrologue ||
                (episode.server == 2 && episode.backupDoubleBills > 0) ||
                (episode.aniId == 20562 && episode.malId == 973 && episode.number !in setOf(17, 22)) ||
                (episode.aniId == 146921 && episode.malId == 51473) ||
                (episode.aniId == 21126 && episode.malId == 30485) ||
                (episode.aniId == 101231 && episode.malId == 37396)

        fun requiresEditionKey(episode: EnglishEpisode): Boolean =
            episode.hasBackupPrologue || episode.backupDoubleBills > 0 || episode.aniId in cuts || episode.aniId in distinctPlaylists || episode.aniId in bundled ||
                episodeZeroFirst(episode) || combinedPremiere(episode) ||
                shared(episode) || standalone(episode.copy(server = 2)) != null

        // Hanamonogatari's first stream is the complete TV special. The remaining
        // four streams are individual parts, not a continuation of that special.
        fun fullSpecial(episode: EnglishEpisode): Boolean =
            episode.aniId == 20593 && episode.malId == 21855 && episode.number == 1

        // Key checks identify the episode. Runtime only rejects incompatible edits
        // (a whole film instead of one part, or a single short instead of a double bill).
        private fun runtimeWindow(episode: EnglishEpisode): LongRange? = when (episode.aniId) {
            124132 -> 1_200_000L..1_650_000L
            750, 127149, 18661 -> if (episode.backupDoubleBills == 0) null
                else if (episode.server == 2) 1_320_000L..2_070_000L else 480_000L..1_150_000L
            268 -> if (episode.number == 1) 1_650_000L..1_850_000L else null
            11341 -> 1_320_000L..1_530_000L
            13411 -> 610_000L..960_000L
            170068 -> 30_000L..180_000L
            146921 -> if (episode.number == 1) 1_000_000L..1_300_000L else 1_400_000L..1_750_000L
            248, 470, 652, 655, 2131, 98868 -> 1_180_000L..1_800_000L
            2206 -> 620_000L..990_000L
            20593 -> if (fullSpecial(episode)) 6_600_000L..7_500_000L else 1_100_000L..1_950_000L
            31 -> if (episode.number == 1) 3_850_000L..4_450_000L else 1_300_000L..1_950_000L
            20978 -> 1_360_000L..1_800_000L
            182158 -> if (episode.number in 2..3) 900_000L..1_250_000L else 1_260_000L..1_550_000L
            9055 -> 1_650_000L..2_200_000L
            21126 -> if (episode.number == 1) 2_550_000L..3_150_000L else null
            98576 -> 2_650_000L..3_300_000L
            1689 -> 3_400_000L..4_100_000L
            101231 -> 4_100_000L..4_800_000L
            2182 -> 5_000_000L..5_800_000L
            174654, 185992 -> 1_200_000L..1_700_000L
            else -> null
        }

        fun acceptsCut(episode: EnglishEpisode, lengthMs: Long?): Boolean {
            val range = runtimeWindow(episode) ?: return true
            return lengthMs != null && lengthMs in range
        }

        // Use the selected media timeline. Skip markers may belong to a full film,
        // and a missing playlist duration during prefetch does not imply a bad stream.
        fun playbackError(episodeId: String, dialogue: Boolean, durationMs: Long): String? {
            if (!dialogue) return "English subtitles are unavailable for this title."
            val episode = EnglishStream.decode(episodeId) ?: return "Unknown English episode"
            if (!acceptsCut(episode, durationMs)) return "This source has a different cut of the episode."
            return null
        }

        // Only the transport uses collection numbering. Keep the original episode for
        // history, timed comments, seeking, and selecting another language or provider.
        fun playback(episode: EnglishEpisode): EnglishEpisode? {
            if (episode.backupDoubleBills > 0) {
                val count = if (episode.server == 2) episode.backupDoubleBills else episode.backupDoubleBills * 2
                return episode.takeIf { it.number in 1..count }
            }
            when (episode.aniId) {
                97767 -> return episode.takeIf { it.hasBackupPrologue && it.subtitleOn(it.server) != null }
                // You're Under Arrest!: the TV stream is prefixed by the four 1994 OVAs.
                1372 -> return episode.takeIf { it.malId == 1372 && it.number in 1..47 }
                    ?.copy(number = episode.number + 4)
                4382 -> {
                    if (episode.malId != 4382) return null
                    val slot = haruhi.getOrNull(episode.number - 1) ?: return null
                    return if (slot < 0) episode.copy(number = -slot)
                    else episode.copy(aniId = 849, malId = 849, number = slot)
                }
                // The 19th half-episode is streamed after nine double bills.
                2206 -> return episode.takeIf { it.malId == 2206 && it.number == 1 }
                    ?.copy(aniId = 652, malId = 652, number = 10)
                // The beach special is the 13th double bill, separate from the 12 TV slots.
                185992 -> return episode.takeIf { it.malId == 61271 && it.number == 1 }
                    ?.copy(aniId = 174654, malId = 58082, number = 13)
            }
            cuts[episode.aniId]?.let { cut ->
                val count = lineCount(episode.aniId, episode.malId, episode.server, cut.streams)
                return episode.takeIf { it.malId == cut.mal && it.number in 1..count }
            }
            val part = parts[episode.aniId]
            if (part != null) {
                if (!shared(episode)) return null
                val parent = part.combinedId ?: return episode
                return episode.copy(aniId = parent, number = episode.number + part.offset)
            }
            val collection = combined[episode.aniId]?.minByOrNull { it.value.offset }?.value
            if (collection != null) return episode.takeIf {
                it.malId == collection.mal && it.number in 1..collection.offset
            }
            val first = bounded[episode.aniId] ?: return episode
            return episode.takeIf { it.malId == first.mal && it.number in 1..first.size }
        }

        fun standalone(episode: EnglishEpisode): EnglishEpisode? {
            if (episode.server != 2) return null
            val (ani, part) = combined[episode.aniId]?.singleOrNull { (_, p) ->
                p.mal == episode.malId && episode.number - p.offset in 1..p.size
            } ?: return null
            val local = episode.number - part.offset
            return episode.copy(aniId = ani, number = local)
        }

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
