// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Margins to cut off, in millimetres, as seen on the displayed (rotated) page. */
data class CropMargins(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

/** Which pages are cropped (1-based numbering: page 1 is odd). */
enum class CropPageFilter {
    ALL,
    ODD,
    EVEN
}

/**
 * Crops pages by shrinking their CropBox. This hides the outer part of the page in viewers
 * and printers; it does not delete the content (use redaction for that).
 */
class PdfCropper {

    /**
     * @param marginsMm margins in mm, relative to how the page is displayed
     * @param pageFilter which pages to crop
     * @param onProgress progress callback (0.0 to 1.0)
     * @return number of cropped pages
     */
    suspend fun cropPages(
        context: Context,
        inputUri: Uri,
        outputUri: Uri,
        marginsMm: CropMargins,
        pageFilter: CropPageFilter = CropPageFilter.ALL,
        onProgress: (Float) -> Unit = {}
    ): Result<Int> = withContext(Dispatchers.IO) {
        var document: PDDocument? = null

        try {
            if (marginsMm.left < 0f || marginsMm.top < 0f || marginsMm.right < 0f || marginsMm.bottom < 0f) {
                return@withContext Result.failure(
                    IllegalArgumentException("Margins must not be negative")
                )
            }

            val inputStream = context.contentResolver.openInputStream(inputUri)
                ?: return@withContext Result.failure(
                    IllegalStateException("Cannot open input file")
                )

            document = inputStream.use { PDDocument.load(it, MemoryUsageSetting.setupTempFileOnly()) }
            val totalPages = document.numberOfPages

            if (totalPages == 0) {
                return@withContext Result.failure(
                    IllegalStateException("PDF has no pages")
                )
            }

            val l = marginsMm.left * MM_TO_PT
            val t = marginsMm.top * MM_TO_PT
            val r = marginsMm.right * MM_TO_PT
            val b = marginsMm.bottom * MM_TO_PT

            var cropped = 0
            for (pageIndex in 0 until totalPages) {
                ensureActive()

                val pageNumber = pageIndex + 1
                val selected = when (pageFilter) {
                    CropPageFilter.ALL -> true
                    CropPageFilter.ODD -> pageNumber % 2 == 1
                    CropPageFilter.EVEN -> pageNumber % 2 == 0
                }

                if (selected) {
                    val page = document.getPage(pageIndex)
                    val rotation = ((page.rotation % 360) + 360) % 360

                    // Visual margins -> margins in the unrotated page coordinate system.
                    val left: Float
                    val top: Float
                    val right: Float
                    val bottom: Float
                    when (rotation) {
                        90 -> { left = t; top = r; right = b; bottom = l }
                        180 -> { left = r; top = b; right = l; bottom = t }
                        270 -> { left = b; top = l; right = t; bottom = r }
                        else -> { left = l; top = t; right = r; bottom = b }
                    }

                    val base = page.cropBox
                    val newWidth = base.width - left - right
                    val newHeight = base.height - top - bottom
                    if (newWidth < MIN_SIZE_PT || newHeight < MIN_SIZE_PT) {
                        return@withContext Result.failure(
                            IllegalArgumentException(
                                "The margins are too large for page $pageNumber - nothing would be left of it"
                            )
                        )
                    }

                    page.cropBox = PDRectangle(
                        base.lowerLeftX + left,
                        base.lowerLeftY + bottom,
                        newWidth,
                        newHeight
                    )
                    cropped++
                }

                onProgress((pageIndex + 1).toFloat() / totalPages)
            }

            if (cropped == 0) {
                return@withContext Result.failure(
                    IllegalArgumentException("No pages matched the selected range")
                )
            }

            val outputStream = context.contentResolver.openOutputStream(outputUri)
                ?: return@withContext Result.failure(
                    IllegalStateException("Cannot open output file")
                )
            outputStream.use {
                document.save(it)
                it.flush()
            }

            Result.success(cropped)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            try {
                document?.close()
            } catch (_: Exception) {
            }
        }
    }

    private companion object {
        const val MM_TO_PT = 72f / 25.4f
        const val MIN_SIZE_PT = 10f
    }
}
