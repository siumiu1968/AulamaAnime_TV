package com.jing.sakura.compose.screen

import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.LocalTvLanguage
import kotlinx.coroutines.flow.first

/** Only short, pre-recorded clips are used. There is no online TTS or repeated speech on idle. */
@Composable
internal fun SetupVoice(cue: String, at: Int, time: () -> Float) {
    if (!TvOptions.effects) return
    val assets = LocalContext.current.assets
    val filename = "${LocalTvLanguage.current.storageValue}-$cue.wav"
    val available = remember(assets, filename) {
        runCatching { assets.list("mascot")?.contains(filename) == true }.getOrDefault(false)
    }
    if (!available) return

    val clock by rememberUpdatedState(time)
    var spoken by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    if (!interactive()) return
    if (playing) Box(Modifier.fillMaxSize().padding(start = 76.dp, bottom = 24.dp),
        contentAlignment = Alignment.BottomStart) { Caption(words("AI 配音", en = "AI narration"), size = 13) }
    LaunchedEffect(filename) {
        if (spoken) return@LaunchedEffect
        val player = runCatching { MediaPlayer() }.getOrNull() ?: return@LaunchedEffect
        try {
            val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
            val ended = kotlinx.coroutines.CompletableDeferred<Unit>()
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            player.setOnPreparedListener { ready.complete(Unit) }
            player.setOnCompletionListener { ended.complete(Unit) }
            player.setOnErrorListener { _, _, _ -> ready.cancel(); ended.cancel(); true }
            assets.openFd("mascot/$filename").use { player.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            player.setVolume(.51f, .51f)
            player.prepareAsync()
            ready.await()
            snapshotFlow { clock() }.first { it >= at }
            spoken = true
            if (clock() - at > 350) return@LaunchedEffect
            playing = true
            player.start()
            ended.await()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Optional audio must never interrupt the setup flow.
        } finally {
            player.release()
            playing = false
        }
    }
}
