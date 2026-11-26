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
import sk.pdf.app.elementeditor.engine.FormFieldEditor
import java.util.IdentityHashMap

/**
 * One JavaScript action found in a document, with enough of its surroundings to change or
 * remove it in place. This app never runs JavaScript; a script is only read, written and
 * statically checked (see [ScriptLint]).
 *
 * [key] identifies the script between scans (it is rebuilt from where the script sits, so it
 * survives saving a change to the code itself). [trigger] is the raw PDF key of the event:
 * "O"/"C" for pages, "K"/"F"/"V"/"C" for fields, "WC"/"WS"/"DS"/"WP"/"DP" for the document,
 * "A" for a link or button action; null for named and open-action scripts.
 */
class ScriptEntry internal constructor(
    val key: String,
    val kind: JsKind,
    val page: Int?,
    val owner: String?,
    val trigger: String?,
    val code: String,
    internal val action: COSDictionary,
    internal val detach: () -> Unit,
)

/** Where a new script goes. */
sealed class ScriptTarget {
    /** A document-level script (runs when the document opens). */
    class Named(val name: String) : ScriptTarget()
    /** Runs when the document opens, after whatever the open action already does. */
    object Open : ScriptTarget()
    /** One of [ScriptEditor.DOCUMENT_TRIGGERS]. */
    class DocumentEvent(val trigger: String) : ScriptTarget()
    /** One of [ScriptEditor.PAGE_TRIGGERS], on the page at [pageIndex] (0-based). */
    class PageEvent(val pageIndex: Int, val trigger: String) : ScriptTarget()
    /** One of [ScriptEditor.FIELD_TRIGGERS], on the form widget at [widgetIndex] of that page. */
    class FieldEvent(val pageIndex: Int, val widgetIndex: Int, val trigger: String) : ScriptTarget()
}

/** Every script of a document, plus whether it carries an XFA package (which has its own scripts). */
class ScriptScan(val entries: List<ScriptEntry>, val hasXfa: Boolean)

object ScriptEditor {

    /** Document-level events, in the order Acrobat lists them. */
    val DOCUMENT_TRIGGERS = listOf("WC", "WS", "DS", "WP", "DP")
    val PAGE_TRIGGERS = listOf("O", "C")
    val FIELD_TRIGGERS = listOf("K", "F", "V", "C", "Fo", "Bl", "E", "X", "D", "U")

    private const val MAX_CHAIN = 64
    private const val MAX_NODES = 100_000

    private val S = COSName.getPDFName("S")
    private val JS = COSName.getPDFName("JS")
    private val JAVASCRIPT = COSName.getPDFName("JavaScript")
    private val NEXT = COSName.getPDFName("Next")
    private val A = COSName.getPDFName("A")
    private val AA = COSName.getPDFName("AA")
    private val NAMES = COSName.getPDFName("Names")
    private val KIDS = COSName.getPDFName("Kids")
    private val LIMITS = COSName.getPDFName("Limits")
    private val OPEN_ACTION = COSName.getPDFName("OpenAction")
    private val ANNOTS = COSName.getPDFName("Annots")
    private val OUTLINES = COSName.getPDFName("Outlines")
    private val FIRST = COSName.getPDFName("First")
    private val ACRO_FORM = COSName.getPDFName("AcroForm")
    private val XFA = COSName.getPDFName("XFA")
    private val CO = COSName.getPDFName("CO")
    private val ACTION = COSName.getPDFName("Action")
    private val GOTO = COSName.getPDFName("GoTo")
    private val D = COSName.getPDFName("D")

    // ---- Reading ------------------------------------------------------------------------

