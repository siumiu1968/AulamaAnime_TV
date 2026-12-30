package com.jing.sakura.player

import com.jing.sakura.history.webIndex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class EnglishCommentTranslationTest {
    private class Fake(
        val prepareModel: suspend () -> Unit = {},
        val result: suspend (String) -> String = { "Nice!" }
    ) : CommentTranslator {
        var prepares = 0
        var closed = 0
        val requests = mutableListOf<String>()
        override suspend fun prepare(downloading: suspend () -> Unit) {
            prepares++
            downloading()
            prepareModel()
        }
        override suspend fun translate(text: String): String {
            requests += text
            return result(text)
        }
        override fun close() { closed++ }
    }
    private fun cue(ms: Long, text: String = "好睇") = Cue(ms, text, "top", 0x123456)

    @Test fun sourceUsesTheWebCatalogueIndexIncludingTheLineWithAnExtraPrologue() {
        assertEquals(0, EnglishEpisode(21087, 30276, 1, server = 1).webIndex())
        assertEquals(1, EnglishEpisode(97767, 34281, 1, server = 1).webIndex())
        assertEquals(1, EnglishEpisode(97767, 34281, 2, server = 2).webIndex())
        assertEquals(0, EnglishEpisode(97767, 34281, 1, server = 2).webIndex())
    }

    @Test fun rejectsMalformedResponsesAndPreservesVerifiedTimingAndStyle() {
        assertNull(parseTranslationCandidates("""{"ok":false,"items":[]}"""))
        assertNull(parseTranslationCandidates("""{"ok":true}"""))
        val rows = parseTranslationCandidates("""{"ok":true,"items":[
            {"time":1.25,"content":"好睇","type":"top","color":"#123456"},
            {"time":0,"content":"Already English"},{"time":-1,"content":"壞資料"}
        ]}""")
        assertEquals(listOf(cue(1250)), rows)
    }

    @Test fun emptySourceDoesNotCreateATranslatorOrDownloadAnything() = runBlocking {
        EnglishCommentTranslation { error("No model needed") }.stream(
            emptyList(), { 0L }, { fail("Unexpected result") }, { fail("Unexpected status") })
    }

    @Test fun exactAnimeSlangNeedsNoModelOrGoogleAttributionAndQuestionsAreNotAssertions() = runBlocking {
        val expected = mapOf(
            " 片尾有彩蛋！ " to "Stick around after the credits!",
            "前方高能！!!" to "Brace yourself!",
            "名場面。" to "Iconic scene!",
            "名场面" to "Iconic scene!",
            "經費在燃燒" to "There goes the animation budget!",
            "经费在燃烧" to "There goes the animation budget!",
            "爺青回" to "My childhood is back!",
            "爷青回" to "My childhood is back!"
        )
        val out = mutableListOf<Cue>()
        EnglishCommentTranslation { error("No model needed") }.stream(
            expected.keys.map { cue(20, it) }, { 0L }, { out.addAll(it) }, { fail("Unexpected status") })
        assertEquals(expected.values.map { cue(20, it) }, out)
        val fake = Fake()
        EnglishCommentTranslation { fake }.stream(listOf(cue(20, "片尾有彩蛋？"), cue(30, "冇名場面")),
            { 0L }, {}, {})
        assertEquals(listOf("片尾有彩蛋？", "冇名場面"), fake.requests)
    }

    @Test fun translatedTextIsCachedAcrossSeeksAndKeepsItsCorrectEpisodeTimeAndColor() = runBlocking {
        val fake = Fake()
        val queue = EnglishCommentTranslation { fake }
        val results = mutableListOf<Cue>()
        val states = mutableListOf<CommentTranslationStatus>()
        queue.stream(listOf(cue(230), cue(421)), { 0L }, { results.addAll(it) }, { states += it })
        queue.stream(listOf(cue(750)), { 0L }, { results.addAll(it) }, { states += it })
        assertEquals(listOf("好睇"), fake.requests)
        assertEquals(1, fake.prepares)
        assertEquals(1, fake.closed)
        assertEquals(listOf(CommentTranslationStatus.Downloading, CommentTranslationStatus.Ready), states)
        assertEquals(listOf(230L, 421L, 750L).map { cue(it, "Nice!").copy(translated = true) }, results)
    }

    @Test fun seeksMoveToTheCurrentWindowBeforeProcessingMoreComments() = runBlocking {
        val fake = Fake()
        val queue = EnglishCommentTranslation { fake }
        var now = 300_000L
        val order = mutableListOf<Long>()
        withTimeout(2_000) {
            queue.stream(listOf(cue(100, "第一"), cue(300_100, "第二"), cue(900_500, "第三")), { now }, {
                order.addAll(it.map(Cue::ms))
                now = if (order.size == 1) 900_000L else 0L
            }, {})
        }
        assertEquals(listOf(300_100L, 900_500L, 100L), order)
        assertEquals(listOf("第二", "第三", "第一"), fake.requests)
    }

    @Test fun offlineModelFailureClosesTheTranslatorAndNeverPublishesRawComments() = runBlocking {
        val fake = Fake(prepareModel = { throw IOException("offline") })
        val states = mutableListOf<CommentTranslationStatus>()
        EnglishCommentTranslation { fake }.stream(listOf(cue(0)), { 0L },
            { fail("Untranslated input must never be rendered") }, { states += it })
        assertEquals(listOf(CommentTranslationStatus.Downloading, CommentTranslationStatus.Failed), states)
        assertTrue(fake.requests.isEmpty())
        assertEquals(1, fake.closed)
    }

    @Test fun errorsAndPartlyTranslatedTextCannotLeakChineseIntoEnglishPlayback() = runBlocking {
        for (raw in listOf("原文", "Maybe 中文", "Wow 𠀀", "Hi\nthere", "Hi\u202e")) assertNull(cleanEnglishComment(raw))
        assertEquals("So good! 😄", cleanEnglishComment(" So good! 😄 "))
        val fake = Fake { "Not translated 呀" }
        EnglishCommentTranslation { fake }.stream(listOf(cue(0)), { 0L },
            { fail("Unexpected result") }, {})
        assertEquals(1, fake.closed)
    }

    @Test fun cancellingForEpisodeOrToggleChangesClosesEvenDuringModelSetupOrInference() = runBlocking {
        for (setup in listOf(true, false)) {
            val entered = CompletableDeferred<Unit>()
            val fake = Fake(prepareModel = {
                if (setup) { entered.complete(Unit); awaitCancellation() }
            }) { entered.complete(Unit); awaitCancellation() }
            val job = launch {
                EnglishCommentTranslation { fake }.stream(listOf(cue(0)), { 0L },
                    { fail("Stale episode") }, { assertNotEquals(CommentTranslationStatus.Failed, it) })
            }
            withTimeout(2_000) { entered.await() }
            job.cancelAndJoin()
            assertEquals(1, fake.closed)
        }
    }
}
