// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText

// A pinned sticky note: a standard PDF /Text annotation, so it stays a real
// comment in any other reader. x, y is the pin's center in PDF user space.
class NoteItem(val index: Int, val text: String, val x: Float, val y: Float)

object NoteEditor {

    const val SIZE_PT = 20f

    fun list(page: PDPage): List<NoteItem> {
        val annotations = try {
            page.annotations
        } catch (_: Exception) {
            return emptyList()
        }
        val out = ArrayList<NoteItem>()
        for ((i, a) in annotations.withIndex()) {
            if (a !is PDAnnotationText) continue
            val r = a.rectangle ?: continue
            out.add(NoteItem(i, a.contents ?: "", (r.lowerLeftX + r.upperRightX) / 2f, (r.lowerLeftY + r.upperRightY) / 2f))
        }
        return out
    }

    fun add(page: PDPage, x: Float, y: Float, text: String) {
        val list = annotationsOf(page)
        list.add(build(x - SIZE_PT / 2f, y - SIZE_PT / 2f, text))
        page.annotations = list
    }

    // Replaced by a new annotation rather than edited in place, so a snapshot taken
    // before the edit still holds the old text.
    fun replace(page: PDPage, index: Int, text: String) {
        val list = annotationsOf(page)
        val old = list.getOrNull(index) as? PDAnnotationText ?: return
        val r = old.rectangle ?: return
        list[index] = build(r.lowerLeftX, r.lowerLeftY, text)
        page.annotations = list
    }

    fun remove(page: PDPage, index: Int) {
        val list = annotationsOf(page)
        if (index !in list.indices) return
        list.removeAt(index)
        page.annotations = list
    }

    fun snapshot(page: PDPage): List<PDAnnotation> = annotationsOf(page)

    fun restore(page: PDPage, annotations: List<PDAnnotation>) {
        page.annotations = annotations
    }

    private fun annotationsOf(page: PDPage): MutableList<PDAnnotation> =
        try {
            page.annotations.toMutableList()
        } catch (_: Exception) {
            ArrayList()
        }

    private fun build(left: Float, bottom: Float, text: String): PDAnnotationText {
        val ann = PDAnnotationText()
        ann.contents = text
        ann.setName(PDAnnotationText.NAME_COMMENT)
        ann.color = PDColor(floatArrayOf(1f, 1f, 0f), PDDeviceRGB.INSTANCE)
        val rect = PDRectangle()
        rect.lowerLeftX = left
        rect.lowerLeftY = bottom
        rect.upperRightX = left + SIZE_PT
        rect.upperRightY = bottom + SIZE_PT
        ann.rectangle = rect
        return ann
    }
}
