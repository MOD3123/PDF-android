// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - package/namespace renamed.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

object OcrDpiUtil {
    private const val DEFAULT_DPI = 200f
    private const val MAX_PIXELS = 4_000_000

    fun getSafeOcrDpi(pageWidthPoints: Float, pageHeightPoints: Float): Float {
        val targetPixelsAtDefault = ((pageWidthPoints * DEFAULT_DPI / 72f) * (pageHeightPoints * DEFAULT_DPI / 72f)).toInt()
        if (targetPixelsAtDefault <= MAX_PIXELS) return DEFAULT_DPI

        val scale = kotlin.math.sqrt(MAX_PIXELS.toFloat() / targetPixelsAtDefault.toFloat())
        return (DEFAULT_DPI * scale).coerceIn(120f, DEFAULT_DPI)
    }
}