    fun scan(doc: PDDocument): ScriptScan {
        val out = ArrayList<ScriptEntry>()
        val counters = HashMap<String, Int>()
        val catalog = doc.documentCatalog.cosObject

        val add: (JsKind, Int?, String?, String?, COSDictionary, () -> Unit) -> Unit =
            { kind, page, owner, trigger, action, detach ->
                val base = "$kind|${page ?: 0}|${owner.orEmpty()}|${trigger.orEmpty()}"
                val n = counters[base] ?: 0
                counters[base] = n + 1
                out.add(ScriptEntry("$base#$n", kind, page, owner, trigger, readCode(action), action, detach))
            }

        // Document-level named scripts.
        val tree = ((catalog.getDictionaryObject(NAMES) as? COSDictionary)
            ?.getDictionaryObject(JAVASCRIPT)) as? COSDictionary
        if (tree != null) collectNamed(tree, IdentityHashMap(), 0, add)

        // Open action.
        (catalog.getDictionaryObject(OPEN_ACTION) as? COSDictionary)?.let { oa ->
            walk(oa, { v -> setOrRemove(catalog, OPEN_ACTION, v) }, JsKind.OPEN_ACTION, null, null, null, add, 0)
        }

        // Document events.
        walkAdditional(catalog, JsKind.DOCUMENT_EVENT, null, null, add)

        // Pages, their link / form widgets.
        val seen = IdentityHashMap<COSDictionary, Boolean>()
        for ((i, page) in doc.pages.withIndex()) {
            val pd = page.cosObject
            walkAdditional(pd, JsKind.PAGE_EVENT, i + 1, null, add)
            val annots = pd.getDictionaryObject(ANNOTS) as? COSArray ?: continue
            for (k in 0 until annots.size()) {
                val a = annots.getObject(k) as? COSDictionary ?: continue
                seen[a] = true
                val name = FormFieldEditor.fullName(a).ifEmpty { null }
                (a.getDictionaryObject(A) as? COSDictionary)?.let { act ->
                    walk(act, { v -> setOrRemove(a, A, v) }, JsKind.ANNOTATION_ACTION, i + 1, name, "A", add, 0)
                }
                walkAdditional(a, JsKind.ANNOTATION_EVENT, i + 1, name, add)
            }
        }

        // Fields that are not themselves widgets (a field whose widgets are its kids) keep
        // their events on the field, which no page lists.
        val acro = catalog.getDictionaryObject(ACRO_FORM) as? COSDictionary
        (acro?.getDictionaryObject(COSName.FIELDS) as? COSArray)?.let { roots ->
            var count = 0
            fun visit(node: COSDictionary, depth: Int) {
                if (depth > 32 || count++ > MAX_NODES) return
                if (seen.put(node, true) == null) {
                    walkAdditional(node, JsKind.ANNOTATION_EVENT, null, FormFieldEditor.fullName(node).ifEmpty { null }, add)
                }
                (node.getDictionaryObject(KIDS) as? COSArray)?.let { kids ->
                    for (i in 0 until kids.size()) (kids.getObject(i) as? COSDictionary)?.let { visit(it, depth + 1) }
                }
            }
            for (i in 0 until roots.size()) (roots.getObject(i) as? COSDictionary)?.let { visit(it, 0) }
        }

        // Bookmarks.
        (catalog.getDictionaryObject(OUTLINES) as? COSDictionary)?.let { root ->
            var count = 0
            val seenItems = IdentityHashMap<COSDictionary, Boolean>()
            fun walkOutline(first: COSBase?) {
                var item = first as? COSDictionary
                while (item != null && count < MAX_NODES && seenItems.put(item, true) == null) {
                    count++
                    val holder: COSDictionary = item
                    val title = holder.getString(COSName.TITLE)
                    (holder.getDictionaryObject(A) as? COSDictionary)?.let { act ->
                        walk(act, { v -> setOrRemove(holder, A, v) }, JsKind.BOOKMARK, null, title, "A", add, 0)
                    }
                    walkOutline(holder.getDictionaryObject(FIRST))
                    item = holder.getDictionaryObject(NEXT) as? COSDictionary
                }
            }
            walkOutline(root.getDictionaryObject(FIRST))
        }

        return ScriptScan(out, acro?.containsKey(XFA) == true)
    }

    /** Names of every form field (and field group) in the document, for the "unknown field" check. */
    fun fieldNames(doc: PDDocument): Set<String> = try {
        val acro = doc.documentCatalog?.acroForm
        if (acro == null) emptySet()
        else acro.fieldTree.mapNotNull { it.fullyQualifiedName }.toSet()
    } catch (_: Throwable) {
        emptySet()
    }

    // ---- Changing -----------------------------------------------------------------------

    /** Replaces the code of an existing script. */
    fun setCode(entry: ScriptEntry, code: String) {
        entry.action.setItem(S, JAVASCRIPT)
        entry.action.setItem(JS, COSString(code))
    }

    /** Removes the script. Other actions chained to it stay. */
    fun remove(entry: ScriptEntry) = entry.detach()

    // ---- Adding -------------------------------------------------------------------------

