package com.jing.sakura.compose.screen

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SearchCodeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun phoneInputAddressSurvivesTvRendering() {
        val address = "http://192.0.2.123:12345"
        compose.setContent { CodeImage(address, 248) }
        compose.waitForIdle()
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("QR Code").fetchSemanticsNodes().isNotEmpty() }
        val image = compose.onNodeWithContentDescription("QR Code").captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        for (width in listOf(image.width, 164, 112)) {
            val bitmap = Bitmap.createScaledBitmap(image, width, width, true)
            val pixels = IntArray(width * width)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, width)
            val source = RGBLuminanceSource(width, width, pixels)
            assertEquals(address, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text)
        }
    }
}
