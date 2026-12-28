package com.example.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class CropBounds(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * Pure, testable image and camera utility helpers shared across IDMuslim camera screens.
 */
object IdMuslimCameraUtils {

    const val LOW_LIGHT_LUMA_THRESHOLD = 48.0
    const val LOW_LIGHT_CLEAR_THRESHOLD = 66.0

    /**
     * Hysteresis helper to avoid flickering the low-light torch suggestion chip.
     */
    fun shouldSuggestTorch(avgLuma: Double, currentlySuggested: Boolean): Boolean {
        if (avgLuma.isNaN() || avgLuma < 0.0) return currentlySuggested
        return if (currentlySuggested) {
            avgLuma < LOW_LIGHT_CLEAR_THRESHOLD
        } else {
            avgLuma < LOW_LIGHT_LUMA_THRESHOLD
        }
    }

    /**
     * Computes average luminance (0..255) by sampling a Y plane with fixed stride for speed.
     */
    fun estimateAverageLuma(
        yData: ByteArray,
        width: Int,
        height: Int,
        sampleStep: Int = 8
    ): Double {
        if (width <= 0 || height <= 0 || yData.isEmpty()) return 128.0
        val step = sampleStep.coerceAtLeast(1)
        var sum = 0L
        var count = 0L
        var row = 0
        while (row < height) {
            val rowOffset = row * width
            var col = 0
            while (col < width) {
                val idx = rowOffset + col
                if (idx >= yData.size) break
                sum += (yData[idx].toInt() and 0xFF)
                count++
                col += step
            }
            row += step
        }
        return if (count > 0L) sum.toDouble() / count.toDouble() else 128.0
    }

    /**
     * Computes a power-of-two sample size so decoded bitmaps stay safely bounded in memory.
     */
    fun computeInSampleSize(srcWidth: Int, srcHeight: Int, maxDimension: Int): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || maxDimension <= 0) return 1
        val largest = max(srcWidth, srcHeight)
        var sample = 1
        while ((largest / sample) > maxDimension) {
            sample *= 2
        }
        return sample
    }

    /**
     * Computes a safe center crop rectangle guaranteed to stay within bitmap bounds.
     */
    fun computeSafeCropBounds(
        width: Int,
        height: Int,
        insetFraction: Float = 0.05f
    ): CropBounds {
        if (width <= 2 || height <= 2) {
            return CropBounds(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
        }
        val clampedInset = insetFraction.coerceIn(0f, 0.35f)
        val x = (width * clampedInset).roundToInt().coerceIn(0, width - 2)
        val y = (height * clampedInset).roundToInt().coerceIn(0, height - 2)
        val cropW = (width - x * 2).coerceIn(1, width - x)
        val cropH = (height - y * 2).coerceIn(1, height - y)
        return CropBounds(x, y, cropW, cropH)
    }

    /**
     * Returns EXIF rotation degrees (0, 90, 180, 270) for a given image URI, or 0 if unavailable.
     */
    fun readExifRotationDegrees(context: Context, uri: Uri): Float {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (_: Exception) {
            0f
        }
    }

    /**
     * Decodes a URI safely on [Dispatchers.IO], respecting EXIF orientation and memory bounds.
     */
    suspend fun decodeSampledBitmap(
        context: Context,
        uri: Uri,
        maxDimension: Int = 1920
    ): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val rawBitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return@withContext null

            val exifRotation = readExifRotationDegrees(context, uri)
            if (exifRotation != 0f) {
                val matrix = Matrix().apply { postRotate(exifRotation) }
                val rotated = Bitmap.createBitmap(
                    rawBitmap,
                    0,
                    0,
                    rawBitmap.width,
                    rawBitmap.height,
                    matrix,
                    true
                )
                if (rotated !== rawBitmap) rawBitmap.recycle()
                rotated
            } else {
                rawBitmap
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Applies user rotation and optional center crop off the main thread and writes a JPEG to cacheDir.
     */
    suspend fun processAndSaveDocumentImage(
        context: Context,
        sourceUri: Uri,
        userRotationDegrees: Float,
        applyCrop: Boolean,
        maxDimension: Int = 2048,
        jpegQuality: Int = 90
    ): Uri? = withContext(Dispatchers.IO) {
        val baseBitmap = decodeSampledBitmap(context, sourceUri, maxDimension) ?: return@withContext null
        var current = baseBitmap
        try {
            val normalizedRotation = ((userRotationDegrees % 360f) + 360f) % 360f
            if (normalizedRotation != 0f) {
                val matrix = Matrix().apply { postRotate(normalizedRotation) }
                val rotated = Bitmap.createBitmap(current, 0, 0, current.width, current.height, matrix, true)
                if (rotated !== current) current.recycle()
                current = rotated
            }

            if (applyCrop) {
                val crop = computeSafeCropBounds(current.width, current.height, insetFraction = 0.06f)
                val cropped = Bitmap.createBitmap(current, crop.x, crop.y, crop.width, crop.height)
                if (cropped !== current) current.recycle()
                current = cropped
            }

            val outputFile = File(context.cacheDir, "processed_doc_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outputFile).use { fos ->
                current.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(50, 96), fos)
                fos.flush()
            }
            Uri.fromFile(outputFile)
        } catch (_: Exception) {
            null
        } finally {
            if (!current.isRecycled) {
                current.recycle()
            }
        }
    }

    /**
     * Decodes a QR code string from a [LuminanceSource], trying standard, global histogram,
     * and inverted luminance modes so both light-mode and dark-mode QR displays work reliably.
     */
    fun decodeQrFromLuminanceSource(
        reader: MultiFormatReader,
        source: LuminanceSource,
        tryInverted: Boolean = true
    ): String? {
        val candidates = buildList {
            add(BinaryBitmap(HybridBinarizer(source)))
            add(BinaryBitmap(GlobalHistogramBinarizer(source)))
            if (tryInverted) {
                val inverted = source.invert()
                add(BinaryBitmap(HybridBinarizer(inverted)))
            }
        }
        for (bitmap in candidates) {
            try {
                val result = reader.decodeWithState(bitmap)
                val text = result?.text
                if (!text.isNullOrBlank()) return text
            } catch (_: NotFoundException) {
                // Try next binarizer strategy
            } catch (_: Exception) {
                // Ignore malformed frame candidate
            } finally {
                reader.reset()
            }
        }
        return null
    }

    fun buildQrReader(): MultiFormatReader {
        return MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.CHARACTER_SET to "UTF-8",
                    DecodeHintType.TRY_HARDER to true
                )
            )
        }
    }

    /**
     * Decodes a QR code directly from a gallery/Photo Picker [Uri] off the main thread.
     */
    suspend fun decodeQrFromUri(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        val bitmap = decodeSampledBitmap(context, uri, maxDimension = 1400) ?: return@withContext null
        try {
            decodeQrFromBitmap(bitmap)
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    fun decodeQrFromBitmap(bitmap: Bitmap): String? {
        return try {
            val width = bitmap.width
            val height = bitmap.height
            if (width <= 0 || height <= 0) return null
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val source = RGBLuminanceSource(width, height, pixels)
            val reader = buildQrReader()
            decodeQrFromLuminanceSource(reader, source, tryInverted = true)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Rotates a packed single-channel YUV luminance buffer clockwise by 90, 180, or 270 degrees.
     */
    fun rotateLuminance(
        data: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int
    ): Triple<ByteArray, Int, Int> {
        val normalized = ((rotationDegrees % 360) + 360) % 360
        if (normalized == 0 || width <= 0 || height <= 0 || data.size < width * height) {
            return Triple(data, width, height)
        }
        return when (normalized) {
            90 -> {
                val out = ByteArray(width * height)
                for (y in 0 until height) {
                    val srcRow = y * width
                    val dstX = height - 1 - y
                    for (x in 0 until width) {
                        out[x * height + dstX] = data[srcRow + x]
                    }
                }
                Triple(out, height, width)
            }
            180 -> {
                val out = ByteArray(width * height)
                val last = width * height - 1
                for (i in 0 until width * height) {
                    out[last - i] = data[i]
                }
                Triple(out, width, height)
            }
            270 -> {
                val out = ByteArray(width * height)
                for (y in 0 until height) {
                    val srcRow = y * width
                    for (x in 0 until width) {
                        out[(width - 1 - x) * height + y] = data[srcRow + x]
                    }
                }
                Triple(out, height, width)
            }
            else -> Triple(data, width, height)
        }
    }
}
