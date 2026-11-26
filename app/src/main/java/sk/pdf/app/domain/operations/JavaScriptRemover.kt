// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.util.IdentityHashMap

// Where a script was found.
enum class JsKind {
    NAMED,              // document-level script (Names > JavaScript)
    OPEN_ACTION,        // runs when the document is opened
    DOCUMENT_EVENT,     // before/after close, save, print
    PAGE_EVENT,         // when a page is opened or closed
    ANNOTATION_ACTION,  // link / button action
    ANNOTATION_EVENT,   // form field event: format, validate, calculate, focus...
    BOOKMARK,           // action on an outline entry
    XFA,                // XFA form package, which carries its own scripts
}

/** One script. `page` is 1-based when it belongs to a page; `label` is a script or field name. */
class JsFinding(val kind: JsKind, val page: Int?, val label: String?, val source: String)

/**
 * Finds JavaScript in a PDF and removes it everywhere it can run from: document scripts,
 * the open action, document / page / annotation / form-field actions, bookmarks and XFA.
 * Other actions (go to page, open link...) are kept. Save the document with a full
 * rewrite afterwards, so the removed objects are not left in the file.
 */
object JavaScriptRemover {

    private const val MAX_SOURCE_CHARS = 600
    private const val MAX_CHAIN = 64
    private const val MAX_NODES = 200_000

    private val S = COSName.getPDFName("S")
    private val JS = COSName.getPDFName("JS")
    private val JAVASCRIPT = COSName.getPDFName("JavaScript")
    private val NEXT = COSName.getPDFName("Next")
    private val A = COSName.getPDFName("A")
    private val AA = COSName.getPDFName("AA")
    private val NAMES = COSName.getPDFName("Names")
    private val KIDS = COSName.getPDFName("Kids")
    private val OPEN_ACTION = COSName.getPDFName("OpenAction")
    private val ANNOTS = COSName.getPDFName("Annots")
    private val OUTLINES = COSName.getPDFName("Outlines")
    private val FIRST = COSName.getPDFName("First")
    private val ACRO_FORM = COSName.getPDFName("AcroForm")
    private val XFA = COSName.getPDFName("XFA")
    private val T = COSName.getPDFName("T")

    /** Read-only: every script in the document. */
    fun scan(doc: PDDocument): List<JsFinding> = process(doc, remove = false)

    /** Removes every script; returns how many were found (and removed). */
    fun strip(doc: PDDocument): Int = process(doc, remove = true).size

    private fun process(doc: PDDocument, remove: Boolean): List<JsFinding> {
        val out = ArrayList<JsFinding>()
        val catalog = doc.documentCatalog.cosObject

        // Document-level named scripts.
        (catalog.getDictionaryObject(NAMES) as? COSDictionary)?.let { names ->
            val tree = names.getDictionaryObject(JAVASCRIPT) as? COSDictionary
            if (tree != null) {
                collectNamed(tree, out, IdentityHashMap(), 0)
                if (remove) names.removeItem(JAVASCRIPT)
            }
        }

        // Open action: a script, or an action chain that has one.
        catalog.getDictionaryObject(OPEN_ACTION)?.let { oa ->
            if (oa is COSDictionary) {
                val replacement = filterAction(oa, JsKind.OPEN_ACTION, null, null, out, remove)
                if (remove) setOrRemove(catalog, OPEN_ACTION, replacement)
            }
        }

        // Document events (WC, WS, DS, WP, DP).
        filterAdditional(catalog, JsKind.DOCUMENT_EVENT, null, null, out, remove)

        // Pages and their annotations / form widgets.
        for ((i, page) in doc.pages.withIndex()) {
            val pd = page.cosObject
            filterAdditional(pd, JsKind.PAGE_EVENT, i + 1, null, out, remove)
            val annots = pd.getDictionaryObject(ANNOTS) as? COSArray ?: continue
            for (k in 0 until annots.size()) {
                val a = annots.getObject(k) as? COSDictionary ?: continue
                val name = a.getString(T)
                (a.getDictionaryObject(A) as? COSDictionary)?.let { act ->
                    val rep = filterAction(act, JsKind.ANNOTATION_ACTION, i + 1, name, out, remove)
                    if (remove) setOrRemove(a, A, rep)
                }
                filterAdditional(a, JsKind.ANNOTATION_EVENT, i + 1, name, out, remove)
            }
        }

        // Bookmarks.
        (catalog.getDictionaryObject(OUTLINES) as? COSDictionary)?.let { root ->
            var count = 0
            val seen = IdentityHashMap<COSDictionary, Boolean>()
            fun walk(first: COSBase?) {
                var item = first as? COSDictionary
                while (item != null && count < MAX_NODES && seen.put(item, true) == null) {
                    count++
                    val title = item.getString(COSName.TITLE)
                    (item.getDictionaryObject(A) as? COSDictionary)?.let { act ->
                        val rep = filterAction(act, JsKind.BOOKMARK, null, title, out, remove)
                        if (remove) setOrRemove(item!!, A, rep)
                    }
                    walk(item.getDictionaryObject(FIRST))
                    item = item.getDictionaryObject(NEXT) as? COSDictionary
                }
            }
            walk(root.getDictionaryObject(FIRST))
        }

        // XFA forms bring their own scripts inside the XML package.
        (catalog.getDictionaryObject(ACRO_FORM) as? COSDictionary)?.let { form ->
            if (form.containsKey(XFA)) {
                out.add(JsFinding(JsKind.XFA, null, null, ""))
                if (remove) form.removeItem(XFA)
            }
        }
        return out
    }

