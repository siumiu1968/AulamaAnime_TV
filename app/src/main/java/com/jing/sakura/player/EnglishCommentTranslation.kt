package com.jing.sakura.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.util.TreeMap

internal interface CommentTranslator : Closeable {
    suspend fun prepare(downloading: suspend () -> Unit)
    suspend fun translate(text: String): String
}

internal enum class CommentTranslationStatus(val notice: String?) {
    Downloading("Downloading the translation model…"),
    Ready(null),
    Failed("Translation unavailable. Turn comments off and on to try again.")
}

internal fun String.hasChineseScript() = any { it in '\u3400'..'\u9fff' || it in '\uf900'..'\ufaff' }

// Match whole comments only. A question or a longer sentence still needs its own translation.
private fun animePhrase(text: String): String? = when (text.trim().trimEnd { it in "!！。．." }.trimEnd()) {
    "片尾有彩蛋" -> "Stick around after the credits!"
    "前方高能" -> "Brace yourself!"
    "名場面", "名场面" -> "Iconic scene!"
    "經費在燃燒", "经费在燃烧" -> "There goes the animation budget!"
    "爺青回", "爷青回" -> "My childhood is back!"
    else -> null
}

// Reject untranslated names, partial translations and unexpected scripts, even for supplementary Han.
internal fun cleanEnglishComment(raw: String): String? {
    val text = raw.trim()
    if (text.length !in 1..160 || text.none { it in 'A'..'Z' || it in 'a'..'z' }) return null
    var index = 0
    while (index < text.length) {
        val cp = Character.codePointAt(text, index)
        if (Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT.toInt() ||
            Character.isLetter(cp) && cp > 0x024f) return null
        index += Character.charCount(cp)
    }
    return text
}

/** Short-lived across seeks and source changes. Never persist viewer comments or translated text. */
internal class EnglishCommentTranslation(private val create: () -> CommentTranslator) {
    private val cache = object : LinkedHashMap<String, String>(128, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 2048
    }

    // Only the current playback window is translated. A seek changes the next batch immediately.
    suspend fun stream(
        rows: List<Cue>,
        position: suspend () -> Long,
        publish: suspend (List<Cue>) -> Unit,
        status: suspend (CommentTranslationStatus) -> Unit
    ) = withContext(Dispatchers.Default) {
        val pending = TreeMap<Long, ArrayDeque<Cue>>()
        rows.forEach { cue -> pending.getOrPut(cue.ms) { ArrayDeque() }.add(cue) }
        var client: CommentTranslator? = null
        var first = true
        try {
            while (pending.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val now = position()
                val batch = ArrayList<Cue>(8)
                val started = System.nanoTime()
                for (i in 0 until 8) {
                    val next = pending.ceilingEntry(now - 450) ?: break
                    if (next.key > now + 90_000) break
                    val cue = next.value.removeFirst()
                    if (next.value.isEmpty()) pending.remove(next.key)
                    currentCoroutineContext().ensureActive()
                    val phrase = animePhrase(cue.text)
                    val result = phrase ?: synchronized(cache) { cache[cue.text] } ?: run {
                        if (client == null) {
                            client = create()
                            val ready = withTimeoutOrNull(90_000) {
                                client!!.prepare { status(CommentTranslationStatus.Downloading) }
                                true
                            }
                            if (ready != true) throw java.io.IOException("Comment model unavailable")
                            status(CommentTranslationStatus.Ready)
                        }
                        val translated = cleanEnglishComment(client!!.translate(cue.text)).orEmpty()
                        synchronized(cache) { cache[cue.text] = translated }
                        translated
                    }
                    if (result.isNotEmpty()) batch.add(cue.copy(text = result, source = null, translated = phrase == null))
                    if (first && batch.isNotEmpty() || System.nanoTime() - started >= 200_000_000L) break
                }
                if (batch.isNotEmpty()) {
                    publish(batch)
                    first = false
                } else if (pending.isNotEmpty() && (pending.ceilingKey(now - 450) ?: Long.MAX_VALUE) > now + 90_000) {
                    delay(750)
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            status(CommentTranslationStatus.Failed)
        } finally {
            client?.close()
        }
    }
}
