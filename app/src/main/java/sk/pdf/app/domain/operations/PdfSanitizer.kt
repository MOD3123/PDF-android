// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import java.util.IdentityHashMap

// What the "Clean before sharing" tool can find and remove. Redaction covers what is
// drawn on a page; these are the things that ride along invisibly.
enum class SanitizeCategory {
    METADATA,       // author and other document info, XMP, per-page metadata, app data, thumbnails
    ATTACHMENTS,    // embedded files, file-attachment annotations, portfolio
    BOOKMARKS,      // outline entries (their titles often carry names and headings)
    HIDDEN_LAYERS,  // optional-content layers that are switched off, and what is on them
    ANNOTATIONS,    // comments, notes, highlights and other markup (links and form fields stay)
    JAVASCRIPT,     // scripts (see JavaScriptRemover)
}

// How one finding is described in the UI.
enum class SanitizeKind {
    INFO_FIELD, XMP, PAGE_METADATA, PIECE_INFO, THUMBNAIL,
    EMBEDDED_FILE, ASSOCIATED_FILE, FILE_ANNOTATION, PORTFOLIO,
    BOOKMARK, LAYER, HIDDEN_ANNOTATION,
    ANNOTATION, SCRIPT,
}

/**
 * One thing found. `name` is a field / file / layer / bookmark name, `value` its content
 * (shortened), `page` is 1-based when it sits on a page, `count` is how many of the same
 * thing there are, `jsKind` is set for scripts.
 */
class SanitizeItem(
    val kind: SanitizeKind,
    val name: String? = null,
    val value: String? = null,
    val page: Int? = null,
    val count: Int = 1,
    val jsKind: JsKind? = null,
    // for a layer: how many elements (blocks, images, annotations) were on it
    val elements: Int? = null,
)

/** All findings of one category. `count` is the true total; `items` is capped for display. */
class SanitizeGroup(val category: SanitizeCategory, val count: Int, val items: List<SanitizeItem>)

class SanitizeReport(val groups: List<SanitizeGroup>) {
    fun group(c: SanitizeCategory): SanitizeGroup = groups.first { it.category == c }
    fun count(c: SanitizeCategory): Int = group(c).count
    val total: Int get() = groups.sumOf { it.count }
    val isClean: Boolean get() = total == 0
}

/**
 * Finds and removes what is left in a PDF after redaction: document info, XMP, embedded
 * files, bookmarks, switched-off layers (with their content), comments and scripts.
 * Save the document with a full rewrite afterwards, so removed objects are not left in
 * the file (doc.save, never saveIncremental).
 */
object PdfSanitizer {

    private const val MAX_LISTED = 40
    private const val MAX_VALUE_CHARS = 80
    private const val MAX_NODES = 200_000
    private const val MAX_FORM_DEPTH = 8
    private const val XMP_PEEK_BYTES = 65_536

    private val INFO = COSName.INFO
    private val METADATA = COSName.getPDFName("Metadata")
    private val PIECE_INFO = COSName.getPDFName("PieceInfo")
    private val THUMB = COSName.getPDFName("Thumb")
    private val NAMES = COSName.getPDFName("Names")
    private val KIDS = COSName.getPDFName("Kids")
    private val EMBEDDED_FILES = COSName.getPDFName("EmbeddedFiles")
    private val AF = COSName.getPDFName("AF")
    private val COLLECTION = COSName.getPDFName("Collection")
    private val EF = COSName.getPDFName("EF")
    private val F = COSName.getPDFName("F")
    private val UF = COSName.getPDFName("UF")
    private val ANNOTS = COSName.getPDFName("Annots")
    private val SUBTYPE = COSName.getPDFName("Subtype")
    private val OUTLINES = COSName.getPDFName("Outlines")
    private val FIRST = COSName.getPDFName("First")
    private val NEXT = COSName.getPDFName("Next")
    private val PAGE_MODE = COSName.getPDFName("PageMode")
    private val OC = COSName.getPDFName("OC")
    private val OCG_TYPE = COSName.getPDFName("OCG")
    private val OCMD_TYPE = COSName.getPDFName("OCMD")
    private val OC_PROPERTIES = COSName.getPDFName("OCProperties")
    private val OCGS = COSName.getPDFName("OCGs")
    private val D = COSName.getPDFName("D")
    private val OFF = COSName.getPDFName("OFF")
    private val ON = COSName.getPDFName("ON")
    private val BASE_STATE = COSName.getPDFName("BaseState")
    private val ORDER = COSName.getPDFName("Order")
    private val LOCKED = COSName.getPDFName("Locked")
    private val RB_GROUPS = COSName.getPDFName("RBGroups")
    private val AS = COSName.getPDFName("AS")
    private val P = COSName.getPDFName("P")
    private val VE = COSName.getPDFName("VE")
    private val PROPERTIES = COSName.getPDFName("Properties")
    private val XOBJECT = COSName.getPDFName("XObject")
    private val RESOURCES = COSName.getPDFName("Resources")
    private val T = COSName.getPDFName("T")
    private val CONTENTS = COSName.getPDFName("Contents")

