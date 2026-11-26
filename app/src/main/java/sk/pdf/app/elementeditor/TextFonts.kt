// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor

import android.content.Context
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import sk.pdf.app.elementeditor.engine.TextFamily
import java.io.File
import java.io.FileInputStream

// Finds a real font file (with full Latin Extended coverage, so Slovak text encodes)
// for each family/style of the text-box tool. Nothing here is required to be bundled:
// it takes Liberation from assets/fonts when the project ships it, then the Carlito and
// Tinos faces the DOCX viewer already carries (metric clones of Calibri and Times), then
// whatever the device has in /system/fonts.
object TextFonts {

    sealed class Face {
        class Asset(val path: String) : Face()
        class SystemFile(val file: File) : Face()
    }

    private val assetCache = HashMap<String, Boolean>()

    private fun style(bold: Boolean, italic: Boolean) = when {
        bold && italic -> "BoldItalic"
        bold -> "Bold"
        italic -> "Italic"
        else -> "Regular"
    }

    private fun asset(context: Context, path: String): Face? {
        val ok = synchronized(assetCache) {
            assetCache.getOrPut(path) { runCatching { context.assets.open(path).close() }.isSuccess }
        }
        return if (ok) Face.Asset(path) else null
    }

    private fun system(name: String): Face? =
        File("/system/fonts/$name").takeIf { it.isFile && it.canRead() }?.let { Face.SystemFile(it) }

    fun locate(context: Context, family: TextFamily, bold: Boolean, italic: Boolean): Face? {
        val s = style(bold, italic)
        val plain = !bold && !italic
        return when (family) {
            TextFamily.SANS -> asset(context, "fonts/LiberationSans-$s.ttf")
                ?: asset(context, "docx_viewer/fonts/Carlito-$s.ttf")
                ?: (if (plain) system("Roboto-Regular.ttf") else null)
            TextFamily.SERIF -> asset(context, "fonts/LiberationSerif-$s.ttf")
                ?: asset(context, "docx_viewer/fonts/Tinos-$s.ttf")
                ?: system("NotoSerif-$s.ttf")
            TextFamily.MONO -> asset(context, "fonts/LiberationMono-$s.ttf")
                ?: system("DroidSansMono.ttf")
                ?: system("CutiveMono.ttf")
        }
    }

    // The requested face, or the closest one that exists (same family regular, then any).
    // fontKey names a specific font from FontLibrary; when it is set and still exists it wins,
    // and the generic family chain below is only the fallback for a font that has gone missing.
    fun locateOrNearest(
        context: Context, family: TextFamily, bold: Boolean, italic: Boolean, fontKey: String = "",
    ): Face? =
        (if (fontKey.isNotEmpty()) FontLibrary.face(context, fontKey, bold, italic) else null)
            ?: locate(context, family, bold, italic)
            ?: locate(context, family, false, false)
            ?: TextFamily.values().firstNotNullOfOrNull { locate(context, it, bold, italic) }
            ?: TextFamily.values().firstNotNullOfOrNull { locate(context, it, false, false) }

    // Families that have at least a regular face on this install.
    fun available(context: Context): List<TextFamily> =
        TextFamily.values().filter { locate(context, it, false, false) != null }

    // Embedded whole (not subset), so the same font object can keep being used for more
    // text in the same document. Null when no font file could be found or read.
    fun load(
        doc: PDDocument, context: Context, family: TextFamily, bold: Boolean, italic: Boolean,
        fontKey: String = "",
    ): PDFont? =
        try {
            when (val face = locateOrNearest(context, family, bold, italic, fontKey)) {
                is Face.Asset -> context.assets.open(face.path).use { PDType0Font.load(doc, it, false) }
                is Face.SystemFile -> FileInputStream(face.file).use { PDType0Font.load(doc, it, false) }
                null -> null
            }
        } catch (_: Exception) {
            null
        }
}
