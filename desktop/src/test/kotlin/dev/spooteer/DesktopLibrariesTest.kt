package dev.spooteer

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.sun.jna.platform.win32.Crypt32Util
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The libraries Windows-only features rely on, after version updates. */
class DesktopLibrariesTest {
    /** "Hubungkan HP": the QR code is drawn from ZXing's matrix (LinkUi.kt). */
    @Test fun qrCodeForLinkingAPhone() {
        val link = "nocturne-link:v1:192.168.1.20:47100:abcdefghijklmnopqrstuvwxyz0123456789"
        val m = QRCodeWriter().encode(
            link, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0),
        )
        assertEquals(m.width, m.height)
        assertTrue(m.width >= 21)
        // The finder pattern's dark corner.
        assertTrue(m.get(0, 0))
        // Read back from a picture, as the phone's scanner does with the same library.
        val dot = 6; val edge = 4 * dot; val side = m.width * dot + 2 * edge
        val pixels = IntArray(side * side) { i ->
            val x = i % side - edge; val y = i / side - edge
            val dark = x >= 0 && y >= 0 && x / dot < m.width && y / dot < m.height && m.get(x / dot, y / dot)
            if (dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val picture = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels)))
        assertEquals(link, QRCodeReader().decode(picture).text)
    }

    /** Saved logins (SecureStore): sealed with the Windows account through JNA, and opened again. */
    @Test fun secretsSealedWithTheWindowsAccountOpenAgain() {
        val secret = "token-ünïcödé-🙂".toByteArray()
        val sealed = Crypt32Util.cryptProtectData(secret)
        assertFalse(sealed.contentEquals(secret))
        assertArrayEquals(secret, Crypt32Util.cryptUnprotectData(sealed))
    }
}