    /** Read-only: everything the tool could remove. */
    fun scan(doc: PDDocument): SanitizeReport = run(doc, SanitizeCategory.values().toSet(), remove = false)

    /** Removes the chosen categories and returns what was removed. */
    fun clean(doc: PDDocument, categories: Set<SanitizeCategory>): SanitizeReport =
        run(doc, categories, remove = true)

    // ---- Driver ----------------------------------------------------------------------------

    private class Ctx(val doc: PDDocument, val remove: Boolean, val chosen: Set<SanitizeCategory>) {
        val catalog: COSDictionary = doc.documentCatalog.cosObject
        var layers: Layers? = null
        var layersRead = false
        // While layers are handled in the same run, annotations hidden by a layer belong to it.
        val layersActive: Boolean get() = SanitizeCategory.HIDDEN_LAYERS in chosen
    }

    private fun run(doc: PDDocument, chosen: Set<SanitizeCategory>, remove: Boolean): SanitizeReport {
        val c = Ctx(doc, remove, chosen)
        // Layers first: later passes need to know which annotations a layer already took.
        val byCategory = HashMap<SanitizeCategory, SanitizeGroup>()
        if (SanitizeCategory.HIDDEN_LAYERS in chosen) byCategory[SanitizeCategory.HIDDEN_LAYERS] = hiddenLayers(c)
        if (SanitizeCategory.ANNOTATIONS in chosen) byCategory[SanitizeCategory.ANNOTATIONS] = annotations(c)
        if (SanitizeCategory.ATTACHMENTS in chosen) byCategory[SanitizeCategory.ATTACHMENTS] = attachments(c)
        if (SanitizeCategory.BOOKMARKS in chosen) byCategory[SanitizeCategory.BOOKMARKS] = bookmarks(c)
        if (SanitizeCategory.JAVASCRIPT in chosen) byCategory[SanitizeCategory.JAVASCRIPT] = scripts(c)
        if (SanitizeCategory.METADATA in chosen) byCategory[SanitizeCategory.METADATA] = metadata(c)
        return SanitizeReport(
            SanitizeCategory.values().map { byCategory[it] ?: SanitizeGroup(it, 0, emptyList()) },
        )
    }

    private class Collector {
        var count = 0
        val items = ArrayList<SanitizeItem>()
        fun add(item: SanitizeItem) {
            count += item.count
            if (items.size < MAX_LISTED) items.add(item)
        }
        fun group(c: SanitizeCategory) = SanitizeGroup(c, count, items)
    }

    // ---- Metadata --------------------------------------------------------------------------

