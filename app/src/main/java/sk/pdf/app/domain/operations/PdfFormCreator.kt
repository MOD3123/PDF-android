// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceEntry
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDComboBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceCharacteristicsDictionary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min

/** Kinds of form fields the form creator can add. */
enum class FormFieldType { TEXT, MULTILINE, CHECKBOX, RADIO, COMBO, SIGNATURE }

/**
 * One field to add. The rectangle is given in *displayed page* fractions (0..1, origin top-left,
 * i.e. exactly what the user sees after page rotation), so the UI never has to know about
 * MediaBox / CropBox / rotation.
 */
data class FormFieldSpec(
    val type: FormFieldType,
    val name: String,
    val pageIndex: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val options: List<String> = emptyList(),
    val required: Boolean = false,
    val readOnly: Boolean = false,
    /** Font size in pt for text and dropdown fields; 0 = automatic. */
    val fontSize: Float = 0f,
    /** For RADIO: the value of this button. Buttons sharing [name] form one group. */
    val radioValue: String = ""
)

/**
 * Adds fillable AcroForm fields (text, multiline text, checkbox, radio group, dropdown, signature)
 * to an existing PDF.
 * Existing fields are kept; names are made unique against them.
 */
class PdfFormCreator {

    suspend fun createForm(
        context: Context,
        inputUri: Uri,
        outputStream: OutputStream,
        fields: List<FormFieldSpec>,
        onProgress: (Float) -> Unit = {}
    ): Result<Int> = withContext(Dispatchers.IO) {
        var document: PDDocument? = null
        try {
            if (fields.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("No fields to add"))
            }
            onProgress(0.05f)

            val input = context.contentResolver.openInputStream(inputUri)
                ?: return@withContext Result.failure(IllegalStateException("Cannot open input file"))
            document = input.use { PDDocument.load(it) }
            val doc = document!!

            val acro = prepareAcroForm(doc)
            val used = HashSet<String>()
            for (f in acro.fieldTree) f.fullyQualifiedName?.let { used.add(it) }
            onProgress(0.15f)

            var added = 0
            val validFields = fields.filter { it.pageIndex in 0 until doc.numberOfPages }
            for ((i, spec) in validFields.withIndex()) {
                ensureActive()
                if (spec.type == FormFieldType.RADIO) continue
                val page = doc.getPage(spec.pageIndex)
                val rect = toPdfRect(page, spec)
                val name = uniqueName(spec.name, used)

                when (spec.type) {
                    FormFieldType.TEXT, FormFieldType.MULTILINE -> {
                        val multi = spec.type == FormFieldType.MULTILINE
                        val field = PDTextField(acro)
                        field.partialName = name
                        val size = if (spec.fontSize > 0f) spec.fontSize else if (multi) 11f else 0f
                        field.defaultAppearance = "/Helv $size Tf 0 g"
                        field.isMultiline = multi
                        field.isRequired = spec.required
                        field.isReadOnly = spec.readOnly
                        val widget = field.widgets[0]
                        setupWidget(widget, page, rect)
                        widget.setAppearance(boxAppearance(doc, rect.width, rect.height, false))
                        acro.fields.add(field)
                    }
                    FormFieldType.COMBO -> {
                        val field = PDComboBox(acro)
                        field.partialName = name
                        field.defaultAppearance = "/Helv ${spec.fontSize.coerceAtLeast(0f)} Tf 0 g"
                        field.options = spec.options.ifEmpty { listOf("Option 1") }
                        field.isRequired = spec.required
                        field.isReadOnly = spec.readOnly
                        val widget = field.widgets[0]
                        setupWidget(widget, page, rect)
                        widget.setAppearance(boxAppearance(doc, rect.width, rect.height, true))
                        acro.fields.add(field)
                    }
                    FormFieldType.CHECKBOX -> {
                        val field = PDCheckBox(acro)
                        field.partialName = name
                        field.isRequired = spec.required
                        field.isReadOnly = spec.readOnly
                        val widget = field.widgets[0]
                        setupWidget(widget, page, rect)
                        widget.setAppearance(checkboxAppearance(doc, rect.width, rect.height))
                        widget.setAppearanceState("Off")
                        acro.fields.add(field)
                    }
                    FormFieldType.SIGNATURE -> {
                        val field = PDSignatureField(acro)
                        field.partialName = name
                        field.isRequired = spec.required
                        field.isReadOnly = spec.readOnly
                        val widget = field.widgets[0]
                        setupWidget(widget, page, rect)
                        widget.setAppearance(boxAppearance(doc, rect.width, rect.height, false))
                        acro.fields.add(field)
                    }
                    FormFieldType.RADIO -> Unit // handled per group below
                }
                added++
                onProgress(0.15f + 0.65f * (i + 1).toFloat() / validFields.size)
            }

            // Radio buttons: all buttons with the same name form one group (one field, many widgets)
            val groups = validFields.filter { it.type == FormFieldType.RADIO }
                .groupBy { it.name.trim().replace('.', '_').ifEmpty { "Radio" } }
            for ((groupName, specs) in groups) {
                ensureActive()
                val radio = PDRadioButton(acro)
                radio.partialName = uniqueName(groupName, used)
                radio.isRequired = specs.any { it.required }
                radio.isReadOnly = specs.any { it.readOnly }
                // Attach the widgets first, then configure the objects the field actually returns
                radio.setWidgets(specs.map { PDAnnotationWidget() })
                val usedValues = HashSet<String>()
                for ((widget, spec) in radio.widgets.zip(specs)) {
                    val page = doc.getPage(spec.pageIndex)
                    val rect = toPdfRect(page, spec)
                    setupWidget(widget, page, rect)
                    var value = spec.radioValue.trim().ifEmpty { "Option" }
                    var n = 2
                    val base = value
                    while (!usedValues.add(value)) { value = "${base}_$n"; n++ }
                    widget.setAppearance(radioAppearance(doc, rect.width, rect.height, value))
                    widget.setAppearanceState("Off")
                    added++
                }
                acro.fields.add(radio)
            }

            onProgress(0.95f)
            doc.save(outputStream)
            outputStream.flush()
            onProgress(1f)
            Result.success(added)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            try { document?.close() } catch (_: Exception) {}
        }
    }

    private fun prepareAcroForm(doc: PDDocument): PDAcroForm {
        var acro = doc.documentCatalog.acroForm
        if (acro == null) {
            acro = PDAcroForm(doc)
            doc.documentCatalog.acroForm = acro
        }
        // XFA would override the AcroForm fields we add; drop it.
        try { acro.setXFA(null) } catch (_: Exception) {}

        val helv = COSName.getPDFName("Helv")
        val resources = acro.defaultResources ?: PDResources().also { acro.defaultResources = it }
        val hasHelv = try { resources.getFont(helv) != null } catch (_: Exception) { false }
        if (!hasHelv) resources.put(helv, PDType1Font.HELVETICA)
        if (acro.defaultAppearance.isNullOrEmpty()) acro.defaultAppearance = "/Helv 0 Tf 0 g"
        // Let viewers draw the text/dropdown appearances themselves.
        acro.setNeedAppearances(true)
        return acro
    }

    private fun setupWidget(widget: PDAnnotationWidget, page: PDPage, rect: PDRectangle) {
        widget.rectangle = rect
        widget.setPage(page)
        widget.isPrinted = true
        val mk = PDAppearanceCharacteristicsDictionary(COSDictionary())
        mk.setBorderColour(PDColor(floatArrayOf(0f, 0f, 0f), PDDeviceRGB.INSTANCE))
        mk.setBackground(PDColor(floatArrayOf(0.93f, 0.95f, 1f), PDDeviceRGB.INSTANCE))
        widget.appearanceCharacteristics = mk
        // page.annotations is a detached list when /Annots is missing, so write it back.
        val annots = page.annotations
        annots.add(widget)
        page.annotations = annots
    }

    private fun checkboxAppearance(doc: PDDocument, w: Float, h: Float): PDAppearanceDictionary {
        fun make(checked: Boolean): PDAppearanceStream {
            val s = PDAppearanceStream(doc)
            s.setBBox(PDRectangle(w, h))
            s.resources = PDResources()
            PDPageContentStream(doc, s).use { cs ->
                cs.setNonStrokingColor(0.93f, 0.95f, 1f)
                cs.addRect(0f, 0f, w, h)
                cs.fill()
                cs.setStrokingColor(0f, 0f, 0f)
                cs.setLineWidth(1f)
                cs.addRect(0.5f, 0.5f, w - 1f, h - 1f)
                cs.stroke()
                if (checked) {
                    cs.setLineWidth(max(1.5f, min(w, h) / 10f))
                    cs.moveTo(w * 0.2f, h * 0.2f)
                    cs.lineTo(w * 0.8f, h * 0.8f)
                    cs.moveTo(w * 0.2f, h * 0.8f)
                    cs.lineTo(w * 0.8f, h * 0.2f)
                    cs.stroke()
                }
            }
            return s
        }

        val states = COSDictionary()
        states.setItem(COSName.getPDFName("Yes"), make(true).cosObject)
        states.setItem(COSName.getPDFName("Off"), make(false).cosObject)
        val ap = PDAppearanceDictionary()
        ap.setNormalAppearance(PDAppearanceEntry(states))
        return ap
    }

    /** Empty field look (tinted box with border, plus a drop-down arrow for dropdowns). */
    private fun boxAppearance(doc: PDDocument, w: Float, h: Float, dropdown: Boolean): PDAppearanceDictionary {
        val s = PDAppearanceStream(doc)
        s.setBBox(PDRectangle(w, h))
        s.resources = PDResources()
        PDPageContentStream(doc, s).use { cs ->
            cs.setNonStrokingColor(0.93f, 0.95f, 1f)
            cs.addRect(0f, 0f, w, h)
            cs.fill()
            cs.setStrokingColor(0f, 0f, 0f)
            cs.setLineWidth(1f)
            cs.addRect(0.5f, 0.5f, w - 1f, h - 1f)
            cs.stroke()
            if (dropdown) {
                val aw = min(h * 0.6f, 9f)
                val ax = w - aw - 2f
                val cy = h / 2f
                cs.setNonStrokingColor(0f, 0f, 0f)
                cs.moveTo(ax, cy + aw * 0.2f)
                cs.lineTo(ax + aw, cy + aw * 0.2f)
                cs.lineTo(ax + aw / 2f, cy - aw * 0.3f)
                cs.closePath()
                cs.fill()
            }
        }
        val ap = PDAppearanceDictionary()
        ap.setNormalAppearance(s)
        return ap
    }

    private fun radioAppearance(doc: PDDocument, w: Float, h: Float, value: String): PDAppearanceDictionary {
        val kappa = 0.5522847498f
        fun circle(cs: PDPageContentStream, cx: Float, cy: Float, rx: Float, ry: Float) {
            cs.moveTo(cx + rx, cy)
            cs.curveTo(cx + rx, cy + ry * kappa, cx + rx * kappa, cy + ry, cx, cy + ry)
            cs.curveTo(cx - rx * kappa, cy + ry, cx - rx, cy + ry * kappa, cx - rx, cy)
            cs.curveTo(cx - rx, cy - ry * kappa, cx - rx * kappa, cy - ry, cx, cy - ry)
            cs.curveTo(cx + rx * kappa, cy - ry, cx + rx, cy - ry * kappa, cx + rx, cy)
            cs.closePath()
        }
        fun make(on: Boolean): PDAppearanceStream {
            val s = PDAppearanceStream(doc)
            s.setBBox(PDRectangle(w, h))
            s.resources = PDResources()
            PDPageContentStream(doc, s).use { cs ->
                val cx = w / 2f
                val cy = h / 2f
                cs.setNonStrokingColor(0.93f, 0.95f, 1f)
                circle(cs, cx, cy, w / 2f - 0.5f, h / 2f - 0.5f)
                cs.fill()
                cs.setStrokingColor(0f, 0f, 0f)
                cs.setLineWidth(1f)
                circle(cs, cx, cy, w / 2f - 0.5f, h / 2f - 0.5f)
                cs.stroke()
                if (on) {
                    cs.setNonStrokingColor(0f, 0f, 0f)
                    circle(cs, cx, cy, w * 0.22f, h * 0.22f)
                    cs.fill()
                }
            }
            return s
        }
        val states = COSDictionary()
        states.setItem(COSName.getPDFName(value), make(true).cosObject)
        states.setItem(COSName.getPDFName("Off"), make(false).cosObject)
        val ap = PDAppearanceDictionary()
        ap.setNormalAppearance(PDAppearanceEntry(states))
        return ap
    }

    private fun uniqueName(raw: String, used: MutableSet<String>): String {
        val base = raw.trim().replace('.', '_').ifEmpty { "Field" }
        var candidate = base
        var n = 2
        while (!used.add(candidate)) {
            candidate = "${base}_$n"
            n++
        }
        return candidate
    }

    /**
     * Maps a rectangle given as fractions of the *displayed* (rotated) page onto PDF user space
     * of the crop box, undoing the page rotation.
     */
    private fun toPdfRect(page: PDPage, s: FormFieldSpec): PDRectangle {
        val box = page.cropBox ?: page.mediaBox
        val rotation = ((page.rotation % 360) + 360) % 360

        // displayed (u, v) -> unrotated top-left fractions (a, b)
        fun map(u: Float, v: Float): Pair<Float, Float> = when (rotation) {
            90 -> v to (1f - u)
            180 -> (1f - u) to (1f - v)
            270 -> (1f - v) to u
            else -> u to v
        }

        val p1 = map(s.left, s.top)
        val p2 = map(s.right, s.bottom)
        val a0 = min(p1.first, p2.first)
        val a1 = max(p1.first, p2.first)
        val b0 = min(p1.second, p2.second)
        val b1 = max(p1.second, p2.second)

        val x = box.lowerLeftX + a0 * box.width
        val w = (a1 - a0) * box.width
        val h = (b1 - b0) * box.height
        val y = box.upperRightY - b1 * box.height
        return PDRectangle(x, y, max(w, 4f), max(h, 4f))
    }
}
