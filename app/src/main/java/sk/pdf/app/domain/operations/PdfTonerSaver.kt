// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.rendering.PDFRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.max
import kotlin.math.min

/** How the pages are recoloured. */
enum class TonerMode {
    /** Shades of gray (photos stay readable). */
    GRAYSCALE,

    /** Pure black on white (smallest file, best for text documents). */
    BLACK_WHITE
}

/**
 * @property dpi render resolution; lowered automatically for very large pages
 * @property lighten fade dark areas and backgrounds to save even more toner
 */
data class TonerConfig(
    val mode: TonerMode = TonerMode.GRAYSCALE,
    val dpi: Int = 150,
    val lighten: Boolean = false
)

/**
 * "Save toner": converts a PDF to grayscale or black & white.
 *
 * Every page is rendered, recoloured and stored as an image, so text is no longer selectable
 * or searchable in the result. Pages are processed one at a time to keep memory low.
 */
class PdfTonerSaver {

    /**
     * @return the number of converted pages
     */
    suspend fun convert(
        context: Context,
        inputUri: Uri,
        outputUri: Uri,
        config: TonerConfig = TonerConfig(),
        onProgress: (Float) -> Unit = {}
    ): Result<Int> = withContext(Dispatchers.IO) {
        var source: PDDocument? = null
        var target: PDDocument? = null

        try {
            val inputStream = context.contentResolver.openInputStream(inputUri)
                ?: return@withContext Result.failure(IllegalStateException("Cannot open input file"))
            source = inputStream.use { PDDocument.load(it, MemoryUsageSetting.setupTempFileOnly()) }

            val totalPages = source.numberOfPages
            if (totalPages == 0) {
                return@withContext Result.failure(IllegalStateException("PDF has no pages"))
            }

            target = PDDocument(MemoryUsageSetting.setupTempFileOnly())
            val renderer = PDFRenderer(source)

            for (pageIndex in 0 until totalPages) {
                ensureActive()

                val srcPage = source.getPage(pageIndex)
                val box = srcPage.cropBox
                val rotation = ((srcPage.rotation % 360) + 360) % 360
                val swap = rotation == 90 || rotation == 270
                val pageWidthPt = if (swap) box.height else box.width
                val pageHeightPt = if (swap) box.width else box.height

                // Cap the longest side of the bitmap so huge pages cannot exhaust memory
                val longestPt = max(pageWidthPt, pageHeightPt).coerceAtLeast(1f)
                val dpi = min(config.dpi.toFloat(), MAX_SIDE_PX * 72f / longestPt).coerceAtLeast(36f)

                val bitmap = renderer.renderImageWithDPI(pageIndex, dpi)
                try {
                    val image: PDImageXObject = when (config.mode) {
                        TonerMode.GRAYSCALE -> {
                            toGrayscaleInPlace(bitmap, config.lighten)
                            JPEGFactory.createFromImage(target, bitmap, JPEG_QUALITY)
                        }
                        TonerMode.BLACK_WHITE -> {
                            val gray = toGrayBytes(bitmap, config.lighten)
                            val threshold = otsuThreshold(gray)
                            val packed = packBlackWhite(gray, bitmap.width, bitmap.height, threshold)
                            PDImageXObject(
                                target,
                                ByteArrayInputStream(deflate(packed)),
                                COSName.FLATE_DECODE,
                                bitmap.width,
                                bitmap.height,
                                1,
                                PDDeviceGray.INSTANCE
                            )
                        }
                    }

                    val newPage = PDPage(PDRectangle(pageWidthPt, pageHeightPt))
                    target.addPage(newPage)
                    PDPageContentStream(target, newPage).use { cs ->
                        cs.drawImage(image, 0f, 0f, pageWidthPt, pageHeightPt)
                    }
                } finally {
                    bitmap.recycle()
                }

                onProgress((pageIndex + 1).toFloat() / totalPages)
            }

            val outputStream = context.contentResolver.openOutputStream(outputUri, "wt")
                ?: return@withContext Result.failure(IllegalStateException("Cannot open output file"))
            outputStream.use {
                target.save(it)
                it.flush()
            }

            Result.success(totalPages)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            Result.failure(IllegalStateException("Not enough memory. Try a lower quality (DPI).", e))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            try { target?.close() } catch (_: Exception) {}
            try { source?.close() } catch (_: Exception) {}
        }
    }