    private fun metadata(c: Ctx): SanitizeGroup {
        val out = Collector()
        val trailer = c.doc.document.trailer

        // The document information dictionary: author, title, creator, dates, custom keys.
        (trailer.getDictionaryObject(INFO) as? COSDictionary)?.let { info ->
            for (key in ArrayList(info.keySet())) {
                val text = textOf(info.getDictionaryObject(key))
                if (text.isNotBlank()) out.add(SanitizeItem(SanitizeKind.INFO_FIELD, key.name, shorten(text)))
            }
        }
        if (c.remove) trailer.removeItem(INFO)

        // XMP packet: often repeats the author and the tool, and survives an Info wipe.
        (c.catalog.getDictionaryObject(METADATA) as? COSStream)?.let { xmp ->
            out.add(SanitizeItem(SanitizeKind.XMP, value = xmpSummary(xmp)))
        }
        if (c.remove) c.catalog.removeItem(METADATA)

        (c.catalog.getDictionaryObject(PIECE_INFO))?.let {
            out.add(SanitizeItem(SanitizeKind.PIECE_INFO))
        }
        if (c.remove) c.catalog.removeItem(PIECE_INFO)

        // Pages, and the images / forms they use.
        var pageMeta = 0
        var piece = 0
        var thumbs = 0
        val seen = IdentityHashMap<COSBase, Boolean>()
        fun strip(d: COSDictionary) {
            if (d.getDictionaryObject(METADATA) != null) {
                pageMeta++
                if (c.remove) d.removeItem(METADATA)
            }
            if (d.getDictionaryObject(PIECE_INFO) != null) {
                piece++
                if (c.remove) d.removeItem(PIECE_INFO)
            }
        }
        for (page in c.doc.pages) {
            val pd = page.cosObject
            strip(pd)
            if (pd.getDictionaryObject(THUMB) != null) {
                thumbs++
                if (c.remove) pd.removeItem(THUMB)
            }
            visitXObjects(page.resources?.cosObject, seen, 0) { xo -> strip(xo) }
        }
        if (pageMeta > 0) out.add(SanitizeItem(SanitizeKind.PAGE_METADATA, count = pageMeta))
        if (piece > 0) out.add(SanitizeItem(SanitizeKind.PIECE_INFO, count = piece))
        if (thumbs > 0) out.add(SanitizeItem(SanitizeKind.THUMBNAIL, count = thumbs))
        return out.group(SanitizeCategory.METADATA)
    }

    // Author / tool lines out of the XMP packet, so the person sees what it gives away.
    private fun xmpSummary(xmp: COSStream): String? = try {
        val head = xmp.createInputStream().use { s ->
            val buf = ByteArray(XMP_PEEK_BYTES)
            val n = s.read(buf)
            if (n > 0) String(buf, 0, n, Charsets.UTF_8) else ""
        }
        val parts = ArrayList<String>()
        Regex("<dc:creator>.*?<rdf:li[^>]*>(.*?)</rdf:li>", RegexOption.DOT_MATCHES_ALL).find(head)
            ?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        Regex("<xmp:CreatorTool>(.*?)</xmp:CreatorTool>", RegexOption.DOT_MATCHES_ALL).find(head)
            ?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        parts.joinToString(" · ").takeIf { it.isNotEmpty() }?.let { shorten(it) }
    } catch (_: Exception) {
        null
    }

    // ---- Attachments -----------------------------------------------------------------------

    private fun attachments(c: Ctx): SanitizeGroup {
        val out = Collector()

        // Names > EmbeddedFiles
        (c.catalog.getDictionaryObject(NAMES) as? COSDictionary)?.let { names ->
            (names.getDictionaryObject(EMBEDDED_FILES) as? COSDictionary)?.let { tree ->
                walkNameTree(tree, IdentityHashMap(), 0) { name, spec ->
                    val fs = spec as? COSDictionary
                    out.add(SanitizeItem(SanitizeKind.EMBEDDED_FILE, name ?: fs?.let { fileNameOf(it) }, fs?.let { sizeOf(it) }))
                }
                if (c.remove) names.removeItem(EMBEDDED_FILES)
            }
        }

        // Associated files (/AF) on the catalog and on pages
        fun associated(owner: COSDictionary, page: Int?) {
            val af = owner.getDictionaryObject(AF) ?: return
            val arr = af as? COSArray
            if (arr != null) {
                for (i in 0 until arr.size()) {
                    val fs = arr.getObject(i) as? COSDictionary ?: continue
                    out.add(SanitizeItem(SanitizeKind.ASSOCIATED_FILE, fileNameOf(fs), sizeOf(fs), page))
                }
            } else {
                (af as? COSDictionary)?.let { out.add(SanitizeItem(SanitizeKind.ASSOCIATED_FILE, fileNameOf(it), sizeOf(it), page)) }
            }
            if (c.remove) owner.removeItem(AF)
        }
        associated(c.catalog, null)

        // PDF portfolio: the file list that replaces the pages
        if (c.catalog.getDictionaryObject(COLLECTION) != null) {
            out.add(SanitizeItem(SanitizeKind.PORTFOLIO))
            if (c.remove) c.catalog.removeItem(COLLECTION)
        }

        // Pages: /AF and file-attachment annotations
        for ((i, page) in c.doc.pages.withIndex()) {
            val pd = page.cosObject
            associated(pd, i + 1)
            val annots = pd.getDictionaryObject(ANNOTS) as? COSArray ?: continue
            val kept = COSArray()
            var changed = false
            for (k in 0 until annots.size()) {
                val a = annots.getObject(k) as? COSDictionary
                if (a != null && a.getNameAsString(SUBTYPE) == "FileAttachment" && !takenByLayer(c, a)) {
                    val fs = a.getDictionaryObject(COSName.getPDFName("FS")) as? COSDictionary
                    out.add(SanitizeItem(SanitizeKind.FILE_ANNOTATION, fs?.let { fileNameOf(it) } ?: a.getString(CONTENTS), fs?.let { sizeOf(it) }, i + 1))
                    changed = true
                } else {
                    kept.add(annots.get(k))
                }
            }
            if (c.remove && changed) setAnnots(pd, kept)
        }
        return out.group(SanitizeCategory.ATTACHMENTS)
    }