    /** A document-level script (Names > JavaScript). Runs when the document opens. Returns its (unique) name. */
    fun addDocumentScript(doc: PDDocument, name: String, code: String): String {
        val catalog = doc.documentCatalog.cosObject
        val names = catalog.getDictionaryObject(NAMES) as? COSDictionary
            ?: COSDictionary().also { catalog.setItem(NAMES, it) }
        val tree = names.getDictionaryObject(JAVASCRIPT) as? COSDictionary
            ?: COSDictionary().also { names.setItem(JAVASCRIPT, it) }

        val existing = HashSet<String>()
        collectNames(tree, existing, IdentityHashMap(), 0)
        val base = name.trim().ifEmpty { "Script" }
        var unique = base
        var n = 2
        while (unique in existing) unique = "$base ($n)".also { n++ }

        // Walk to the leaf the name belongs in, so the tree stays sorted.
        val path = ArrayList<COSDictionary>()
        var node = tree
        while (path.size < 32) {
            val kids = node.getDictionaryObject(KIDS) as? COSArray ?: break
            path.add(node)
            var pick: COSDictionary? = null
            for (i in 0 until kids.size()) {
                val kid = kids.getObject(i) as? COSDictionary ?: continue
                if (pick == null) pick = kid
                val lo = ((kid.getDictionaryObject(LIMITS) as? COSArray)?.getObject(0) as? COSString)?.string
                if (lo != null && lo <= unique) pick = kid
            }
            node = pick ?: break
        }
        path.add(node)

        val pairs = node.getDictionaryObject(NAMES) as? COSArray
            ?: COSArray().also { node.setItem(NAMES, it) }
        var at = 0
        while (at + 1 < pairs.size()) {
            val existingName = (pairs.getObject(at) as? COSString)?.string ?: ""
            if (existingName > unique) break
            at += 2
        }
        pairs.add(at, scriptAction(code))
        pairs.add(at, COSString(unique))

        for (p in path) {
            if (p === tree) continue // the root carries no /Limits
            val lim = p.getDictionaryObject(LIMITS) as? COSArray
            if (lim == null) {
                val fresh = COSArray()
                fresh.add(COSString(unique)); fresh.add(COSString(unique))
                p.setItem(LIMITS, fresh)
            } else if (lim.size() >= 2) {
                val lo = (lim.getObject(0) as? COSString)?.string
                val hi = (lim.getObject(1) as? COSString)?.string
                if (lo == null || unique < lo) lim.set(0, COSString(unique))
                if (hi == null || unique > hi) lim.set(1, COSString(unique))
            }
        }
        return unique
    }

    /** Runs when the document is opened (added after whatever the open action already does). */
    fun addOpenScript(doc: PDDocument, code: String) {
        val catalog = doc.documentCatalog.cosObject
        val script = scriptAction(code)
        when (val current = catalog.getDictionaryObject(OPEN_ACTION)) {
            null -> catalog.setItem(OPEN_ACTION, script)
            is COSDictionary -> appendToChain(current, script)
            is COSArray -> {
                // A plain destination: keep it as a go-to action that the script follows.
                val goTo = COSDictionary()
                goTo.setItem(COSName.TYPE, ACTION)
                goTo.setItem(S, GOTO)
                goTo.setItem(D, current)
                goTo.setItem(NEXT, script)
                catalog.setItem(OPEN_ACTION, goTo)
            }
            else -> catalog.setItem(OPEN_ACTION, script)
        }
    }

    /** One of [DOCUMENT_TRIGGERS] (before / after closing, saving, printing). */
    fun addDocumentEvent(doc: PDDocument, trigger: String, code: String) {
        addAdditional(doc.documentCatalog.cosObject, trigger, code)
    }

    /** One of [PAGE_TRIGGERS]: the page is opened (O) or closed (C). */
    fun addPageEvent(doc: PDDocument, pageIndex: Int, trigger: String, code: String) {
        addAdditional(doc.getPage(pageIndex).cosObject, trigger, code)
    }

