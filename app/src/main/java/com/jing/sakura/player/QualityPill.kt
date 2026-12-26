package com.jing.sakura.player

import com.jing.sakura.player.mac.MacAssistConfig

/** Short captions fit the transport. Leanback keeps the complete mode name for speech. */
internal enum class QualityPill(val caption: String) {
    OFF("畫質"), SAVER("省電"), LOCAL("4K"),
    MAC_IDLE("Mac 已連接"), MAC_4K("Mac 4K"), MAC_HDR("Mac HDR"), MAC_BOTH("Mac 4K HDR");

    val assisted get() = this == MAC_4K || this == MAC_HDR || this == MAC_BOTH

    companion object {
        fun mac(config: MacAssistConfig) = when {
            config.upscale.isEnabled && config.hdr.isEnabled -> MAC_BOTH
            config.upscale.isEnabled -> MAC_4K
            config.hdr.isEnabled -> MAC_HDR
            else -> MAC_IDLE
        }

        fun fromDescription(description: String) = when {
            description.startsWith("4K・") || description.startsWith("4K ") -> LOCAL
            description.startsWith("畫質・省") || description == "Eco" -> SAVER
            description.startsWith("畫質・") || description == "Off" -> OFF
            else -> entries.firstOrNull { (it.assisted || it == MAC_IDLE) && it.caption == description }
        }
    }
}