    // ---- pixel helpers ------------------------------------------------------------------

    /** Luma of an ARGB pixel (blended over white if it is translucent), optionally lightened. */
    private fun grayOf(pixel: Int, lighten: Boolean): Int {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        var gray = (r * 299 + g * 587 + b * 114) / 1000
        val alpha = (pixel ushr 24) and 0xFF
        if (alpha < 255) gray = (gray * alpha + 255 * (255 - alpha)) / 255
        if (lighten) gray = 255 - (255 - gray) * 6 / 10
        return gray.coerceIn(0, 255)
    }

    private fun toGrayscaleInPlace(bitmap: Bitmap, lighten: Boolean) {
        val width = bitmap.width
        val height = bitmap.height
        val row = IntArray(width)
        for (y in 0 until height) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            for (x in 0 until width) {
                val g = grayOf(row[x], lighten)
                row[x] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
            }
            bitmap.setPixels(row, 0, width, 0, y, width, 1)
        }
    }

    private fun toGrayBytes(bitmap: Bitmap, lighten: Boolean): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val gray = ByteArray(width * height)
        val row = IntArray(width)
        for (y in 0 until height) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            val offset = y * width
            for (x in 0 until width) {
                gray[offset + x] = grayOf(row[x], lighten).toByte()
            }
        }
        return gray
    }

    /** Otsu's method, clamped so an almost blank page does not turn into a black page. */
    private fun otsuThreshold(gray: ByteArray): Int {
        val histogram = IntArray(256)
        for (b in gray) histogram[b.toInt() and 0xFF]++

        val total = gray.size.toLong()
        var sumAll = 0L
        for (i in 0 until 256) sumAll += i.toLong() * histogram[i]

        var sumBackground = 0L
        var weightBackground = 0L
        var bestVariance = -1.0
        var best = 128

        for (t in 0 until 256) {
            weightBackground += histogram[t]
            if (weightBackground == 0L) continue
            val weightForeground = total - weightBackground
            if (weightForeground == 0L) break

            sumBackground += t.toLong() * histogram[t]
            val meanBackground = sumBackground.toDouble() / weightBackground
            val meanForeground = (sumAll - sumBackground).toDouble() / weightForeground
            val diff = meanBackground - meanForeground
            val variance = weightBackground.toDouble() * weightForeground.toDouble() * diff * diff
            if (variance > bestVariance) {
                bestVariance = variance
                best = t
            }
        }
        return best.coerceIn(110, 200)
    }

    /** 1 bit per pixel, rows padded to whole bytes; in DeviceGray 1 = white, 0 = black. */
    private fun packBlackWhite(gray: ByteArray, width: Int, height: Int, threshold: Int): ByteArray {
        val rowBytes = (width + 7) / 8
        val packed = ByteArray(rowBytes * height)
        for (y in 0 until height) {
            val grayOffset = y * width
            val packedOffset = y * rowBytes
            for (x in 0 until width) {
                if ((gray[grayOffset + x].toInt() and 0xFF) > threshold) {
                    val index = packedOffset + (x shr 3)
                    packed[index] = (packed[index].toInt() or (0x80 shr (x and 7))).toByte()
                }
            }
        }
        return packed
    }

    private fun deflate(data: ByteArray): ByteArray {
        val buffer = ByteArrayOutputStream(data.size / 8 + 64)
        val deflater = Deflater(6)
        try {
            DeflaterOutputStream(buffer, deflater).use { it.write(data) }
        } finally {
            deflater.end()
        }
        return buffer.toByteArray()
    }

    private companion object {
        const val MAX_SIDE_PX = 4096f
        const val JPEG_QUALITY = 0.85f
    }
}
