// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import sk.pdf.app.elementeditor.ui.PageTransform
import java.util.UUID
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

// Where a mark goes on every page, as the reader sees the page (so it stays put on pages
// with their own /Rotate).
enum class MarkPlace {
    DIAGONAL,
    TOP_LEFT, TOP_CENTER, TOP_RIGHT,
    BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT,
}

// A line of text stamped on all pages: a watermark, a page number, a header or a footer.
// The text may hold {n} (this page's number), {N} (page count) and {date} (today).
// sizePt <= 0 means "pick a size": a diagonal watermark is sized to span the page.
class PageMark(
    val text: String,
    val place: MarkPlace,
    val sizePt: Float,
    val argb: Int,
    val bold: Boolean = false,
)

object PageMarks {

    private const val MARGIN_PT = 28f
    private const val LINE_FACTOR = 1.15f
    private const val DIAGONAL_DEG = 45
    private const val MAX_AUTO_SIZE = 220f
    private const val MIN_AUTO_SIZE = 12f

    fun expand(template: String, n: Int, total: Int, date: String): String =
        template
            .replace("{n}", n.toString())
            .replace("{N}", total.toString())
            .replace("{date}", date)
            .replace('\n', ' ')

    // The text box to bake on `page`. Throws when the font cannot encode the text, like
    // any other text box does.
    fun specFor(
        page: PDPage,
        font: PDFont,
        mark: PageMark,
        pageNumber: Int,
        pageTotal: Int,
        date: String,
    ): TextBoxSpec {
        val text = expand(mark.text, pageNumber, pageTotal, date)
        val crop = page.cropBox
        val rot = ((page.rotation % 360) + 360) % 360
        // At scale 1 the transform maps displayed points (from the top-left, y down) to
        // user space, which is exactly what is needed to place things "as seen".
        val t = PageTransform(crop.lowerLeftX, crop.lowerLeftY, crop.width, crop.height, rot, 1f)
        val sideways = rot == 90 || rot == 270
        val dispW = if (sideways) crop.height else crop.width
        val dispH = if (sideways) crop.width else crop.height
        val unit = font.getStringWidth(text) / 1000f // text width at size 1

        if (mark.place == MarkPlace.DIAGONAL) {
            val size = if (mark.sizePt > 0f) mark.sizePt
            else (0.62f * hypot(dispW, dispH) / unit.coerceAtLeast(0.01f)).coerceIn(MIN_AUTO_SIZE, MAX_AUTO_SIZE)
            val w = unit * size
            val angle = Math.toRadians((rot + DIAGONAL_DEG).toDouble())
            val c = cos(angle).toFloat()
            val s = sin(angle).toFloat()
            // The box turns about its top-left corner, so find the corner that puts the
            // middle of the glyphs on the middle of the page.
            val ly = -(TextBoxBaker.ascentOf(font) - 0.35f) * size
            val center = t.toPdf(dispW / 2f, dispH / 2f)
            return TextBoxSpec(
                id = UUID.randomUUID().toString(), text = text, family = TextFamily.SANS,
                bold = mark.bold, italic = false, sizePt = size, argb = mark.argb, align = 0, widthPt = 0f,
                x = center.x - (w / 2f * c - ly * s),
                topY = center.y - (w / 2f * s + ly * c),
                rotationDeg = rot + DIAGONAL_DEG,
                translucent = true,
            )
        }

        val size = if (mark.sizePt > 0f) mark.sizePt else 10f
        val w = unit * size
        val left = MARGIN_PT
        val dx = when (mark.place) {
            MarkPlace.TOP_LEFT, MarkPlace.BOTTOM_LEFT -> left
            MarkPlace.TOP_CENTER, MarkPlace.BOTTOM_CENTER -> (dispW - w) / 2f
            else -> dispW - MARGIN_PT - w
        }
        val top = when (mark.place) {
            MarkPlace.TOP_LEFT, MarkPlace.TOP_CENTER, MarkPlace.TOP_RIGHT -> MARGIN_PT
            else -> dispH - MARGIN_PT - size * LINE_FACTOR
        }
        val p = t.toPdf(dx, top)
        return TextBoxSpec(
            id = UUID.randomUUID().toString(), text = text, family = TextFamily.SANS,
            bold = mark.bold, italic = false, sizePt = size, argb = mark.argb, align = 0, widthPt = 0f,
            x = p.x, topY = p.y, rotationDeg = rot,
        )
    }
}
