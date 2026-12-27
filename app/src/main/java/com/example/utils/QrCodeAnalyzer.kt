package com.example.utils

import android.graphics.ImageFormat
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

class QrCodeAnalyzer(
    private val onQrCodeScanned: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val reader = MultiFormatReader()

    override fun analyze(image: ImageProxy) {
        if (image.format == ImageFormat.YUV_420_888 || image.format == ImageFormat.YUV_422_888 || image.format == ImageFormat.YUV_444_888) {
            val yPlane = image.planes[0]
            val buffer = yPlane.buffer
            buffer.rewind()
            val width = image.width
            val height = image.height
            val rowStride = yPlane.rowStride
            val data = if (rowStride == width && buffer.remaining() >= width * height) {
                ByteArray(width * height).also { buffer.get(it) }
            } else {
                val packed = ByteArray(width * height)
                val rowBuffer = ByteArray(rowStride)
                for (row in 0 until height) {
                    val toRead = minOf(rowStride, buffer.remaining())
                    if (toRead <= 0) break
                    buffer.get(rowBuffer, 0, toRead)
                    val copyLen = minOf(width, toRead)
                    System.arraycopy(rowBuffer, 0, packed, row * width, copyLen)
                }
                packed
            }

            val source = PlanarYUVLuminanceSource(
                data,
                width,
                height,
                0,
                0,
                width,
                height,
                false
            )
            val binaryBitmap = BinaryBitmap(HybridBinarizer(source))

            try {
                val result = reader.decode(binaryBitmap)
                onQrCodeScanned(result.text)
            } catch (_: NotFoundException) {
                // QR code not found in the frame
            } catch (_: Exception) {
                // Other scanning error
            } finally {
                reader.reset()
            }
        }
        image.close()
    }
}