    // ---- Bookmarks -------------------------------------------------------------------------

    private fun bookmarks(c: Ctx): SanitizeGroup {
        val out = Collector()
        (c.catalog.getDictionaryObject(OUTLINES) as? COSDictionary)?.let { root ->
            val seen = IdentityHashMap<COSDictionary, Boolean>()
            var nodes = 0
            fun walk(first: COSBase?) {
                var item = first as? COSDictionary
                while (item != null && nodes < MAX_NODES && seen.put(item, true) == null) {
                    nodes++
                    out.add(SanitizeItem(SanitizeKind.BOOKMARK, item.getString(COSName.TITLE)?.let { shorten(it) }))
                    walk(item.getDictionaryObject(FIRST))
                    item = item.getDictionaryObject(NEXT) as? COSDictionary
                }
            }
            walk(root.getDictionaryObject(FIRST))
            if (c.remove) {
                c.catalog.removeItem(OUTLINES)
                // a viewer asked to open with the bookmark panel would show an empty one
                if (c.catalog.getNameAsString(PAGE_MODE) == "UseOutlines") {
                    c.catalog.setName(PAGE_MODE, "UseNone")
                }
            }
        }
        return out.group(SanitizeCategory.BOOKMARKS)
    }

    // ---- Annotations -----------------------------------------------------------------------

    // Links and form widgets are part of how the document works; file attachments belong to
    // the attachments category; popups go with their parent and are not counted on their own.
    private val KEPT_SUBTYPES = setOf("Link", "Widget", "FileAttachment")

    private fun annotations(c: Ctx): SanitizeGroup {
        val out = Collector()
        for ((i, page) in c.doc.pages.withIndex()) {
            val pd = page.cosObject
            val annots = pd.getDictionaryObject(ANNOTS) as? COSArray ?: continue
            val kept = COSArray()
            var changed = false
            for (k in 0 until annots.size()) {
                val a = annots.getObject(k) as? COSDictionary
                val subtype = a?.getNameAsString(SUBTYPE)
                val drop = a != null && subtype != null && subtype !in KEPT_SUBTYPES && !takenByLayer(c, a)
                if (!drop) {
                    kept.add(annots.get(k))
                    continue
                }
                changed = true
                if (subtype != "Popup") {
                    val author = a!!.getString(T)?.takeIf { it.isNotBlank() }
                    val text = a.getString(CONTENTS)?.replace('\n', ' ')?.takeIf { it.isNotBlank() }
                    val value = listOfNotNull(author, text?.let { shorten(it) }).joinToString(" · ").ifEmpty { null }
                    out.add(SanitizeItem(SanitizeKind.ANNOTATION, subtype, value, i + 1))
                }
            }
            if (c.remove && changed) setAnnots(pd, kept)
        }
        return out.group(SanitizeCategory.ANNOTATIONS)
    }

    // ---- JavaScript ------------------------------------------------------------------------

    private fun scripts(c: Ctx): SanitizeGroup {
        val out = Collector()
        val findings = if (c.remove) {
            // strip() returns only a count, so look first and then remove
            val found = JavaScriptRemover.scan(c.doc)
            JavaScriptRemover.strip(c.doc)
            found
        } else {
            JavaScriptRemover.scan(c.doc)
        }
        for (f in findings) {
            out.add(SanitizeItem(SanitizeKind.SCRIPT, f.label, f.source.takeIf { it.isNotBlank() }?.let { shorten(it) }, f.page, jsKind = f.kind))
        }
        return out.group(SanitizeCategory.JAVASCRIPT)
    }

