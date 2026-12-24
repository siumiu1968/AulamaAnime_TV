package com.jing.sakura.data

import android.content.Context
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
    val episodes: Int? = null
)

internal class EnglishCatalog private constructor(private val items: Map<String, EnglishEntry>) {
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

    companion object {
        val empty = EnglishCatalog(emptyMap())
        @Volatile private var loaded: EnglishCatalog? = null
        val current get() = loaded ?: empty

        internal fun read(reader: Reader): EnglishCatalog {
            val type = object : TypeToken<Map<String, EnglishEntry>>() {}.type
            return EnglishCatalog(Gson().fromJson<Map<String, EnglishEntry>?>(reader, type).orEmpty())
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
