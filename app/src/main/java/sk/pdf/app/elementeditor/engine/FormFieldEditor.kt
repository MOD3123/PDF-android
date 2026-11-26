// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import java.util.IdentityHashMap

enum class FormFieldKind { TEXT, CHECK, RADIO, CHOICE, BUTTON, SIGNATURE, OTHER }

/**
 * A form field widget on a page. Form fields are annotations, not drawing operators, so they
 * never show up in the content-stream tree the editor selects from; this is how they are found.
 * (left, bottom, right, top) is the widget rectangle in PDF user space.
 */
class FormFieldItem(
    val index: Int,
    val name: String,
    val kind: FormFieldKind,
    val left: Float,
    val bottom: Float,
    val right: Float,
    val top: Float,
    val hidden: Boolean,
) {
    val bounds: Bounds get() = Bounds(left, bottom, right, top)
}

/**
 * The parts of the AcroForm field tree a deletion touches, as they were at one moment. Undo
 * and redo swap the saved state in; [apply] hands back what it replaced, which is the state
 * to restore the other way.
 */
class FormTreeState internal constructor(private val saved: List<Pair<COSArray, List<COSBase>>>) {

    fun apply(): FormTreeState {
        val before = FormTreeState(saved.map { (arr, _) -> arr to read(arr) })
        for ((arr, items) in saved) {
            arr.clear()
            for (item in items) arr.add(item)
        }
        return before
    }

    internal companion object {
        fun read(arr: COSArray): List<COSBase> = (0 until arr.size()).mapNotNull { arr.get(it) }
    }
}

object FormFieldEditor {

    private val CO = COSName.getPDFName("CO")
    private val T = COSName.getPDFName("T")

    fun list(page: PDPage): List<FormFieldItem> {
        val annotations = try {
            page.annotations
        } catch (_: Exception) {
            return emptyList()
        }
        val out = ArrayList<FormFieldItem>()
        for ((i, a) in annotations.withIndex()) {
            if (a !is PDAnnotationWidget) continue
            val r = a.rectangle ?: continue
            val dict = a.cosObject
            out.add(
                FormFieldItem(
                    index = i,
                    name = fullName(dict),
                    kind = kindOf(dict),
                    left = minOf(r.lowerLeftX, r.upperRightX),
                    bottom = minOf(r.lowerLeftY, r.upperRightY),
                    right = maxOf(r.lowerLeftX, r.upperRightX),
                    top = maxOf(r.lowerLeftY, r.upperRightY),
                    hidden = a.isHidden || a.isNoView,
                ),
            )
        }
        return out
    }

    /**
     * Deletes the widgets at [indices] (positions in the page's annotation list) and the
     * fields they belong to. A field that still has another widget (a radio group, say) stays.
     * Returns the field tree as it was before, for undo; null when there was nothing to delete.
     */
    fun remove(doc: PDDocument, page: PDPage, indices: Set<Int>): FormTreeState? {
        val annotations = try {
            page.annotations.toMutableList()
        } catch (_: Exception) {
            return null
        }
        val doomed = indices.filter { it in annotations.indices && annotations[it] is PDAnnotationWidget }
        if (doomed.isEmpty()) return null

        val acro = doc.documentCatalog?.acroForm?.cosObject
        val widgets = doomed.map { annotations[it].cosObject }

        // Capture everything that is about to change, before changing it.
        val arrays = IdentityHashMap<COSArray, Boolean>()
        (acro?.getDictionaryObject(COSName.FIELDS) as? COSArray)?.let { arrays[it] = true }
        (acro?.getDictionaryObject(CO) as? COSArray)?.let { arrays[it] = true }
        for (w in widgets) {
            var cur: COSDictionary? = w
            var guard = 0
            while (cur != null && guard++ < MAX_DEPTH) {
                val parent = cur.getDictionaryObject(COSName.PARENT) as? COSDictionary
                (parent?.getDictionaryObject(COSName.KIDS) as? COSArray)?.let { arrays[it] = true }
                cur = parent
            }
        }
        val before = FormTreeState(arrays.keys.map { it to FormTreeState.read(it) })

        // The page's annotation list, highest index first so earlier positions stay valid.
        for (i in doomed.sortedDescending()) annotations.removeAt(i)
        page.annotations = annotations
        for (w in widgets) detachFromTree(acro, w)
        return before
    }

    // ---- Field tree ---------------------------------------------------------------------

    // Takes a field out of its parent's /Kids (or the AcroForm's /Fields when it is a root).
    // A parent left with no kids is not a field any more and goes too.
    private fun detachFromTree(acro: COSDictionary?, node: COSDictionary) {
        var cur = node
        var guard = 0
        while (guard++ < MAX_DEPTH) {
            val parent = cur.getDictionaryObject(COSName.PARENT) as? COSDictionary
            if (parent == null) {
                removeFrom(acro?.getDictionaryObject(COSName.FIELDS) as? COSArray, cur)
                removeFrom(acro?.getDictionaryObject(CO) as? COSArray, cur)
                return
            }
            val kids = parent.getDictionaryObject(COSName.KIDS) as? COSArray
            removeFrom(kids, cur)
            if (kids != null && kids.size() > 0) return
            cur = parent
        }
    }

    private fun removeFrom(arr: COSArray?, target: COSDictionary) {
        if (arr == null) return
        var i = arr.size() - 1
        while (i >= 0) {
            if (arr.getObject(i) === target) arr.remove(i)
            i--
        }
    }

    // ---- Field attributes ---------------------------------------------------------------

    internal fun fullName(dict: COSDictionary): String {
        val parts = ArrayList<String>()
        var cur: COSDictionary? = dict
        var guard = 0
        while (cur != null && guard++ < MAX_DEPTH) {
            (cur.getDictionaryObject(T) as? COSString)?.string?.let { parts.add(0, it) }
            cur = cur.getDictionaryObject(COSName.PARENT) as? COSDictionary
        }
        return parts.joinToString(".")
    }

    private fun kindOf(dict: COSDictionary): FormFieldKind {
        val ft = (inherited(dict, COSName.FT) as? COSName)?.name ?: return FormFieldKind.OTHER
        val flags = (inherited(dict, COSName.FF) as? COSNumber)?.intValue() ?: 0
        return when (ft) {
            "Tx" -> FormFieldKind.TEXT
            "Ch" -> FormFieldKind.CHOICE
            "Sig" -> FormFieldKind.SIGNATURE
            "Btn" -> when {
                flags and (1 shl 16) != 0 -> FormFieldKind.BUTTON
                flags and (1 shl 15) != 0 -> FormFieldKind.RADIO
                else -> FormFieldKind.CHECK
            }
            else -> FormFieldKind.OTHER
        }
    }

    private fun inherited(dict: COSDictionary, key: COSName): COSBase? {
        var cur: COSDictionary? = dict
        var guard = 0
        while (cur != null && guard++ < MAX_DEPTH) {
            cur.getDictionaryObject(key)?.let { return it }
            cur = cur.getDictionaryObject(COSName.PARENT) as? COSDictionary
        }
        return null
    }

    private const val MAX_DEPTH = 32
}