    /**
     * An event on a form field, one of [FIELD_TRIGGERS], for the widget at [widgetIndex] in the
     * page's annotation list. Events live on the field, so a widget that only stands for a
     * field defined further up gets it on that field. A calculation also joins the form's
     * calculation order, without which a viewer would not run it.
     */
    fun addFieldEvent(doc: PDDocument, pageIndex: Int, widgetIndex: Int, trigger: String, code: String): Boolean {
        val widget = doc.getPage(pageIndex).annotations.getOrNull(widgetIndex)?.cosObject ?: return false
        val parent = widget.getDictionaryObject(COSName.PARENT) as? COSDictionary
        val field = if (!widget.containsKey(COSName.T) && parent != null) parent else widget
        addAdditional(field, trigger, code)
        if (trigger == "C") {
            val acro = doc.documentCatalog.cosObject.getDictionaryObject(ACRO_FORM) as? COSDictionary
            if (acro != null) {
                val order = acro.getDictionaryObject(CO) as? COSArray
                    ?: COSArray().also { acro.setItem(CO, it) }
                var present = false
                for (i in 0 until order.size()) if (order.getObject(i) === field) present = true
                if (!present) order.add(field)
            }
        }
        return true
    }

    /** Adds [code] at [target]; false when the target does not exist (a page or field that is gone). */
    fun add(doc: PDDocument, target: ScriptTarget, code: String): Boolean = try {
        when (target) {
            is ScriptTarget.Named -> { addDocumentScript(doc, target.name, code); true }
            ScriptTarget.Open -> { addOpenScript(doc, code); true }
            is ScriptTarget.DocumentEvent -> { addDocumentEvent(doc, target.trigger, code); true }
            is ScriptTarget.PageEvent -> {
                if (target.pageIndex !in 0 until doc.numberOfPages) false
                else { addPageEvent(doc, target.pageIndex, target.trigger, code); true }
            }
            is ScriptTarget.FieldEvent ->
                if (target.pageIndex !in 0 until doc.numberOfPages) false
                else addFieldEvent(doc, target.pageIndex, target.widgetIndex, target.trigger, code)
        }
    } catch (_: Exception) {
        false
    }

    // ---- Helpers ------------------------------------------------------------------------

    private fun scriptAction(code: String): COSDictionary = COSDictionary().apply {
        setItem(COSName.TYPE, ACTION)
        setItem(S, JAVASCRIPT)
        setItem(JS, COSString(code))
    }

    private fun addAdditional(owner: COSDictionary, trigger: String, code: String) {
        val aa = owner.getDictionaryObject(AA) as? COSDictionary
            ?: COSDictionary().also { owner.setItem(AA, it) }
        val key = COSName.getPDFName(trigger)
        val script = scriptAction(code)
        val existing = aa.getDictionaryObject(key) as? COSDictionary
        if (existing == null) aa.setItem(key, script) else appendToChain(existing, script)
    }

    // Puts [action] at the end of the chain that starts at [head].
    private fun appendToChain(head: COSDictionary, action: COSDictionary) {
        var tail = head
        var guard = 0
        while (guard++ < MAX_CHAIN) {
            when (val next = tail.getDictionaryObject(NEXT)) {
                null -> { tail.setItem(NEXT, action); return }
                is COSDictionary -> tail = next
                is COSArray -> { next.add(action); return }
                else -> { tail.setItem(NEXT, action); return }
            }
        }
    }

    private fun isScript(action: COSDictionary) =
        action.getCOSName(S) == JAVASCRIPT || action.containsKey(JS)

    private fun setOrRemove(owner: COSDictionary, key: COSName, value: COSBase?) {
        if (value == null) owner.removeItem(key) else owner.setItem(key, value)
    }

    private fun walkAdditional(
        owner: COSDictionary,
        kind: JsKind,
        page: Int?,
        label: String?,
        add: (JsKind, Int?, String?, String?, COSDictionary, () -> Unit) -> Unit,
    ) {
        val aa = owner.getDictionaryObject(AA) as? COSDictionary ?: return
        for (key in ArrayList(aa.keySet())) {
            val act = aa.getDictionaryObject(key) as? COSDictionary ?: continue
            walk(
                act,
                { v ->
                    setOrRemove(aa, key, v)
                    if (aa.size() == 0) owner.removeItem(AA)
                },
                kind, page, label, key.name, add, 0,
            )
        }
    }

