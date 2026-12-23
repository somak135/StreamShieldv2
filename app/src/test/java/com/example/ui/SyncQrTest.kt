package com.example.ui

import com.example.sync.SyncCodec
import com.example.ui.components.QR_MARGIN
import com.example.ui.components.qrMatrix
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

/** The QR codes the app draws read back as the exact sync code (zxing's own reader). */
class SyncQrTest {

    private fun read(text: String): String {
        val m = qrMatrix(text)
        val scale = 4
        val w = m.width * scale
        val h = m.height * scale
        val pixels = IntArray(w * h) { i ->
            if (m.get((i % w) / scale, (i / w) / scale)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, pixels)))
        return QRCodeReader().decode(bitmap, mapOf(DecodeHintType.PURE_BARCODE to true)).text
    }

    @Test
    fun `an invitation reads back exactly`() {
        val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val invite = SyncCodec.inviteQr("https://streamshield-sync.example.workers.dev", secret)
        assertEquals(invite, read(invite))
    }

    @Test
    fun `one cell per module with a small quiet zone`() {
        val m = qrMatrix("ss-sync:1:invite:x:y")
        assertEquals(m.width, m.height)
        // Version 1 is 21 modules; the margin is on both sides.
        assertTrue(m.width >= 21 + 2 * QR_MARGIN)
        for (i in 0 until QR_MARGIN) assertTrue(!m.get(i, i))
        assertTrue(m.get(QR_MARGIN, QR_MARGIN)) // the finder pattern's corner
    }
}