    // ---- Helpers -------------------------------------------------------------------------

    // Walks a name tree (/Names pairs, /Kids) and records each script.
    private fun collectNamed(node: COSDictionary, out: MutableList<JsFinding>, seen: IdentityHashMap<COSDictionary, Boolean>, depth: Int) {
        if (depth > 32 || seen.put(node, true) != null) return
        (node.getDictionaryObject(NAMES) as? COSArray)?.let { arr ->
            var i = 0
            while (i + 1 < arr.size()) {
                val name = (arr.getObject(i) as? COSString)?.string
                (arr.getObject(i + 1) as? COSDictionary)?.let { act ->
                    out.add(JsFinding(JsKind.NAMED, null, name, sourceOf(act)))
                }
                i += 2
            }
        }
        (node.getDictionaryObject(KIDS) as? COSArray)?.let { kids ->
            for (k in 0 until kids.size()) {
                (kids.getObject(k) as? COSDictionary)?.let { collectNamed(it, out, seen, depth + 1) }
            }
        }
    }

    // An /AA dictionary: every entry is an action that is checked like any other.
    private fun filterAdditional(
        owner: COSDictionary,
        kind: JsKind,
        page: Int?,
        label: String?,
        out: MutableList<JsFinding>,
        remove: Boolean,
    ) {
        val aa = owner.getDictionaryObject(AA) as? COSDictionary ?: return
        for (key in ArrayList(aa.keySet())) {
            val act = aa.getDictionaryObject(key) as? COSDictionary ?: continue
            val rep = filterAction(act, kind, page, label, out, remove)
            if (remove) setOrRemove(aa, key, rep)
        }
        if (remove && aa.size() == 0) owner.removeItem(AA)
    }

    // Records the scripts in an action chain (and, when `remove` is set, cuts them out of it).
    // Returns what should stand in its place: the
    // same action when it holds no script, otherwise the first script-free action that
    // followed it, or null.
    private fun filterAction(
        action: COSDictionary,
        kind: JsKind,
        page: Int?,
        label: String?,
        out: MutableList<JsFinding>,
        remove: Boolean,
        depth: Int = 0,
    ): COSDictionary? {
        if (depth > MAX_CHAIN) return null
        val next = action.getDictionaryObject(NEXT)
        val isScript = action.getCOSName(S) == JAVASCRIPT || action.containsKey(JS)
        if (isScript) out.add(JsFinding(kind, page, label, sourceOf(action)))

        // the rest of the chain, reduced to its script-free actions
        val rest: COSBase? = when (next) {
            is COSDictionary -> filterAction(next, kind, page, label, out, remove, depth + 1)
            is COSArray -> {
                val kept = COSArray()
                for (i in 0 until next.size()) {
                    (next.getObject(i) as? COSDictionary)
                        ?.let { filterAction(it, kind, page, label, out, remove, depth + 1) }
                        ?.let { kept.add(it) }
                }
                if (kept.size() == 0) null else kept
            }
            else -> null
        }
        if (isScript) {
            return when (rest) {
                is COSDictionary -> rest
                is COSArray -> (rest.getObject(0) as? COSDictionary) // a lone follower stands in
                else -> null
            }
        }
        // only a real removal may change the document; a scan leaves it untouched
        if (remove) {
            if (rest == null) action.removeItem(NEXT) else action.setItem(NEXT, rest)
        }
        return action
    }

    private fun setOrRemove(owner: COSDictionary, key: COSName, value: COSDictionary?) {
        if (value == null) owner.removeItem(key) else owner.setItem(key, value)
    }

    private fun sourceOf(action: COSDictionary): String {
        val js = action.getDictionaryObject(JS)
        val text = try {
            when (js) {
                is COSString -> js.string
                is COSStream -> js.createInputStream().use { String(it.readBytes(), Charsets.UTF_8) }
                else -> ""
            }
        } catch (_: Exception) {
            ""
        }
        val t = text.trim()
        return if (t.length > MAX_SOURCE_CHARS) t.take(MAX_SOURCE_CHARS) + "…" else t
    }
}