    // ---- Hidden layers ---------------------------------------------------------------------

    // The switched-off layers of the default configuration, and every place they are used.
    private class Layers(
        val hidden: IdentityHashMap<COSDictionary, Boolean>,
        val baseOff: Boolean,
    ) {
        val hits = IdentityHashMap<COSDictionary, Int>()
        // layers an OCMD refers to: kept in the layer list, because dropping them would change
        // how that membership dictionary is evaluated
        val inMembership = IdentityHashMap<COSDictionary, Boolean>()
        var skipped = 0

        fun hit(ocg: COSDictionary) {
            hits[ocg] = (hits[ocg] ?: 0) + 1
        }

        // true when the optional-content dictionary (an OCG or an OCMD) is switched off
        fun isHidden(oc: COSDictionary?, count: Boolean): Boolean {
            oc ?: return false
            return when (oc.getCOSName(COSName.TYPE)) {
                OCG_TYPE -> (oc in hidden).also { if (it && count) hit(oc) }
                OCMD_TYPE -> {
                    if (oc.containsKey(VE)) return false // expressions are not evaluated: stay visible
                    val groups = when (val g = oc.getDictionaryObject(OCGS)) {
                        is COSDictionary -> listOf(g)
                        is COSArray -> (0 until g.size()).mapNotNull { g.getObject(it) as? COSDictionary }
                        else -> emptyList()
                    }
                    if (groups.isEmpty()) return false
                    groups.forEach { inMembership[it] = true }
                    val off = groups.map { it in hidden }
                    val gone = when (oc.getNameAsString(P)) {
                        "AllOn" -> off.any { it }
                        "AnyOff" -> !off.any { it }
                        "AllOff" -> !off.all { it }
                        else -> off.all { it } // AnyOn
                    }
                    if (gone && count) groups.filter { it in hidden }.forEach { hit(it) }
                    gone
                }
                else -> false
            }
        }
    }

    private fun readLayers(catalog: COSDictionary): Layers? {
        val props = catalog.getDictionaryObject(OC_PROPERTIES) as? COSDictionary ?: return null
        val all = props.getDictionaryObject(OCGS) as? COSArray ?: return null
        val d = props.getDictionaryObject(D) as? COSDictionary
        val baseOff = d?.getNameAsString(BASE_STATE) == "OFF"
        fun members(arr: COSBase?): IdentityHashMap<COSDictionary, Boolean> {
            val m = IdentityHashMap<COSDictionary, Boolean>()
            (arr as? COSArray)?.let { a ->
                for (i in 0 until a.size()) (a.getObject(i) as? COSDictionary)?.let { m[it] = true }
            }
            return m
        }
        val off = members(d?.getDictionaryObject(OFF))
        val on = members(d?.getDictionaryObject(ON))
        val hidden = IdentityHashMap<COSDictionary, Boolean>()
        if (baseOff) {
            for (i in 0 until all.size()) (all.getObject(i) as? COSDictionary)?.let { if (it !in on) hidden[it] = true }
        } else {
            hidden.putAll(off)
        }
        return Layers(hidden, baseOff)
    }

