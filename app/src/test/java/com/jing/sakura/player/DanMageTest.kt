package com.jing.sakura.player

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DanMageTest {
    private val video = "GT1234567/the-episode"
    private fun buffer() = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN)
    private fun ByteBuffer.finish() = array().copyOf(position())
    private fun ByteBuffer.text(text: String) {
        val bytes = text.toByteArray()
        putInt(bytes.size).put(bytes)
    }
    private fun row(at: Double?, message: String = "What a beautiful scene",
                    episode: String = video, platform: Int = 2) = buffer().apply {
        putInt(if (at == null) 7 else 8)
        putInt(1); text("entry")
        putInt(2).putInt(platform)
        putInt(3); text(episode)
        putInt(4); text("example")
        putInt(5); text("profile")
        putInt(6); text(message)
        if (at != null) putInt(7).putDouble(at)
        putInt(8).putDouble(12345.0)
    }.finish()

    private fun response(vararg items: ByteArray) = buffer().apply {
        putInt(1).putInt(1).putInt(items.size)
        for (item in items) put(item)
    }.finish()

    private fun parse(bytes: ByteArray) = DanMage.parse(bytes,video,24000L)

    @Test fun usesOnlyMediaMillisecondsAndSameEpisode() {
        val raw = response(row(8500.75),row(1250.0),row(8500.75),row(null),row(400.0,platform = 1),
            row(800.0,episode = "GT1234568/another-episode"))
        val list = parse(raw)
        assertEquals(listOf(1250L,8500L),list?.map { it.ms })
        assertTrue(list!!.all { it.source == CommentSource.DanMage && it.text == "What a beautiful scene" })
    }

    @Test fun rejectsWrongLanguagesClocksAndInvalidTimes() {
        assertTrue(parse(response(row(-1.0),row(Double.NaN),row(Double.POSITIVE_INFINITY),
            row(24000.0),row(1000.0,"這段好正"),row(1100.0,"Este es un ejemplo"),
            row(1300.0,"What a great spoiler"),row(2000.0,"12:01 What a great moment"),
            row(1500.0,"I love this at 12:00 pm")))!!.isEmpty())
    }

    @Test fun distinguishesEmptyThreadsFromTruncatedOrChangedWireFormats() {
        assertEquals(emptyList<Cue>(),parse(response()))
        val good = response(row(2200.0))
        for (n in good.indices) assertNull(parse(good.copyOf(n)))
        assertNull(parse(good + byteArrayOf(0)))
        assertNull(parse(response().also { it[8] = 1 }))
        assertNull(parse(good.clone().also { it[16] = 10 }))
        assertNull(parse(good.clone().also { it[23] = 127 }))
        assertNull(parse(good.clone().also { it[8] = -1; it[9] = -1 }))
        assertNull(DanMage.parse(good, "https://example.org", 24000L))
    }
}
