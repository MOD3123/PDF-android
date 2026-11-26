// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import kotlin.math.max
import kotlin.math.min

/**
 * Android's PdfRenderer (pdfium without a form-fill environment) does not draw form widgets, so
 * text fields, checkboxes, dropdowns and so on are invisible in the viewer and the element editor.
 * This reads the widgets of a page with PDFBox and paints them onto the rendered bitmap.
 *
 * Widget geometry is kept in "page space": points of the *displayed* page (rotation applied),
 * origin top-left, y down - the same space the render matrices use.
 */
object FormOverlay {

    enum class Kind { TEXT, CHECK, RADIO, CHOICE, SIGNATURE }

    class Widget(
        val kind: Kind,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val text: String,
        val on: Boolean
    )

    /** Widgets of one page; empty when there are none or the page cannot be read. */
    fun read(doc: PDDocument, pageIndex: Int): List<Widget> {
        return try {
            if (pageIndex !in 0 until doc.numberOfPages) return emptyList()
            val page = doc.getPage(pageIndex)
            val annots = page.annotations
            if (annots.isEmpty()) return emptyList()

            val box = page.cropBox ?: page.mediaBox
            val rotation = ((page.rotation % 360) + 360) % 360
            val quarter = rotation == 90 || rotation == 270
            val dispW = if (quarter) box.height else box.width
            val dispH = if (quarter) box.width else box.height

            val out = ArrayList<Widget>()
            for (annot in annots) {
                if (annot !is PDAnnotationWidget) continue
                if (annot.isHidden || annot.isNoView) continue
                val rect = annot.rectangle ?: continue
                val dict = annot.cosObject

                val kind = kindOf(dict) ?: continue

                // unrotated top-left fractions of the crop box
                val a0 = (rect.lowerLeftX - box.lowerLeftX) / box.width
                val a1 = (rect.upperRightX - box.lowerLeftX) / box.width
                val b0 = (box.upperRightY - rect.upperRightY) / box.height
                val b1 = (box.upperRightY - rect.lowerLeftY) / box.height

                fun map(a: Float, b: Float): Pair<Float, Float> = when (rotation) {
                    90 -> (1f - b) to a
                    180 -> (1f - a) to (1f - b)
                    270 -> b to (1f - a)
                    else -> a to b
                }
                val p = map(a0, b0)
                val q = map(a1, b1)
                val l = min(p.first, q.first) * dispW
                val r = max(p.first, q.first) * dispW
                val t = min(p.second, q.second) * dispH
                val btm = max(p.second, q.second) * dispH
                if (r - l < 1f || btm - t < 1f) continue

                val on = (dict.getDictionaryObject(COSName.AS) as? COSName)
                    ?.name?.let { it != "Off" } ?: false
                out.add(Widget(kind, l, t, r, btm, valueText(dict), on))
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun kindOf(dict: COSDictionary): Kind? {
        val ft = (inherited(dict, COSName.FT) as? COSName)?.name ?: return null
        val flags = (inherited(dict, COSName.FF) as? com.tom_roush.pdfbox.cos.COSNumber)?.intValue() ?: 0
        return when (ft) {
            "Tx" -> Kind.TEXT
            "Ch" -> Kind.CHOICE
            "Sig" -> Kind.SIGNATURE
            "Btn" -> when {
                flags and (1 shl 16) != 0 -> null // push button: has its own look
                flags and (1 shl 15) != 0 -> Kind.RADIO
                else -> Kind.CHECK
            }
            else -> null
        }
    }

    private fun valueText(dict: COSDictionary): String {
        return when (val v = inherited(dict, COSName.V)) {
            is COSString -> v.string
            is COSName -> v.name
            is COSArray -> (v.getObject(0) as? COSString)?.string ?: ""
            else -> ""
        }
    }

    /** Looks a key up on the widget, then up its /Parent chain (field attributes are inherited). */
    private fun inherited(dict: COSDictionary, key: COSName): COSBase? {
        var cur: COSDictionary? = dict
        var depth = 0
        while (cur != null && depth++ < 32) {
            cur.getDictionaryObject(key)?.let { return it }
            cur = cur.getDictionaryObject(COSName.PARENT) as? COSDictionary
        }
        return null
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(60, 120, 150, 255)
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.rgb(40, 60, 140)
        strokeWidth = 0.8f
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
    }
    private val inkLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.BLACK
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }

    /**
     * Paints [widgets] onto [bitmap]. [matrix] is the transform that was given to PdfRenderer
     * (page points -> bitmap pixels); with null the page was scaled to fill the bitmap, so
     * [pageW] x [pageH] (points) give the scale.
     */
    fun draw(bitmap: Bitmap, widgets: List<Widget>, matrix: Matrix?, pageW: Float, pageH: Float) {
        if (widgets.isEmpty() || bitmap.isRecycled || !bitmap.isMutable) return
        val canvas = Canvas(bitmap)
        if (matrix != null) {
            canvas.concat(matrix)
        } else if (pageW > 0f && pageH > 0f) {
            canvas.scale(bitmap.width / pageW, bitmap.height / pageH)
        }
        for (w in widgets) drawWidget(canvas, w)
    }

    private fun drawWidget(canvas: Canvas, w: Widget) {
        val r = RectF(w.left, w.top, w.right, w.bottom)
        val h = r.height()
        val cx = r.centerX()
        val cy = r.centerY()

        when (w.kind) {
            Kind.RADIO -> {
                val rad = min(r.width(), h) / 2f - 0.5f
                canvas.drawCircle(cx, cy, rad, fill)
                canvas.drawCircle(cx, cy, rad, stroke)
                if (w.on) canvas.drawCircle(cx, cy, rad * 0.45f, ink)
            }
            Kind.CHECK -> {
                canvas.drawRect(r, fill)
                canvas.drawRect(r, stroke)
                if (w.on) {
                    inkLine.strokeWidth = max(1.2f, min(r.width(), h) / 9f)
                    canvas.drawLine(r.left + r.width() * 0.2f, r.top + h * 0.2f, r.right - r.width() * 0.2f, r.bottom - h * 0.2f, inkLine)
                    canvas.drawLine(r.left + r.width() * 0.2f, r.bottom - h * 0.2f, r.right - r.width() * 0.2f, r.top + h * 0.2f, inkLine)
                }
            }
            else -> {
                canvas.drawRect(r, fill)
                canvas.drawRect(r, stroke)
                var textRight = r.right - 1.5f
                if (w.kind == Kind.CHOICE) {
                    // drop-down arrow
                    val aw = min(h * 0.6f, 9f)
                    val ax = r.right - aw - 2f
                    val path = Path().apply {
                        moveTo(ax, cy - aw * 0.2f)
                        lineTo(ax + aw, cy - aw * 0.2f)
                        lineTo(ax + aw / 2f, cy + aw * 0.3f)
                        close()
                    }
                    canvas.drawPath(path, ink)
                    textRight = ax - 1.5f
                }
                if (w.text.isNotEmpty() && w.kind != Kind.SIGNATURE) {
                    val size = min(max(h * 0.62f, 5f), 14f)
                    textPaint.textSize = size
                    canvas.save()
                    canvas.clipRect(r.left + 1f, r.top, textRight, r.bottom)
                    val first = w.text.lineSequence().firstOrNull() ?: ""
                    canvas.drawText(first, r.left + 2f, cy + size * 0.35f, textPaint)
                    canvas.restore()
                }
            }
        }
    }
}