    private fun hiddenLayers(c: Ctx): SanitizeGroup {
        val out = Collector()
        val layers = readLayers(c.catalog)
        c.layers = layers
        c.layersRead = true
        if (layers == null || layers.hidden.isEmpty()) return out.group(SanitizeCategory.HIDDEN_LAYERS)

        // content: marked-content blocks and XObjects on hidden layers, page by page
        val seenForms = IdentityHashMap<COSBase, Boolean>()
        for ((i, page) in c.doc.pages.withIndex()) {
            val res = page.resources?.cosObject
            val tokens = readTokens(page)
            if (tokens != null) {
                val r = filterTokens(tokens, res, layers)
                if (c.remove && r.removed > 0) {
                    val stream = PDStream(c.doc)
                    stream.createOutputStream(COSName.FLATE_DECODE).use { ContentStreamWriter(it).writeTokens(r.tokens) }
                    page.setContents(stream)
                }
                if (c.remove) dropResources(res, r)
            }
            filterForms(c, res, res, layers, seenForms, 0)

            // annotations that sit on a hidden layer
            val pd = page.cosObject
            val annots = pd.getDictionaryObject(ANNOTS) as? COSArray ?: continue
            val kept = COSArray()
            var changed = false
            for (k in 0 until annots.size()) {
                val a = annots.getObject(k) as? COSDictionary
                if (a != null && layers.isHidden(a.getDictionaryObject(OC) as? COSDictionary, count = true)) {
                    changed = true
                    out.add(SanitizeItem(SanitizeKind.HIDDEN_ANNOTATION, a.getNameAsString(SUBTYPE), null, i + 1))
                } else {
                    kept.add(annots.get(k))
                }
            }
            if (c.remove && changed) setAnnots(pd, kept)
        }

        // one finding per layer, with the number of elements it held
        val props = c.catalog.getDictionaryObject(OC_PROPERTIES) as? COSDictionary
        val all = props?.getDictionaryObject(OCGS) as? COSArray
        if (all != null) {
            for (i in 0 until all.size()) {
                val ocg = all.getObject(i) as? COSDictionary ?: continue
                if (ocg !in layers.hidden) continue
                out.add(SanitizeItem(SanitizeKind.LAYER, ocg.getString(COSName.NAME), elements = layers.hits[ocg] ?: 0))
            }
        }
        if (c.remove) pruneLayerList(c.catalog, layers)
        return out.group(SanitizeCategory.HIDDEN_LAYERS)
    }

    private class Filtered(
        val tokens: List<Any>,
        val removed: Int,
        val droppedProps: Set<COSName>,
        val droppedXObjects: Set<COSName>,
    )

    private fun readTokens(page: PDPage): List<Any>? = try {
        val parser = PDFStreamParser(page)
        parser.parse()
        ArrayList<Any>(parser.tokens)
    } catch (_: Exception) {
        null
    }

    private fun readTokens(form: PDFormXObject): List<Any>? = try {
        val parser = PDFStreamParser(form)
        parser.parse()
        ArrayList<Any>(parser.tokens)
    } catch (_: Exception) {
        null
    }

