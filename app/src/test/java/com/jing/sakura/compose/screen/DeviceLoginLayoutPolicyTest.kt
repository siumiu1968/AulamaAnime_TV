package com.jing.sakura.compose.screen

import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.englishLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLoginLayoutPolicyTest {
    @Test
    fun enlargesQrCodeOnTheLegacy1080pTvDensity() {
        val qrSizeDp = DeviceLoginLayoutPolicy.qrSizeDp(
            availableWidthDp = 1_280f,
            availableHeightDp = 720f
        )

        assertEquals(223, qrSizeDp)
        assertTrue(qrSizeDp > 148)
    }

    @Test
    fun capsQrCodeOnLargeLayouts() {
        assertEquals(
            228,
            DeviceLoginLayoutPolicy.qrSizeDp(
                availableWidthDp = 1_920f,
                availableHeightDp = 1_080f
            )
        )
    }

    @Test
    fun keepsQrCodeUsableOnCompactLayouts() {
        assertEquals(
            167,
            DeviceLoginLayoutPolicy.qrSizeDp(
                availableWidthDp = 960f,
                availableHeightDp = 540f
            )
        )
        assertEquals(
            160,
            DeviceLoginLayoutPolicy.qrSizeDp(
                availableWidthDp = 640f,
                availableHeightDp = 360f
            )
        )
    }

    @Test
    fun englishLoginAndNetworkErrorsUseEnglish() {
        assertEquals("Continue as a guest", welcomeCopy(TvLanguage.English).guestButton)
        assertEquals("Couldn't connect. Check your internet connection and try again.",
            englishLabel("網絡連線失敗，請稍後再試"))
        assertEquals("1 episode", englishLabel("全1集"))
        assertEquals("12 episodes", englishLabel("全12集"))
    }

    @Test
    fun welcomeCopyUsesNativeSimplifiedAndTraditionalPhrasing() {
        assertEquals("What's on tonight?", welcomeCopy(TvLanguage.English).slogan)
        val simplified = welcomeCopy(TvLanguage.Simplified)
        val traditional = welcomeCopy(TvLanguage.Traditional)

        assertEquals("今天想看什么？", simplified.slogan)
        assertEquals("登录 Aulama ID", simplified.loginButton)
        assertEquals("访客试用", simplified.guestButton)
        assertTrue(simplified.guestDescription.contains("这台电视"))
        assertEquals("今天想看什麼？", traditional.slogan)
        assertTrue(traditional.loginDescription.contains("跨裝置儲存"))
        assertTrue(traditional.guestDescription.contains("這部電視"))
    }

    @Test
    fun welcomeChoiceCopyFitsTV() {
        for (language in TvLanguage.values()) {
            val copy = welcomeCopy(language)
            assertTrue(copy.loginDescription.length <= 28)
            assertTrue(copy.guestDescription.length <= 28)
        }
    }

    @Test
    fun welcomeTitleShrinksInsteadOfEllipsizingExtremeTitles() {
        val short = welcomeTitleLayout("攻殼機動隊")
        val extreme = welcomeTitleLayout(
            "才女的侍從 在滿是高嶺之花的貴族學校暗中照顧（毫無生活自理能力的）學院第一大小姐"
        )

        assertEquals(24, short.fontSizeSp)
        assertEquals(2, short.maxLines)
        assertTrue(extreme.fontSizeSp < short.fontSizeSp)
        assertTrue(extreme.maxLines >= 3)
    }
}
