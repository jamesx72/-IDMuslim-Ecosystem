package com.example.utils

import android.graphics.ImageFormat
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.PlanarYUVLuminanceSource
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lightweight luminance-only CameraX analyzer for smart low-light flash suggestions
 * on document capture screens (does not perform QR decoding).
 */
class LuminanceAnalyzer(
    private val reportIntervalMs: Long = 600L,
    private val isPaused: () -> Boolean = { false },
    private val onLuminanceUpdated: (avgLuma: Double) -> Unit
) : ImageAnalysis.Analyzer {

    private var packedBuffer = ByteArray(0)
    private var rowBuffer = ByteArray(0)
    private var lastReportAtMillis = 0L

    override fun analyze(image: ImageProxy) {
        try {
            if (isPaused()) return
            val now = System.currentTimeMillis()
            if (now - lastReportAtMillis < reportIntervalMs) return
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
            if (packedBuffer.size != neededSize) packedBuffer = ByteArray(neededSize)

            if (rowStride == width && buffer.remaining() >= neededSize) {
                buffer.get(packedBuffer, 0, neededSize)
            } else {
                if (rowBuffer.size < rowStride) rowBuffer = ByteArray(rowStride)
                for (row in 0 until height) {
                    val toRead = minOf(rowStride, buffer.remaining())
                    if (toRead <= 0) break
                    buffer.get(rowBuffer, 0, toRead)
                    System.arraycopy(rowBuffer, 0, packedBuffer, row * width, minOf(width, toRead))
                }
            }

            lastReportAtMillis = now
            val luma = IdMuslimCameraUtils.estimateAverageLuma(packedBuffer, width, height, sampleStep = 12)
            onLuminanceUpdated(luma)
        } catch (_: Exception) {
            // Never allow transient analyzer issues to crash the camera thread
        } finally {
            image.close()
        }
    }
}

/**
 * Optimized QR-only CameraX analyzer with:
 * - Pause predicate to drop frames cleanly when dialogs/tabs are inactive
 * - Fast center ROI crop (matching the viewfinder reticle) with full-frame fallback
 * - Zero full-frame Kotlin byte rotation overhead (ZXing QR finder patterns are rotation-invariant)
 * - Normal + GlobalHistogram + Inverted QR fallback (supports dark-theme QR displays)
 * - Ambient luminance telemetry for smart low-light torch suggestions
 * - Cooldown debounce so identical frames don't spam verification callbacks
 * - Guaranteed ImageProxy closing via try/finally to avoid stalling CameraX
 */
class QrCodeAnalyzer(
    private val cooldownMillis: Long = 900L,
    private val isPaused: () -> Boolean = { false },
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
            if (isPaused()) return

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
            if (packedBuffer.size != neededSize) packedBuffer = ByteArray(neededSize)

            val data = if (rowStride == width && buffer.remaining() >= neededSize) {
                buffer.get(packedBuffer, 0, neededSize)
                packedBuffer
            } else {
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
            val tryInverted = (frameCounter % 2L == 0L)

            // Fast path: centered square ROI matching the reticle (~74% of min dimension)
            val roiSize = (min(width, height) * 0.74f).roundToInt().coerceIn(1, min(width, height))
            val roiLeft = ((width - roiSize) / 2).coerceAtLeast(0)
            val roiTop = ((height - roiSize) / 2).coerceAtLeast(0)

            val roiSource = PlanarYUVLuminanceSource(
                data,
                width,
                height,
                roiLeft,
                roiTop,
                roiSize,
                roiSize,
                false
            )

            var decoded = IdMuslimCameraUtils.decodeQrFromLuminanceSource(
                reader = reader,
                source = roiSource,
                tryInverted = tryInverted
            )

            // Fallback to full frame every other frame for off-center or large QR codes
            if (decoded == null && frameCounter % 2L == 1L) {
                val fullSource = PlanarYUVLuminanceSource(
                    data,
                    width,
                    height,
                    0,
                    0,
                    width,
                    height,
                    false
                )
                decoded = IdMuslimCameraUtils.decodeQrFromLuminanceSource(
                    reader = reader,
                    source = fullSource,
                    tryInverted = false
                )
            }

            if (decoded.isNullOrBlank()) return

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
