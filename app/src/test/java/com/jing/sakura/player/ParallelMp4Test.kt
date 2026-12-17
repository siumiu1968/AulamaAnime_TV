package com.jing.sakura.player

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class ParallelMp4Test {
    private val data = Random(341).nextBytes(2 * 1024 * 1024 + 751)
    private val calls = CopyOnWriteArrayList<RecordedRequest>()
    private val server = MockWebServer()
    private var lanes = 4
    private val base = OkHttpClient()
    private val client = base.newBuilder().addInterceptor(ParallelMp4(base) { lanes }).build()

    @After fun close() { server.shutdown() }

    private fun request(range: String? = null,
                        transform: (RecordedRequest, MockResponse) -> MockResponse = { _, response -> response }): ByteArray {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls.add(request)
                val bytes = request.getHeader("Range")?.substringAfter('=')
                val start = bytes?.substringBefore('-')?.toInt() ?: 0
                val end = bytes?.substringAfter('-')?.toIntOrNull() ?: data.lastIndex
                val response = MockResponse().setHeader("Content-Type", "video/mp4")
                    .setHeader("Accept-Ranges", "bytes").setHeader("ETag", "\"stable\"")
                    .setBody(Buffer().write(data, start, end - start + 1))
                if (bytes != null) response.setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-$end/${data.size}")
                return transform(request, response)
            }
        }
        server.start()
        val request = Request.Builder().url(server.url("/file?signature=fixture"))
            .header("Referer", "https://example.org/").apply { if (range != null) header("Range", range) }.build()
        return client.newCall(request).execute().use { it.body!!.bytes() }
    }

    @Test fun outOfOrderResponsesStillDeliverExactBytesIncludingTail() {
        val body = request { req, resp ->
            if (req.getHeader("Range") == "bytes=327680-589823") resp.setBodyDelay(50, TimeUnit.MILLISECONDS)
            resp
        }
        assertArrayEquals(data, body)
        assertTrue(calls.size >= 4)
        calls.drop(1).forEach {
            assertEquals("\"stable\"", it.getHeader("If-Range"))
            assertEquals("https://example.org/", it.getHeader("Referer"))
            assertEquals("/file?signature=fixture", it.path)
        }
    }

    @Test fun seekPreservesExactPosition() {
        assertArrayEquals(data.copyOfRange(19203, data.size), request("bytes=19203-"))
        assertTrue(calls.size > 1)
    }

    @Test fun boundedRequestsStayUntouched() {
        assertArrayEquals(data.copyOfRange(1000, 1_500_001), request("bytes=1000-1500000"))
        assertEquals(1, calls.size)
    }

    @Test fun weakValidatorDisablesSplitting() {
        assertArrayEquals(data, request { _, resp -> resp.setHeader("ETag", "W/\"weak\"") })
        assertEquals(1, calls.size)
    }

    @Test fun noAdvertisedRangesOrReliableValidatorKeepsTheOriginalStream() {
        assertArrayEquals(data, request { _, resp -> resp.removeHeader("Accept-Ranges").removeHeader("ETag") })
        assertEquals(1, calls.size)
    }

    @Test fun changedRepresentationDoesNotContaminateTheOriginalStream() {
        assertArrayEquals(data, request { req, resp ->
            if (req.getHeader("Range") != null) resp.setHeader("ETag", "\"other\"")
            resp
        })
        assertTrue(calls.size > 1)
    }

    @Test fun losingHeadroomAfterSplittingResumesWithoutHoles() {
        val bytes = request { req, response ->
            if (req.getHeader("If-Range") != null) lanes = 1
            response
        }
        assertArrayEquals(data, bytes)
        assertTrue(calls.any { it.getHeader("Range")?.endsWith("-") == true })
    }

    @Test fun serverIgnoringRangesDoesNotDuplicateBytes() {
        assertArrayEquals(data, request { req, resp ->
            if (req.getHeader("Range") != null) MockResponse().setBody("unexpected") else resp
        })
        assertTrue(calls.size > 1)
    }

    @Test fun wrongOffsetIsDiscardedAndOriginalStreamIsUsed() {
        assertArrayEquals(data, request { req, resp ->
            if (req.getHeader("Range") != null) resp.setHeader("Content-Range", "bytes 5-20/${data.size}")
            resp
        })
        assertTrue(calls.size > 1)
    }

    @Test fun lateErrorResumesAtFirstMissingByte() {
        val body = request { req, resp ->
            if (req.getHeader("Range") == "bytes=589824-851967")
                resp.setResponseCode(503).setBody("try again")
            resp
        }
        assertArrayEquals(data, body)
        assertTrue(calls.any { it.getHeader("Range") == "bytes=589824-" })
    }

    @Test fun singleLaneDoesNotIssueExtraRequests() {
        lanes = 1
        assertArrayEquals(data, request())
        assertEquals(1, calls.size)
    }
}
