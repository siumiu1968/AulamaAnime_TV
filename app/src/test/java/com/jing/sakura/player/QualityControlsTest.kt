package com.jing.sakura.player

import androidx.media3.common.Player
import com.jing.sakura.player.mac.Mac4kLevel
import com.jing.sakura.player.mac.MacAssistConfig
import com.jing.sakura.player.mac.MacHdrLevel
import com.jing.sakura.player.mac.MacSwitch
import com.jing.sakura.player.mac.switchAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QualityControlsTest {
    private val hdr = MacAssistConfig(hdr = MacHdrLevel.HIGH)
    private val off = MacAssistConfig(Mac4kLevel.OFF, MacHdrLevel.OFF)

    @Test fun reconfiguringDoesNotRejectAnUnavailableOrStaleFormat() {
        for (video in listOf(false, true)) {
            assertEquals(MacSwitch.WAIT, hdr.switchAction(Player.STATE_BUFFERING, video) { error("stale format") })
        }
        assertEquals(MacSwitch.WAIT, hdr.switchAction(Player.STATE_READY, false) { error("no format") })
        assertEquals(MacSwitch.APPLY, hdr.switchAction(Player.STATE_READY, true) { true })
    }

    @Test fun disablingProcessingCanInterruptBuffering() {
        assertEquals(MacSwitch.APPLY, off.switchAction(Player.STATE_BUFFERING, false) { error("not needed") })
    }

    @Test fun invalidVideoIsRejectedOnlyAfterPreparation() {
        assertEquals(MacSwitch.UNSUPPORTED, hdr.switchAction(Player.STATE_READY, true) { false })
        for (state in listOf(Player.STATE_IDLE, Player.STATE_ENDED)) {
            assertEquals(MacSwitch.CANCEL, hdr.switchAction(state, true) { error("no active episode") })
        }
    }

    @Test fun pillMatchesActualProcessing() {
        val cases = mapOf(
            MacAssistConfig.DEFAULT to QualityPill.MAC_IDLE,
            hdr to QualityPill.MAC_HDR,
            MacAssistConfig(Mac4kLevel.QUALITY) to QualityPill.MAC_4K,
            hdr.copy(upscale = Mac4kLevel.QUALITY) to QualityPill.MAC_BOTH
        )
        for ((config, pill) in cases) {
            assertEquals(pill, QualityPill.mac(config))
            assertEquals(config.isEnabled, pill.assisted)
            assertEquals(pill, QualityPill.fromDescription(pill.caption))
        }
        assertEquals(QualityPill.LOCAL, QualityPill.fromDescription("4K・畫質"))
        assertEquals(QualityPill.OFF, QualityPill.fromDescription("畫質・關閉"))
        assertEquals(QualityPill.SAVER, QualityPill.fromDescription("畫質・省資源"))
        assertNull(QualityPill.fromDescription("播放速度 · 1×"))
    }
}
