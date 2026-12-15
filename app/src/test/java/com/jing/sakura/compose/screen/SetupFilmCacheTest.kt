package com.jing.sakura.compose.screen

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

class SetupFilmCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private val films = File("src/bundled/assets/setup")
    private fun payload(film: SetupFilm): ByteArray = films.resolve(film.nameOnDisk).readBytes()

    @Test fun validatesEveryFilmAndReusesItOnlyUntilCompletion() = runBlocking {
        MockWebServer().use { server ->
            val folder = tmp.newFolder()
            val cache = SetupFilmCache(folder, server.url("/").toString())
            for (film in SetupFilm.entries) {
                val bytes = payload(film)
                assertEquals(film.bytes, bytes.size.toLong())
                server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
            }
            cache.prepare()
            assertEquals(SetupFilm.entries.toSet(), cache.ready)
            for (film in SetupFilm.entries) {
                assertEquals("/" + film.nameOnDisk, server.takeRequest().path)
                ZipInputStream(cache.open(film)).use { zip ->
                    repeat(film.count) { i -> assertEquals(i.toString().padStart(3, '0') + ".webp", zip.nextEntry.name) }
                    assertNull(zip.nextEntry)
                }
            }
            cache.prepare()
            assertEquals(SetupFilm.entries.size, server.requestCount)
            cache.clear()
            cache.clear()
            assertFalse(folder.exists())
            assertTrue(cache.ready.isEmpty())
        }
    }

    @Test fun anInvalidOrPartialResponseCannotBecomeAnAnimation() = runBlocking {
        MockWebServer().use { server ->
            val folder = tmp.newFolder()
            val cache = SetupFilmCache(folder, server.url("/").toString())
            val data = payload(SetupFilm.Peek).apply { this[0] = 0 }
            folder.resolve(SetupFilm.Peek.nameOnDisk).writeBytes(data)
            val other = folder.resolve("unrelated").apply { writeText("keep") }
            for (response in listOf(MockResponse().setBody(Buffer().write(data)),
                MockResponse().setBody("truncated"), MockResponse().setResponseCode(404),
                MockResponse().setChunkedBody(Buffer().write(data).writeByte(1), 16_384))) {
                server.enqueue(response)
                cache.prepare()
                assertTrue(cache.ready.isEmpty())
                assertThrows(IOException::class.java) { cache.open(SetupFilm.Peek) }
                assertEquals(listOf(other), folder.listFiles()!!.toList())
            }
            cache.clear()
            assertEquals("keep", other.readText())
        }
    }

    @Test fun leavingDuringADownloadCancelsItAndDoesNotRecreateDeletedFiles() = runBlocking {
        MockWebServer().use { server ->
            val folder = tmp.newFolder()
            val cache = SetupFilmCache(folder, server.url("/").toString())
            server.enqueue(MockResponse().setBody(Buffer().write(payload(SetupFilm.Peek)))
                .throttleBody(1024, 100, TimeUnit.MILLISECONDS))
            val download = launch(Dispatchers.IO) { cache.prepare() }
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            withTimeout(3_000) {
                download.cancelAndJoin()
                cache.clear()
            }
            assertFalse(folder.exists())
        }
    }
}
