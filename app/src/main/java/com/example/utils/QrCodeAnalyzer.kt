package com.example.utils

import android.graphics.ImageFormat
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.PlanarYUVLuminanceSource

/**
 * Optimized QR-only CameraX analyzer with:
 * - Dedicated QR_CODE + UTF-8 + TRY_HARDER hints
 * - Safe buffer packing and reusable plane arrays
 * - Rotation-aware luminance extraction (portrait/landscape/upside-down)
 * - Normal + GlobalHistogram + Inverted QR fallback (supports dark-theme QR displays)
 * - Ambient luminance telemetry for smart low-light torch suggestions
 * - Cooldown debounce so identical frames don't spam verification callbacks
 * - Guaranteed ImageProxy closing via try/finally to avoid stalling CameraX
 */
class QrCodeAnalyzer(
    private val cooldownMillis: Long = 900L,
    private val onLuminanceUpdated: ((avgLuma: Double) -> Unit)? = null,
    private val onQrCodeScanned: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val reader = IdMuslimCameraUtils.buildQrReader()
    private var packedBuffer = ByteArray(0)
    private var rowBuffer = ByteArray(0)
    private var frameCounter = 0L
    private var lastDecodedValue: String? = null
    private var lastDecodedAtMillis = 0L
    private var lastLumaReportAtMillis = 0L

    override fun analyze(image: ImageProxy) {
        try {
            val format = image.format
            if (
                format != ImageFormat.YUV_420_888 &&
                format != ImageFormat.YUV_422_888 &&
                format != ImageFormat.YUV_444_888
            ) {
                return
            }

            val width = image.width
            val height = image.height
            if (width <= 0 || height <= 0) return

            val yPlane = image.planes[0]
            val buffer = yPlane.buffer
            buffer.rewind()
            val rowStride = yPlane.rowStride
            val neededSize = width * height

            val data = if (rowStride == width && buffer.remaining() >= neededSize) {
                if (packedBuffer.size != neededSize) packedBuffer = ByteArray(neededSize)
                buffer.get(packedBuffer, 0, neededSize)
                packedBuffer
            } else {
                if (packedBuffer.size != neededSize) packedBuffer = ByteArray(neededSize)
                if (rowBuffer.size < rowStride) rowBuffer = ByteArray(rowStride)
                for (row in 0 until height) {
                    val toRead = minOf(rowStride, buffer.remaining())
                    if (toRead <= 0) break
                    buffer.get(rowBuffer, 0, toRead)
                    val copyLen = minOf(width, toRead)
                    System.arraycopy(rowBuffer, 0, packedBuffer, row * width, copyLen)
                }
                packedBuffer
            }

            val now = System.currentTimeMillis()
            if (onLuminanceUpdated != null && now - lastLumaReportAtMillis >= 500L) {
                lastLumaReportAtMillis = now
                val luma = IdMuslimCameraUtils.estimateAverageLuma(data, width, height, sampleStep = 10)
                onLuminanceUpdated.invoke(luma)
            }

            frameCounter++
            val rotation = image.imageInfo.rotationDegrees
            val (orientedData, orientedWidth, orientedHeight) =
                IdMuslimCameraUtils.rotateLuminance(data, width, height, rotation)

            val source = PlanarYUVLuminanceSource(
                orientedData,
                orientedWidth,
                orientedHeight,
                0,
                0,
                orientedWidth,
                orientedHeight,
                false
            )

            // Check inverted luminance on every second frame to keep latency crisp while saving CPU
            val tryInverted = (frameCounter % 2L == 0L)
            val decoded = IdMuslimCameraUtils.decodeQrFromLuminanceSource(
                reader = reader,
                source = source,
                tryInverted = tryInverted
            ) ?: return

            val isDuplicateInCooldown = decoded == lastDecodedValue &&
                (now - lastDecodedAtMillis) < cooldownMillis
            if (!isDuplicateInCooldown) {
                lastDecodedValue = decoded
                lastDecodedAtMillis = now
                onQrCodeScanned(decoded)
            }
        } catch (_: Exception) {
            // Never allow transient decoder issues to crash the analyzer thread
        } finally {
            reader.reset()
            image.close()
        }
    }
}
