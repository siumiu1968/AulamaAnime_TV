package com.jing.sakura.player

import android.net.Uri
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import com.jing.sakura.compose.common.HeroPreviewPreparationTest.FixtureServer
import com.jing.sakura.data.AnimePlayListEpisode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@androidx.annotation.OptIn(UnstableApi::class)
class EpisodeWarmupTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext.applicationContext
    private val episode = AnimePlayListEpisode("01", "episode-1")
    private val client = OkHttpClient()

    private fun server() = FixtureServer(inst.context.assets.open("preview-prepared.mp4").use { it.readBytes() })
        .apply { allowResponse.countDown() }

    @Test fun focusWarmupIsSilentAndOnlyTransfersToTheMatchingLineAndEpisode() {
        assumeTrue(canWarmEpisode(context))
        server().use { server ->
            val arg = NavigateToPlayerArg("Test", "work", "", 0, listOf(episode), "fixture")
            val warmup = DetailEpisodeWarmup(context, client)
            val prepared = CountDownLatch(1)
            lateinit var job: Job
            inst.runOnMainSync {
                job = CoroutineScope(Dispatchers.Main.immediate).launch {
                    warmup.watch(0) {
                        prepared.countDown()
                        EpisodeUrlAndHistory(server.url, 0, 0, episode = episode, danmakuTrack = "track1")
                    }
                }
            }
            try {
                assertFalse(prepared.await(100, TimeUnit.MILLISECONDS))
                assertTrue(prepared.await(5, TimeUnit.SECONDS))
                inst.runOnMainSync {
                    assertNull(warmup.take(arg.copy(playlistIndex = 1)).previewHandoffId)
                    assertNull(warmup.take(arg.copy(playlist = listOf(AnimePlayListEpisode("02", "e2")))).previewHandoffId)
                    val ticket = warmup.take(arg)
                    val transfer = checkNotNull(PreviewPlaybackHandoff.claim(ticket))
                    try {
                        assertTrue(ticket.detailWarm)
                        assertFalse(transfer.player.playWhenReady)
                        assertEquals(0f, transfer.player.volume, 0.001f)
                        assertTrue(transfer.control!!.playingFullEpisode)
                        assertEquals("track1", transfer.source.danmakuTrack)
                        assertNull(PreviewPlaybackHandoff.claim(ticket))
                    } finally {
                        transfer.player.release()
                        PreviewPlaybackHandoff.expire(ticket.previewHandoffId)
                    }
                }
            } finally {
                inst.runOnMainSync { job.cancel() }
            }
        }
    }

    @Test fun nextSourceCanBeClaimedWithoutASecondNetworkLoad() {
        server().use { server ->
            val control = PreviewHandoffLoadControl.create(previewing = false)
            val ready = CountDownLatch(1)
            lateinit var player: ExoPlayer
            lateinit var next: NextEpisodeBuffer
            inst.runOnMainSync {
                player = tvPlayerBuilder(context).setLoadControl(control).build()
                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) ready.countDown()
                    }
                })
                next = NextEpisodeBuffer(context, player, client, control,
                    EpisodeUrlAndHistory(server.url, 0, 0, episode = episode), false)
            }
            try {
                val timeout = android.os.SystemClock.elapsedRealtime() + 5000L
                while (server.requests.get() == 0 && android.os.SystemClock.elapsedRealtime() < timeout)
                    Thread.sleep(25)
                assertEquals(1, server.requests.get())
                inst.runOnMainSync {
                    assertEquals(Player.STATE_IDLE, player.playbackState)
                    player.setMediaSource(next.claim(), 0L)
                    player.prepare()
                }
                assertTrue(ready.await(8, TimeUnit.SECONDS))
                assertEquals(1, server.requests.get())
            } finally {
                inst.runOnMainSync { next.release(); player.release() }
            }
        }
    }

    @Test fun vodFetchesOnlyAnEligibleNeighbourAndNeverFetchesItTwice() {
        val log = CopyOnWriteArrayList<String>()
        val third = CountDownLatch(1)
        val handler = Interceptor { chain ->
            val req = chain.request()
            log.add(req.url.encodedPath)
            if (req.url.encodedPath == "/c.ts") third.countDown()
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(req.url.encodedPath.toResponseBody()).build()
        }
        val lookahead = HlsLookahead(client.newBuilder().addInterceptor(handler).build()) { true }
        val transport = client.newBuilder().addInterceptor(lookahead).addInterceptor(handler).build()
        fun parse(end: String) {
            val raw = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\na.ts\n#EXTINF:2,\nb.ts\n" +
                "#EXTINF:2,\nc.ts\n#EXTINF:2,\nhttps://other.invalid/d.ts\n" + end
            lookahead.createPlaylistParser().parse(Uri.parse("https://fixture.invalid/list.m3u8"), raw.byteInputStream())
        }
        fun read(name: String) {
            val req = Request.Builder().url("https://fixture.invalid/$name.ts").build()
            transport.newCall(req).execute().use { assertEquals("/$name.ts", it.body!!.string()) }
        }
        parse("")
        read("a")
        read("b")
        assertFalse(third.await(150, TimeUnit.MILLISECONDS))
        log.clear()
        parse("#EXT-X-ENDLIST\n")
        read("a")
        read("b")
        assertTrue(third.await(2, TimeUnit.SECONDS))
        read("c")
        lookahead.clear()
        assertEquals(listOf("/a.ts", "/b.ts", "/c.ts"), log)
    }
}
