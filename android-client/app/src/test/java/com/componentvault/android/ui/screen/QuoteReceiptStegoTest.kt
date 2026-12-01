package com.componentvault.android.ui.screen

import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertNotEquals

class QuoteReceiptStegoTest {
    @Test
    fun hiddenReceiptPayloadRoundTripsThroughRgbLeastSignificantBits() {
        val pixels = IntArray(160 * 100) { index ->
            (0xFF shl 24) or ((index * 17 and 0xFF) shl 16) or ((index * 29 and 0xFF) shl 8) or (index * 43 and 0xFF)
        }
        val payload = "报价单号 Q-20261130-ABC12345；项目集：外壳打印".toByteArray(Charsets.UTF_8)

        QuoteReceiptStego.embed(pixels, payload)

        assertContentEquals(payload, QuoteReceiptStego.extract(pixels))
    }

    @Test
    fun imageFingerprintIgnoresCarrierBitsButDetectsVisiblePixelChanges() {
        val width = 24
        val height = 20
        val pixels = IntArray(width * height) { index ->
            (0xFF shl 24) or ((index * 11 and 0xFF) shl 16) or ((index * 19 and 0xFF) shl 8) or (index * 31 and 0xFF)
        }
        val originalFingerprint = QuoteReceiptStego.fingerprint(width, height, pixels)
        val payload = "Q-20261130-TEST0001".toByteArray(Charsets.UTF_8)

        QuoteReceiptStego.embed(pixels, payload)

        assertEquals(originalFingerprint, QuoteReceiptStego.fingerprint(width, height, pixels))
        pixels[width * 4 + 8] = pixels[width * 4 + 8] xor 0x0002_0000
        assertNotEquals(originalFingerprint, QuoteReceiptStego.fingerprint(width, height, pixels))
    }

    @Test
    fun stegoRejectsPayloadThatDoesNotFitInImage() {
        val pixels = IntArray(2) { 0xFF_11_22_33.toInt() }
        val error = runCatching { QuoteReceiptStego.embed(pixels, byteArrayOf(1, 2, 3)) }.exceptionOrNull()

        assertNotNull(error)
        assertNull(QuoteReceiptStego.extract(pixels))
    }
}
