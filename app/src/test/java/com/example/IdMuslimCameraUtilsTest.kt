package com.example

import com.example.utils.IdMuslimCameraUtils
import com.google.zxing.BarcodeFormat
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdMuslimCameraUtilsTest {

    @Test
    fun shouldSuggestTorchUsesHysteresisAndIgnoresInvalidValues() {
        assertTrue(IdMuslimCameraUtils.shouldSuggestTorch(30.0, currentlySuggested = false))
        assertFalse(IdMuslimCameraUtils.shouldSuggestTorch(55.0, currentlySuggested = false))
        assertTrue(IdMuslimCameraUtils.shouldSuggestTorch(55.0, currentlySuggested = true))
        assertFalse(IdMuslimCameraUtils.shouldSuggestTorch(80.0, currentlySuggested = true))
        assertTrue(IdMuslimCameraUtils.shouldSuggestTorch(Double.NaN, currentlySuggested = true))
        assertFalse(IdMuslimCameraUtils.shouldSuggestTorch(-5.0, currentlySuggested = false))
    }

    @Test
    fun estimateAverageLumaComputesDarkAndBrightFrames() {
        val dark = ByteArray(100 * 100) { 20.toByte() }
        val bright = ByteArray(100 * 100) { 220.toByte() }
        assertEquals(20.0, IdMuslimCameraUtils.estimateAverageLuma(dark, 100, 100), 0.1)
        assertEquals(220.0, IdMuslimCameraUtils.estimateAverageLuma(bright, 100, 100), 0.1)
        assertEquals(128.0, IdMuslimCameraUtils.estimateAverageLuma(ByteArray(0), 0, 0), 0.1)
    }

    @Test
    fun computeInSampleSizeBoundsLargeImages() {
        assertEquals(1, IdMuslimCameraUtils.computeInSampleSize(1280, 720, 1920))
        assertEquals(2, IdMuslimCameraUtils.computeInSampleSize(3840, 2160, 1920))
        assertEquals(4, IdMuslimCameraUtils.computeInSampleSize(6000, 4000, 1920))
        assertEquals(1, IdMuslimCameraUtils.computeInSampleSize(0, 0, 1920))
    }

    @Test
    fun computeSafeCropBoundsStaysWithinDimensions() {
        val normal = IdMuslimCameraUtils.computeSafeCropBounds(1000, 600, insetFraction = 0.05f)
        assertEquals(50, normal.x)
        assertEquals(30, normal.y)
        assertEquals(900, normal.width)
        assertEquals(540, normal.height)

        val tiny = IdMuslimCameraUtils.computeSafeCropBounds(1, 1, insetFraction = 0.25f)
        assertEquals(0, tiny.x)
        assertEquals(0, tiny.y)
        assertEquals(1, tiny.width)
        assertEquals(1, tiny.height)
    }

    @Test
    fun rotateLuminanceFullTurnRestoresOriginalBuffer() {
        val width = 3
        val height = 2
        val original = byteArrayOf(1, 2, 3, 4, 5, 6)

        val (r90, w90, h90) = IdMuslimCameraUtils.rotateLuminance(original, width, height, 90)
        assertEquals(2, w90)
        assertEquals(3, h90)
        assertArrayEquals(byteArrayOf(4, 1, 5, 2, 6, 3), r90)

        val (r180, w180, h180) = IdMuslimCameraUtils.rotateLuminance(r90, w90, h90, 90)
        assertEquals(3, w180)
        assertEquals(2, h180)
        assertArrayEquals(byteArrayOf(6, 5, 4, 3, 2, 1), r180)

        val (r360, w360, h360) = IdMuslimCameraUtils.rotateLuminance(r180, w180, h180, 180)
        assertEquals(width, w360)
        assertEquals(height, h360)
        assertArrayEquals(original, r360)
    }

    @Test
    fun decodeQrFromLuminanceSourceSupportsNormalAndInvertedQr() {
        val payload = "IDMUSLIM:HALAL:CERT-2026-001"
        val size = 240
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size)
        val normalY = ByteArray(size * size)
        val invertedY = ByteArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val isDark = matrix.get(x, y)
                normalY[y * size + x] = if (isDark) 0.toByte() else 255.toByte()
                invertedY[y * size + x] = if (isDark) 255.toByte() else 0.toByte()
            }
        }

        val reader = IdMuslimCameraUtils.buildQrReader()
        val normalSrc = PlanarYUVLuminanceSource(normalY, size, size, 0, 0, size, size, false)
        val invertedSrc = PlanarYUVLuminanceSource(invertedY, size, size, 0, 0, size, size, false)

        assertEquals(
            payload,
            IdMuslimCameraUtils.decodeQrFromLuminanceSource(reader, normalSrc, tryInverted = false)
        )
        assertEquals(
            payload,
            IdMuslimCameraUtils.decodeQrFromLuminanceSource(reader, invertedSrc, tryInverted = true)
        )
    }
}