    // Cuts out `/OC /name BDC ... EMC` blocks and `/name Do` calls that sit on hidden layers.
    // A block whose q/Q or BT/ET do not balance inside is left alone (cutting it would shift
    // the graphics state of what follows).
    private fun filterTokens(tokens: List<Any>, res: COSDictionary?, layers: Layers): Filtered {
        val props = res?.getDictionaryObject(PROPERTIES) as? COSDictionary
        val xobjs = res?.getDictionaryObject(XOBJECT) as? COSDictionary
        val out = ArrayList<Any>(tokens.size)
        val droppedProps = HashSet<COSName>()
        val keptProps = HashSet<COSName>()
        val droppedX = HashSet<COSName>()
        var removed = 0
        var outStart = 0 // where the operands of the operator being read begin, in `out`
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            if (t !is Operator) {
                out.add(t)
                i++
                continue
            }
            val operands = out.subList(outStart, out.size)
            when (t.name) {
                "BDC" -> {
                    val tag = operands.getOrNull(0) as? COSName
                    val propToken = operands.getOrNull(1)
                    val prop = when (propToken) {
                        is COSName -> props?.getDictionaryObject(propToken) as? COSDictionary
                        is COSDictionary -> propToken
                        else -> null
                    }
                    if (operands.size == 2 && tag == OC && layers.isHidden(prop, count = false)) {
                        val end = matchingEmc(tokens, i)
                        if (end > 0 && balanced(tokens, i, end)) {
                            layers.isHidden(prop, count = true)
                            operands.clear()
                            removed++
                            (propToken as? COSName)?.let { droppedProps.add(it) }
                            i = end + 1
                            outStart = out.size
                            continue
                        }
                        layers.skipped++
                        (propToken as? COSName)?.let { keptProps.add(it) }
                    }
                }
                "Do" -> {
                    val name = operands.singleOrNull() as? COSName
                    val xo = name?.let { xobjs?.getDictionaryObject(it) as? COSDictionary }
                    if (xo != null && layers.isHidden(xo.getDictionaryObject(OC) as? COSDictionary, count = true)) {
                        operands.clear()
                        removed++
                        name?.let { droppedX.add(it) }
                        i++
                        outStart = out.size
                        continue
                    }
                }
            }
            out.add(t)
            outStart = out.size
            i++
        }
        return Filtered(out, removed, droppedProps - keptProps, droppedX)
    }

    // Index of the EMC that closes the BDC at `start`, or -1.
    private fun matchingEmc(tokens: List<Any>, start: Int): Int {
        var depth = 1
        var j = start + 1
        while (j < tokens.size) {
            val t = tokens[j]
            if (t is Operator) {
                when (t.name) {
                    "BMC", "BDC" -> depth++
                    "EMC" -> {
                        depth--
                        if (depth == 0) return j
                    }
                }
            }
            j++
        }
        return -1
    }

    // q/Q and BT/ET inside tokens[start..end] cancel out and never dip below zero.
    private fun balanced(tokens: List<Any>, start: Int, end: Int): Boolean {
        var q = 0
        var bt = 0
        for (j in start..end) {
            val t = tokens[j] as? Operator ?: continue
            when (t.name) {
                "q" -> q++
                "Q" -> if (--q < 0) return false
                "BT" -> bt++
                "ET" -> if (--bt < 0) return false
            }
        }
        return q == 0 && bt == 0
    }

    // Forgets resource entries nothing refers to any more, so the hidden data can drop out of the file.
    private fun dropResources(res: COSDictionary?, f: Filtered) {
        res ?: return
        (res.getDictionaryObject(PROPERTIES) as? COSDictionary)?.let { p -> f.droppedProps.forEach { p.removeItem(it) } }
        (res.getDictionaryObject(XOBJECT) as? COSDictionary)?.let { x -> f.droppedXObjects.forEach { x.removeItem(it) } }
    }

    // Form XObjects carry their own content, and may hold hidden blocks too.
    private fun filterForms(
        c: Ctx,
        res: COSDictionary?,
        parentRes: COSDictionary?,
        layers: Layers,
        seen: IdentityHashMap<COSBase, Boolean>,
        depth: Int,
    ) {
        if (depth > MAX_FORM_DEPTH) return
        val xobjs = res?.getDictionaryObject(XOBJECT) as? COSDictionary ?: return
        for (key in ArrayList(xobjs.keySet())) {
            val xo = xobjs.getDictionaryObject(key) as? COSStream ?: continue
            if (xo.getNameAsString(SUBTYPE) != "Form" || seen.put(xo, true) != null) continue
            val own = xo.getDictionaryObject(RESOURCES) as? COSDictionary ?: parentRes
            val form = PDFormXObject(xo)
            val tokens = readTokens(form)
            if (tokens != null) {
                val r = filterTokens(tokens, own, layers)
                if (c.remove && r.removed > 0) {
                    xo.createOutputStream(COSName.FLATE_DECODE).use { ContentStreamWriter(it).writeTokens(r.tokens) }
                    dropResources(own, r)
                }
            }
            filterForms(c, own, own, layers, seen, depth + 1)
        }
    }

    // Takes the hidden layers out of the layer list and its states, order and groups.
    private fun pruneLayerList(catalog: COSDictionary, layers: Layers) {
        val props = catalog.getDictionaryObject(OC_PROPERTIES) as? COSDictionary ?: return
        val drop = IdentityHashMap<COSDictionary, Boolean>()
        for (g in layers.hidden.keys) if (g !in layers.inMembership) drop[g] = true
        if (drop.isEmpty()) return

        (props.getDictionaryObject(OCGS) as? COSArray)?.let { pruneArray(it, drop) }
        (props.getDictionaryObject(D) as? COSDictionary)?.let { d ->
            for (key in listOf(OFF, ON, ORDER, LOCKED)) (d.getDictionaryObject(key) as? COSArray)?.let { pruneArray(it, drop) }
            (d.getDictionaryObject(RB_GROUPS) as? COSArray)?.let { pruneArray(it, drop) }
            (d.getDictionaryObject(AS) as? COSArray)?.let { events ->
                for (i in 0 until events.size()) {
                    ((events.getObject(i) as? COSDictionary)?.getDictionaryObject(OCGS) as? COSArray)?.let { pruneArray(it, drop) }
                }
            }
            // everything left was shown by choice, so "all off except ..." no longer applies
            if (layers.baseOff && drop.size == layers.hidden.size) d.removeItem(BASE_STATE)
        }
        val remaining = props.getDictionaryObject(OCGS) as? COSArray
        if (remaining == null || remaining.size() == 0) catalog.removeItem(OC_PROPERTIES)
    }

    private fun pruneArray(arr: COSArray, drop: IdentityHashMap<COSDictionary, Boolean>) {
        for (k in arr.size() - 1 downTo 0) {
            when (val o = arr.getObject(k)) {
                is COSDictionary -> if (o in drop) arr.remove(k)
                is COSArray -> {
                    pruneArray(o, drop)
                    // an Order group that is left with only its label
                    if (o.size() == 0 || (o.size() == 1 && o.getObject(0) is COSString)) arr.remove(k)
                }
                else -> Unit
            }
        }
    }

    // True when the annotation is handled (and counted) by the layers pass of this same run.
    private fun takenByLayer(c: Ctx, annot: COSDictionary): Boolean {
        if (!c.layersActive) return false
        if (!c.layersRead) {
            c.layers = readLayers(c.catalog)
            c.layersRead = true
        }
        val layers = c.layers ?: return false
        return layers.isHidden(annot.getDictionaryObject(OC) as? COSDictionary, count = false)
    }

    // ---- Helpers ---------------------------------------------------------------------------

    private fun setAnnots(page: COSDictionary, kept: COSArray) {
        if (kept.size() == 0) page.removeItem(ANNOTS) else page.setItem(ANNOTS, kept)
    }

    // Visits the images / forms a resource dictionary points to, forms recursively.
    private fun visitXObjects(
        res: COSDictionary?,
        seen: IdentityHashMap<COSBase, Boolean>,
        depth: Int,
        visit: (COSDictionary) -> Unit,
    ) {
        if (res == null || depth > MAX_FORM_DEPTH) return
        val xobjs = res.getDictionaryObject(XOBJECT) as? COSDictionary ?: return
        for (key in ArrayList(xobjs.keySet())) {
            val xo = xobjs.getDictionaryObject(key) as? COSStream ?: continue
            if (seen.put(xo, true) != null) continue
            visit(xo)
            if (xo.getNameAsString(SUBTYPE) == "Form") {
                visitXObjects(xo.getDictionaryObject(RESOURCES) as? COSDictionary, seen, depth + 1, visit)
            }
        }
    }

    // Walks a name tree (/Names pairs, /Kids).
    private fun walkNameTree(
        node: COSDictionary,
        seen: IdentityHashMap<COSDictionary, Boolean>,
        depth: Int,
        visit: (String?, COSBase?) -> Unit,
    ) {
        if (depth > 32 || seen.put(node, true) != null) return
        (node.getDictionaryObject(NAMES) as? COSArray)?.let { arr ->
            var i = 0
            while (i + 1 < arr.size()) {
                visit((arr.getObject(i) as? COSString)?.string, arr.getObject(i + 1))
                i += 2
            }
        }
        (node.getDictionaryObject(KIDS) as? COSArray)?.let { kids ->
            for (k in 0 until kids.size()) (kids.getObject(k) as? COSDictionary)?.let { walkNameTree(it, seen, depth + 1, visit) }
        }
    }

    private fun fileNameOf(spec: COSDictionary): String? =
        (spec.getString(UF) ?: spec.getString(F))?.takeIf { it.isNotBlank() }

    private fun sizeOf(spec: COSDictionary): String? {
        val ef = spec.getDictionaryObject(EF) as? COSDictionary ?: return null
        val stream = (ef.getDictionaryObject(UF) ?: ef.getDictionaryObject(F)) as? COSStream ?: return null
        val n = stream.getInt(COSName.LENGTH, -1)
        if (n < 0) return null
        return when {
            n < 1024 -> "$n B"
            n < 1024 * 1024 -> "${n / 1024} KB"
            else -> String.format(java.util.Locale.US, "%.1f MB", n / (1024f * 1024f))
        }
    }

    private fun textOf(b: COSBase?): String = when (b) {
        is COSString -> b.string
        is COSName -> b.name
        is COSNumber -> b.toString()
        else -> ""
    }

    private fun shorten(s: String): String {
        val t = s.trim()
        return if (t.length > MAX_VALUE_CHARS) t.take(MAX_VALUE_CHARS) + "…" else t
    }
}