    // Visits an action and the chain after it. [setSlot] puts a replacement into whatever
    // holds the action (null removes it).
    private fun walk(
        action: COSDictionary,
        setSlot: (COSBase?) -> Unit,
        kind: JsKind,
        page: Int?,
        owner: String?,
        trigger: String?,
        add: (JsKind, Int?, String?, String?, COSDictionary, () -> Unit) -> Unit,
        depth: Int,
    ) {
        if (depth > MAX_CHAIN) return
        if (isScript(action)) add(kind, page, owner, trigger, action) { detachAction(action, setSlot) }
        when (val next = action.getDictionaryObject(NEXT)) {
            is COSDictionary -> walk(
                next,
                { v -> if (v == null) action.removeItem(NEXT) else action.setItem(NEXT, v) },
                kind, page, owner, trigger, add, depth + 1,
            )
            is COSArray -> for (i in 0 until next.size()) {
                val el = next.getObject(i) as? COSDictionary ?: continue
                walk(
                    el,
                    { v ->
                        var at = -1
                        for (j in 0 until next.size()) if (next.getObject(j) === el) at = j
                        if (at >= 0) { if (v == null) next.remove(at) else next.set(at, v) }
                    },
                    kind, page, owner, trigger, add, depth + 1,
                )
            }
            else -> Unit
        }
    }

    // Cuts a script out of the place that holds it; whatever followed it takes its place.
    private fun detachAction(action: COSDictionary, setSlot: (COSBase?) -> Unit) {
        val replacement: COSBase? = when (val next = action.getDictionaryObject(NEXT)) {
            is COSDictionary -> next
            is COSArray -> {
                val items = (0 until next.size()).mapNotNull { next.getObject(it) as? COSDictionary }
                val head = items.firstOrNull()
                if (head != null && items.size > 1 && !head.containsKey(NEXT)) {
                    val rest = COSArray()
                    items.drop(1).forEach { rest.add(it) }
                    head.setItem(NEXT, if (rest.size() == 1) rest.get(0) else rest)
                }
                head
            }
            else -> null
        }
        setSlot(replacement)
    }

    private fun collectNamed(
        node: COSDictionary,
        seen: IdentityHashMap<COSDictionary, Boolean>,
        depth: Int,
        add: (JsKind, Int?, String?, String?, COSDictionary, () -> Unit) -> Unit,
    ) {
        if (depth > 32 || seen.put(node, true) != null) return
        (node.getDictionaryObject(NAMES) as? COSArray)?.let { arr ->
            var i = 0
            while (i + 1 < arr.size()) {
                val name = (arr.getObject(i) as? COSString)?.string
                val act = arr.getObject(i + 1) as? COSDictionary
                if (act != null) {
                    add(JsKind.NAMED, null, name, null, act) {
                        // the name and its action are two neighbouring entries
                        for (j in 0 until arr.size()) {
                            if (arr.getObject(j) === act && j > 0) {
                                arr.remove(j)
                                arr.remove(j - 1)
                                break
                            }
                        }
                    }
                }
                i += 2
            }
        }
        (node.getDictionaryObject(KIDS) as? COSArray)?.let { kids ->
            for (k in 0 until kids.size()) {
                (kids.getObject(k) as? COSDictionary)?.let { collectNamed(it, seen, depth + 1, add) }
            }
        }
    }

    private fun collectNames(
        node: COSDictionary,
        out: MutableSet<String>,
        seen: IdentityHashMap<COSDictionary, Boolean>,
        depth: Int,
    ) {
        if (depth > 32 || seen.put(node, true) != null) return
        (node.getDictionaryObject(NAMES) as? COSArray)?.let { arr ->
            var i = 0
            while (i + 1 < arr.size()) {
                (arr.getObject(i) as? COSString)?.string?.let { out.add(it) }
                i += 2
            }
        }
        (node.getDictionaryObject(KIDS) as? COSArray)?.let { kids ->
            for (k in 0 until kids.size()) (kids.getObject(k) as? COSDictionary)?.let { collectNames(it, out, seen, depth + 1) }
        }
    }

    private fun readCode(action: COSDictionary): String {
        val text = try {
            when (val js = action.getDictionaryObject(JS)) {
                is COSString -> js.string
                is COSStream -> js.createInputStream().use { decode(it.readBytes()) }
                else -> ""
            }
        } catch (_: Exception) {
            ""
        }
        // Acrobat writes \r between lines; the editor works with \n.
        return text.replace("\r\n", "\n").replace('\r', '\n')
    }

    private fun decode(b: ByteArray): String = when {
        b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
        b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
        b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() ->
            String(b, 3, b.size - 3, Charsets.UTF_8)
        else -> String(b, Charsets.UTF_8)
    }
}
