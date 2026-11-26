// Copyright (c) 2026 Shardul Vikram Singh
// Originally from https://github.com/shardulvs/pdfinspector-android (MIT)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: MIT

package sk.pdf.app.elementeditor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import sk.pdf.app.util.FormOverlay
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import sk.pdf.app.R
import sk.pdf.app.domain.operations.PdfSanitizer
import sk.pdf.app.domain.operations.SanitizeCategory
import sk.pdf.app.domain.operations.SanitizeReport
import sk.pdf.app.elementeditor.engine.Bounds
import sk.pdf.app.elementeditor.engine.ContentStreamEngine
import sk.pdf.app.elementeditor.engine.DrawNode
import sk.pdf.app.elementeditor.engine.EditCaps
import sk.pdf.app.elementeditor.engine.EditRequest
import sk.pdf.app.elementeditor.engine.EditResult
import sk.pdf.app.elementeditor.engine.ElementEditor
import sk.pdf.app.elementeditor.engine.FormFieldEditor
import sk.pdf.app.elementeditor.engine.FormFieldItem
import sk.pdf.app.elementeditor.engine.FormTreeState
import sk.pdf.app.elementeditor.engine.FrameOps
import sk.pdf.app.elementeditor.engine.InkBaker
import sk.pdf.app.elementeditor.engine.InkStroke
import sk.pdf.app.elementeditor.engine.TextBoxBaker
import sk.pdf.app.elementeditor.engine.TextFlow
import sk.pdf.app.elementeditor.engine.TextBoxSpec
import sk.pdf.app.elementeditor.engine.TextFamily
import sk.pdf.app.elementeditor.engine.NodeKind
import sk.pdf.app.elementeditor.engine.NoteEditor
import sk.pdf.app.elementeditor.engine.NoteItem
import sk.pdf.app.elementeditor.engine.OBox
import sk.pdf.app.elementeditor.engine.PageMark
import sk.pdf.app.elementeditor.engine.PageMarks
import sk.pdf.app.elementeditor.engine.Redactor
import sk.pdf.app.elementeditor.engine.ParsedPage
import sk.pdf.app.elementeditor.engine.SearchHit
import sk.pdf.app.elementeditor.engine.TextSearch
import sk.pdf.app.elementeditor.engine.Vec
import sk.pdf.app.elementeditor.engine.collectGroupIds
import sk.pdf.app.elementeditor.engine.findNode
import sk.pdf.app.elementeditor.engine.findParent
import sk.pdf.app.elementeditor.ui.ElementAlign
import sk.pdf.app.elementeditor.ui.InkTool
import sk.pdf.app.elementeditor.ui.PageTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import sk.pdf.app.util.AppStrings

class ElementEditorViewModel : ViewModel() {

    var state by mutableStateOf(PdfUiState())
        private set

    // Volatile: onCleared() and the IO-thread saves look at it from different threads.
    @Volatile
    private var document: PDDocument? = null
    var parsed: ParsedPage? = null
        private set

    private var pdfRenderer: PdfRenderer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var cacheFile: File? = null
    private val renderMutex = Mutex()
    // Plain renders of a page for the continuous page list, well below the active page's
    // full-quality tile pipeline: capped so scrolling through a big document can't pile up
    // unbounded bitmaps.
    private val previewCache = object : LinkedHashMap<Int, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Bitmap>) = size > 12
    }

    private var fontCatalog: FontCatalog? = null
    // Set once something an incremental save cannot reach was added (a font, an
    // ExtGState or image resource, an annotation); saves are then written in full.
    private var needsFullSave = false

    private val undoStack = ArrayDeque<EditSnapshot>()
    private val redoStack = ArrayDeque<EditSnapshot>()
    private var historyBytes = 0L

    private var appContext: Context? = null

    // Serialises everything that touches the PDDocument. Ink is baked into the page
    // in the background, so edits, page changes, undo and save must not overlap it.
    private val docMutex = Mutex()

    // Highlighter / marker state. Strokes wait in pendingInk (painted by the canvas
    // as an overlay) until the user pauses, then are baked into the page content
    // stream in one pass; see flushInkLocked.
    var inkTool by mutableStateOf(InkTool.SELECT)
        private set
    var inkColor by mutableStateOf(Color.YELLOW)
        private set
    var highlighterWidthPt by mutableStateOf(DEFAULT_HIGHLIGHTER_PT)
        private set
    var markerWidthPt by mutableStateOf(DEFAULT_MARKER_PT)
        private set
    var eraserWidthPt by mutableStateOf(DEFAULT_ERASER_PT)
        private set

    // The text box being typed into (null when none). Lives in the view model so
    // every other operation can bake it first; see commitDraftLocked.
    var textDraft by mutableStateOf<TextDraft?>(null)
        private set

    // Bookkeeping to put an untouched, reopened box back exactly as it was.
    private var draftBaseDepth = -1
    private var dirtyBeforeDraft = false

    // Formatting carried over to the next text box, like Acrobat's "last used".
    private var prefFamily = TextFamily.SANS
    private var prefFontKey = ""
    private var prefBold = false
    private var prefItalic = false
    private var prefSize = DEFAULT_TEXT_PT
    private var prefArgb = Color.BLACK
    private var prefAlign = 0

    // What part of the page is on screen (PDF points), reported by the canvas so new
    // images land where the user is looking.
    class ViewHint(val cx: Float, val cy: Float, val widthPt: Float)

    var viewHint: ViewHint? = null
    val pendingInk = mutableStateListOf<InkStroke>()
    val redactMarks = mutableStateListOf<RedactMark>()

    // What "Clean before sharing" found in the open document; non-null while its dialog shows.
    var sanitizeReport by mutableStateOf<SanitizeReport?>(null)
        private set
    private var inkFlushJob: Job? = null
    private var inkFlushing = false
    private var nextInkBatch = 1

    fun open(context: Context, uri: Uri, password: String? = null) {
        appContext = context.applicationContext
        state = state.copy(loading = true, error = null, passwordRequired = false)
        viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { context.getString(R.string.cannot_open_the_selected_file) }.readBytes()
                    }
                    val file = File(context.cacheDir, "working.pdf")
                    file.writeBytes(bytes)
                    val doc = if (password != null) {
                        PDDocument.load(bytes, password)
                    } else {
                        PDDocument.load(bytes)
                    }
                    doc to file
                }
                docMutex.withLock {
                    inkFlushJob?.cancel()
                    pendingInk.clear()
                    redactMarks.clear()
                    sanitizeReport = null
                    textDraft = null
                    document?.close()
                    closeRenderer()
                    clearHistory()
                    document = loaded.first
                    cacheFile = loaded.second
                    fontCatalog = FontCatalog(context.applicationContext)
                    needsFullSave = false
                    previewCache.clear()
                    openRenderer(loaded.second)
                    renderPage(0)
                    val aspects = (0 until loaded.first.numberOfPages).map { i ->
                        val p = loaded.first.getPage(i)
                        val crop = p.cropBox
                        val rot = ((p.rotation % 360) + 360) % 360
                        if (rot == 90 || rot == 270) PageAspect(crop.height, crop.width)
                        else PageAspect(crop.width, crop.height)
                    }
                    state = state.copy(
                        loading = false,
                        hasDocument = true,
                        pageCount = loaded.first.numberOfPages,
                        pageIndex = 0,
                        pageAspects = aspects,
                        fileName = displayName(context, uri),
                        documentToken = state.documentToken + 1,
                        canUndo = false,
                        canRedo = false,
                        searchResults = emptyList(),
                        searchHits = emptyList(),
                        searchCurrent = -1,
                        searchQuery = "",
                    )
                }
            } catch (t: InvalidPasswordException) {
                state = state.copy(loading = false, passwordRequired = true)
            } catch (t: Throwable) {
                Log.e(TAG, "open failed", t)
                state = state.copy(loading = false, error = t.message ?: context.getString(R.string.failed_to_open_pdf))
            }
        }
    }

    // Finds every occurrence of the text (not just the pages it is on), so the canvas can
    // highlight each one and the arrows can step through them.
    fun search(query: String) {
        val doc = document
        if (doc == null || query.isBlank()) {
            state = state.copy(searchResults = emptyList(), searchHits = emptyList(), searchCurrent = -1, searchQuery = query)
            return
        }
        viewModelScope.launch {
            state = state.copy(busy = appContext?.getString(R.string.searching_busy))
            val hits = try {
                // The document is read while the lock is held, so no edit runs underneath.
                docMutex.withLock { withContext(Dispatchers.IO) { TextSearch.find(doc, query) } }
            } catch (t: Throwable) {
                Log.w(TAG, "search failed", t)
                emptyList()
            }
            // Start at the first hit on the current page or later, wrapping to the first one.
            val first = hits.indexOfFirst { it.page >= state.pageIndex }.takeIf { it >= 0 } ?: 0
            state = state.copy(
                busy = null,
                searchHits = hits,
                searchResults = hits.map { it.page }.distinct(),
                searchCurrent = if (hits.isEmpty()) -1 else first,
                searchQuery = query,
            )
            hits.getOrNull(first)?.let { showPage(it.page) }
        }
    }

    // Steps to the next / previous occurrence (wrapping) and turns to its page.
    fun stepSearch(forward: Boolean) {
        val hits = state.searchHits
        if (hits.isEmpty()) return
        val n = hits.size
        val next = if (state.searchCurrent < 0) 0
        else if (forward) (state.searchCurrent + 1) % n else (state.searchCurrent - 1 + n) % n
        state = state.copy(searchCurrent = next)
        showPage(hits[next].page)
    }

    fun clearSearch() {
        state = state.copy(searchResults = emptyList(), searchHits = emptyList(), searchCurrent = -1, searchQuery = "")
    }

    /** Saves the current (possibly edited) document to a private cache file for sharing/printing. */
    fun exportSnapshot(context: Context, onReady: (File) -> Unit, onError: () -> Unit) {
        val doc = document ?: return
        viewModelScope.launch {
            exclusive {
                state = state.copy(busy = context.getString(R.string.preparing_file))
                try {
                    val file = withContext(Dispatchers.IO) {
                        val dir = File(context.cacheDir, "share").apply { mkdirs() }
                        val safeName = state.fileName.ifBlank { "document.pdf" }
                            .let { if (it.endsWith(".pdf", ignoreCase = true)) it else "$it.pdf" }
                        val out = File(dir, safeName)
                        out.outputStream().use { doc.save(it) }
                        out
                    }
                    onReady(file)
                } catch (t: Throwable) {
                    Log.e(TAG, "export failed", t)
                    onError()
                } finally {
                    state = state.copy(busy = null)
                }
            }
        }
    }

    fun showPage(index: Int) {
        val doc = document ?: return
        if (index < 0 || index >= doc.numberOfPages || index == state.pageIndex) return
        viewModelScope.launch {
            exclusive {
                state = state.copy(quietBusy = AppStrings.get(R.string.err_loading_page))
                renderPage(index)
                state = state.copy(quietBusy = null, pageIndex = index)
            }
        }
    }

    fun select(id: Int?, reveal: Boolean = false) {
        state = state.copy(
            selectedId = id,
            revealTick = if (reveal) state.revealTick + 1 else state.revealTick,
        )
    }

    fun copySelectedText(context: Context) {
        val node = findNode(parsed?.root ?: return, state.selectedId) ?: return
        val text = node.text ?: return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("PDF text", text))
        Toast.makeText(context, context.getString(R.string.copied_text), Toast.LENGTH_SHORT).show()
    }

    fun toggleExpand(id: Int) {
        val e = state.expanded
        state = state.copy(expanded = if (id in e) e - id else e + id)
    }

    fun toggleRaw() {
        state = state.copy(showRaw = !state.showRaw)
    }

    fun deleteSelected() {
        val doc = document ?: return
        val selected = findNode(parsed?.root ?: return, state.selectedId) ?: return
        val pageIndex = state.pageIndex
        viewModelScope.launch {
            exclusive {
                // Flushing ink re-parses the page, so look the node up again in the fresh
                // tree and bail out if it is no longer the element the user picked.
                val parsedPage = parsed ?: return@exclusive
                val node = rebind(parsedPage, selected) ?: return@exclusive
                // A baked ink stroke is deleted together with its q ... Q shell.
                val parent = findParent(parsedPage.root, node.id)
                val range = if (parent != null && InkBaker.isInkGroup(parsedPage.tokens, parent)) parent else node
                state = state.copy(quietBusy = AppStrings.get(R.string.err_deleting))
                withContext(Dispatchers.IO) {
                    recordUndo(doc, pageIndex)
                    ElementEditor.deleteRange(
                        doc, doc.getPage(pageIndex), parsedPage.tokens,
                        range.startIndex, range.endIndex,
                    )
                }
                resyncCacheAndReopen()
                renderPage(pageIndex)
                state = state.copy(quietBusy = null, dirty = true, canUndo = true, canRedo = false)
            }
        }
    }

    // The same element in a freshly parsed page, or null when it has changed.
    private fun rebind(page: ParsedPage, old: DrawNode): DrawNode? =
        findNode(page.root, old.id)?.takeIf { it.kind == old.kind && it.raw == old.raw }

    fun beginEdit(id: Int) {
        state = state.copy(selectedId = id, editingId = id)
    }

    fun cancelEdit() {
        state = state.copy(editingId = null)
    }

    fun editTarget(): EditTarget? {
        val parsedPage = parsed ?: return null
        val node = findNode(parsedPage.root, state.editingId ?: return null) ?: return null
        val caps = ElementEditor.capabilities(parsedPage.tokens, node)
        val b = node.bounds
        return EditTarget(
            node = node,
            caps = caps,
            x = b?.minX ?: 0f,
            y = b?.minY ?: 0f,
            w = b?.width ?: 0f,
            h = b?.height ?: 0f,
            fillArgb = if (caps.canFill) state.swatchColors[node.id] ?: node.colorArgb else null,
            strokeArgb = if (caps.canStroke) node.colorArgb else null,
            text = if (caps.canText) node.text else null,
            colorSpace = node.colorSpace,
            fontOptions = if (caps.canText) fontCatalog?.options() ?: emptyList() else emptyList(),
        )
    }

    fun applyEdit(context: Context, request: EditRequest) {
        val node = findNode(parsed?.root ?: return, state.editingId) ?: return
        applyEditInternal(context, node, request, keepSelection = true)
    }

    // Inline canvas editing: retype one text run in place. Always routes through
    // the auto fallback so the new characters are guaranteed to encode, matching
    // the edit sheet's default.
    fun applyInlineText(context: Context, id: Int, newText: String) {
        val node = findNode(parsed?.root ?: return, id) ?: return
        if (node.kind != NodeKind.TEXT) return
        if (newText == (node.text ?: "")) return
        applyEditInternal(
            context, node, EditRequest(newText = newText, fontEntryId = AUTO_FONT_ID),
        )
    }

    // The fallback face the inline editor renders while typing, matching what
    // applyInlineText embeds (the auto match for the run's own font).
    fun inlineFontFace(id: Int): FontCatalog.FaceSource? {
        val node = findNode(parsed?.root ?: return null, id) ?: return null
        return fontCatalog?.autoMatchFace(node.font)
    }

    // For the debug overlay: which matcher step picked the run's substitute.
    fun fontDecisionFor(id: Int): FontCatalog.MatchExplain? {
        val node = findNode(parsed?.root ?: return null, id) ?: return null
        if (node.kind != NodeKind.TEXT) return null
        return fontCatalog?.explainMatch(node.font)
    }

    // Width scale the inline editor applies so its preview size tracks what the
    // commit embeds (both use the auto match for the run's own font).
    fun inlineFontScale(id: Int): Float {
        val node = findNode(parsed?.root ?: return 1f, id) ?: return 1f
        val cat = fontCatalog ?: return 1f
        val matchId = cat.autoMatchId(node.font) ?: return 1f
        return cat.widthScale(node.font, matchId)
    }

    private fun applyEditInternal(
        context: Context,
        picked: DrawNode,
        request: EditRequest,
        keepSelection: Boolean = false,
    ) {
        val doc = document ?: return
        val pageIndex = state.pageIndex
        viewModelScope.launch {
            exclusive {
                val parsedPage = parsed ?: return@exclusive
                val node = rebind(parsedPage, picked) ?: return@exclusive
                // editElement is cheap and may reject; do it first so a failed edit
                // keeps the sheet open with the user's input. Only the slow resync +
                // render is overlaid, and the sheet closes the instant it starts.
                val result = withContext(Dispatchers.IO) {
                    val page = doc.getPage(pageIndex)
                    val before = ElementEditor.snapshot(page) ?: ByteArray(0)
                    val sub = resolveSubstitute(doc, node, request)
                    val r = ElementEditor.editElement(
                        doc, page, parsedPage.tokens, geometryTarget(parsedPage, node, request), request,
                        sub?.font, sub?.scale ?: 1f,
                    )
                    if (r is EditResult.Applied) {
                        pushUndo(pageIndex, before)
                        if (sub != null) needsFullSave = true
                    }
                    r
                }
                when (result) {
                    is EditResult.Applied -> {
                        state = state.copy(editingId = null, quietBusy = context.getString(R.string.applying_edits))
                        resyncCacheAndReopen()
                        renderPage(pageIndex)
                        state = state.copy(
                            quietBusy = null, dirty = true, canUndo = true, canRedo = false,
                            selectedId = if (keepSelection) sameElementAfterEdit(node) else null,
                        )
                    }
                    is EditResult.TextEncodeFailed -> {
                        val chars = result.chars
                        val msg = if (chars.isNullOrBlank()) {
                            context.getString(R.string.this_font_cannot_encode_that)
                        } else {
                            context.getString(R.string.this_font_lacks, chars)
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                    EditResult.Degenerate ->
                        Toast.makeText(context, context.getString(R.string.cannot_transform_this_element), Toast.LENGTH_SHORT).show()
                    EditResult.NoChange -> state = state.copy(editingId = null)
                }
            }
        }
    }

    // Strokes and images drawn with the pens sit in their own q ... Q group. Moving or
    // resizing has to wrap that whole group: a cm wrapped around just the drawing object
    // would leave a group that no longer holds exactly one object, and it would stop being
    // recognised as ink (tap priority, eraser, deleting its shell). Colour and text edits
    // still target the object itself.
    private fun geometryTarget(page: ParsedPage, node: DrawNode, request: EditRequest): DrawNode {
        val geometryOnly = request.newText == null && request.fillArgb == null && request.strokeArgb == null
        return if (geometryOnly) wrapTarget(page, node) else node
    }

    private fun wrapTarget(page: ParsedPage, node: DrawNode): DrawNode {
        val group = findParent(page.root, node.id) ?: return node
        val ctm = group.ctm
        if (ctm == null || !InkBaker.isInkGroup(page.tokens, group)) return node
        // A stand-in that spans the whole group; only its token range and CTM are used.
        return DrawNode(
            id = node.id, kind = NodeKind.PATH, label = node.label, detail = node.detail,
            startIndex = group.startIndex, endIndex = group.endIndex, bounds = node.bounds,
            colorArgb = null, raw = node.raw, children = emptyList(), ctm = ctm,
        )
    }

    private class Substitute(val font: PDFont, val scale: Float)

    // Prefer-confident policy: on a text edit with no explicit pick, swap to a
    // precisely identified metric-compatible font even when the original could
    // encode, so missing glyphs and unreliable embedded widths stop biting.
    private fun resolveSubstitute(doc: PDDocument, node: DrawNode, request: EditRequest): Substitute? {
        val cat = fontCatalog ?: return null
        val id = request.fontEntryId
        val realId = when {
            id == AUTO_FONT_ID -> cat.autoMatchId(node.font)
            id != null -> id
            request.newText != null -> cat.confidentMatchId(node.font)
            else -> null
        } ?: return null
        val font = cat.resolve(doc, realId) ?: return null
        return Substitute(font, cat.widthScale(node.font, realId))
    }

    fun importFont(context: Context, uri: Uri) {
        val cat = fontCatalog
        if (cat == null) {
            Toast.makeText(context, context.getString(R.string.open_a_document_first), Toast.LENGTH_SHORT).show()
            return
        }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { cat.importFont(uri) }
            if (ok) {
                state = state.copy(fontCatalogTick = state.fontCatalogTick + 1)
                Toast.makeText(context, context.getString(R.string.font_added), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, context.getString(R.string.could_not_import_that_font), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun undo() {
        // A stroke that has not been baked yet is simply dropped.
        if (pendingInk.isNotEmpty() && !inkFlushing) {
            val last = pendingInk.last()
            // all lines of one highlight go together
            if (last.batch != 0) pendingInk.removeAll { it.batch == last.batch }
            else pendingInk.removeAt(pendingInk.lastIndex)
            state = state.copy(canUndo = undoStack.isNotEmpty() || pendingInk.isNotEmpty())
            return
        }
        stepHistory(undoStack, redoStack)
    }

    fun redo() = stepHistory(redoStack, undoStack)

    private fun stepHistory(from: ArrayDeque<EditSnapshot>, to: ArrayDeque<EditSnapshot>) {
        val doc = document ?: return
        if (from.isEmpty() && pendingInk.isEmpty()) return
        viewModelScope.launch {
            exclusive {
                if (from.isEmpty()) return@exclusive
                state = state.copy(quietBusy = AppStrings.get(R.string.err_working))
                val entry = from.removeLast()
                historyBytes -= entry.content.size
                val pageIndex = entry.pageIndex
                withContext(Dispatchers.IO) {
                    val page = doc.getPage(pageIndex)
                    val current = ElementEditor.snapshot(page) ?: ByteArray(0)
                    val currentAnnots = if (entry.annots != null) NoteEditor.snapshot(page) else null
                    val currentRes = if (entry.resources != null) page.resources?.cosObject else null
                    // The form field tree goes back too; what it replaced is the redo state.
                    val counterForm = entry.form?.apply()
                    if (entry.form != null) needsFullSave = true
                    to.addLast(EditSnapshot(pageIndex, current, currentAnnots, currentRes, counterForm))
                    historyBytes += current.size
                    if (entry.resources != null) {
                        page.resources = com.tom_roush.pdfbox.pdmodel.PDResources(entry.resources)
                        needsFullSave = true
                    }
                    ElementEditor.restore(doc, page, entry.content)
                    if (entry.annots != null) {
                        NoteEditor.restore(page, entry.annots)
                        needsFullSave = true
                    }
                }
                resyncCacheAndReopen()
                renderPage(pageIndex)
                state = state.copy(
                    quietBusy = null,
                    pageIndex = pageIndex,
                    dirty = true,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty(),
                )
            }
        }
    }

    private fun recordUndo(doc: PDDocument, pageIndex: Int) {
        pushUndo(pageIndex, ElementEditor.snapshot(doc.getPage(pageIndex)) ?: ByteArray(0))
    }

    // Capped both ways so history never grows without bound. annots is only set by
    // note edits: the page's annotation list as it was before the change.
    private fun pushUndo(
        pageIndex: Int,
        content: ByteArray,
        annots: List<PDAnnotation>? = null,
        resources: com.tom_roush.pdfbox.cos.COSDictionary? = null,
        form: FormTreeState? = null,
    ) {
        undoStack.addLast(EditSnapshot(pageIndex, content, annots, resources, form))
        historyBytes += content.size
        for (e in redoStack) historyBytes -= e.content.size
        redoStack.clear()
        while (undoStack.size > MAX_HISTORY || historyBytes > MAX_HISTORY_BYTES) {
            if (undoStack.size <= 1) break
            historyBytes -= undoStack.removeFirst().content.size
        }
    }

    private fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
        historyBytes = 0
    }

    fun saveCopy(context: Context, uri: Uri) {
        val doc = document ?: return
        viewModelScope.launch {
            // exclusive() bakes any pending ink first, so it is part of the saved file.
            exclusive {
                state = state.copy(busy = context.getString(R.string.saving))
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { doc.save(it) }
                    }
                    state = state.copy(dirty = false)
                    Toast.makeText(context, context.getString(R.string.saved_a_copy), Toast.LENGTH_SHORT).show()
                } catch (t: Throwable) {
                    Log.e(TAG, "save failed", t)
                    Toast.makeText(context, context.getString(R.string.failed_to_save), Toast.LENGTH_LONG).show()
                } finally {
                    state = state.copy(busy = null)
                }
            }
        }
    }

    fun closeDocument() {
        inkFlushJob?.cancel()
        pendingInk.clear()
        sanitizeReport = null
        textDraft = null
        formFieldsOpen = false
        formFieldFocus = null
        viewModelScope.launch {
            docMutex.withLock {
                closeRenderer()
                document?.close()
                document = null
                parsed = null
                clearHistory()
                runCatching { cacheFile?.delete() }
                cacheFile = null
                fontCatalog = null
                needsFullSave = false
                state = PdfUiState()
            }
        }
    }

    // After an edit re-parses the page, the element the user was working on: the leaf
    // with the same source that sits closest to where it used to be.
    private fun sameElementAfterEdit(old: DrawNode): Int? =
        parsed?.leaves
            ?.filter { it.kind == old.kind && it.raw == old.raw }
            ?.minByOrNull { kotlin.math.abs(it.startIndex - old.startIndex) }
            ?.id

    // Drags the selected element by (dx, dy) PDF points.
    fun moveSelected(dxPdf: Float, dyPdf: Float) {
        val ctx = appContext ?: return
        val page = parsed ?: return
        val node = findNode(page.root, state.selectedId) ?: return
        val group = findParent(page.root, node.id)
        if (group != null && InkBaker.isInkGroup(page.tokens, group)) {
            val spec = TextBoxBaker.readSpec(page.tokens, group)
            if (spec != null) {
                moveTextBox(spec.id, dxPdf, dyPdf)
                return
            }
        }
        applyEditInternal(ctx, node, EditRequest(dx = dxPdf, dy = dyPdf), keepSelection = true)
    }

    // Resize / rotate from the on-canvas handles. `from` and `to` are the element's frame
    // before and after the gesture, in PDF user space.
    fun transformSelected(from: OBox, to: OBox) {
        val ctx = appContext ?: return
        val page = parsed ?: return
        val node = findNode(page.root, state.selectedId) ?: return
        val group = findParent(page.root, node.id)
        if (group != null && InkBaker.isInkGroup(page.tokens, group)) {
            val spec = TextBoxBaker.readSpec(page.tokens, group)
            if (spec != null) {
                // A text box is laid out again to its new width rather than stretched.
                resizeTextBox(spec.id, to.o.x, to.o.y, to.width)
                return
            }
        }
        val t = FrameOps.transformBetween(from, to) ?: return
        applyEditInternal(ctx, node, EditRequest(transform = t), keepSelection = true)
    }

    // Copies the selected element, shifted by (dx, dy) PDF points, and selects the copy.
    fun duplicateSelected(dxPdf: Float, dyPdf: Float) {
        val doc = document ?: return
        val ctx = appContext ?: return
        val picked = findNode(parsed?.root ?: return, state.selectedId) ?: return
        val pageIndex = state.pageIndex
        viewModelScope.launch {
            exclusive {
                val parsedPage = parsed ?: return@exclusive
                val node = rebind(parsedPage, picked) ?: return@exclusive
                val group = findParent(parsedPage.root, node.id)
                val boxSpec = if (group != null && InkBaker.isInkGroup(parsedPage.tokens, group)) {
                    TextBoxBaker.readSpec(parsedPage.tokens, group)
                } else {
                    null
                }
                val target = wrapTarget(parsedPage, node)
                val duplicable = boxSpec != null || ElementEditor.capabilities(parsedPage.tokens, node).canGeom
                if (!duplicable) {
                    Toast.makeText(ctx, R.string.element_editor_cannot_duplicate, Toast.LENGTH_SHORT).show()
                    return@exclusive
                }
                state = state.copy(quietBusy = ctx.getString(R.string.element_editor_duplicating))
                var ok = false
                withContext(Dispatchers.IO) {
                    try {
                        val page = doc.getPage(pageIndex)
                        val before = ElementEditor.snapshot(page) ?: ByteArray(0)
                        if (boxSpec != null) {
                            val font = fontFor(doc, boxSpec.family, boxSpec.bold, boxSpec.italic, boxSpec.fontKey)
                            val copy = boxSpec.duplicated(UUID.randomUUID().toString(), dxPdf, dyPdf)
                            val baked = TextBoxBaker.append(page, parsedPage.tokens, copy, font)
                            ElementEditor.rewriteContent(doc, page, baked.tokens)
                            needsFullSave = true
                            ok = true
                        } else {
                            ok = ElementEditor.duplicate(doc, page, parsedPage.tokens, target, dxPdf, dyPdf) is EditResult.Applied
                        }
                        if (ok) pushUndo(pageIndex, before)
                    } catch (t: Throwable) {
                        Log.w(TAG, "duplicate failed", t)
                    }
                }
                if (!ok) {
                    state = state.copy(quietBusy = null)
                    Toast.makeText(ctx, R.string.element_editor_cannot_duplicate, Toast.LENGTH_SHORT).show()
                    return@exclusive
                }
                resyncCacheAndReopen()
                renderPage(pageIndex)
                // the copy is the later of the identical elements (a text box is appended last)
                val copyId = if (boxSpec != null) {
                    parsed?.leaves?.lastOrNull()?.id
                } else {
                    parsed?.leaves
                        ?.filter { it.kind == node.kind && it.raw == node.raw && it.startIndex > node.startIndex }
                        ?.minByOrNull { it.startIndex }?.id
                }
                state = state.copy(
                    quietBusy = null, dirty = true, canUndo = true, canRedo = false, selectedId = copyId,
                )
            }
        }
    }

    // ---- Ribbon: Element tab and stamps ---------------------------------------

    // What the edit form could change on the selected element (null when nothing is
    // selected). The ribbon uses it to enable only the commands that make sense.
    fun selectedCaps(): EditCaps? {
        val page = parsed ?: return null
        val node = findNode(page.root, state.selectedId) ?: return null
        return ElementEditor.capabilities(page.tokens, node)
    }

    // Recolours the selected element without opening the edit sheet.
    fun recolorSelected(context: Context, fillArgb: Int? = null, strokeArgb: Int? = null) {
        if (fillArgb == null && strokeArgb == null) return
        val node = findNode(parsed?.root ?: return, state.selectedId) ?: return
        applyEditInternal(
            context, node, EditRequest(fillArgb = fillArgb, strokeArgb = strokeArgb), keepSelection = true,
        )
    }

    // Turns the selected element a quarter turn about its centre, through the same
    // transform path as the on-canvas rotate knob. Text boxes are laid out again to a
    // width rather than transformed, so they cannot be turned.
    fun rotateSelected(clockwise: Boolean) {
        val ctx = appContext ?: return
        val page = parsed ?: return
        val node = findNode(page.root, state.selectedId) ?: return
        val group = findParent(page.root, node.id)
        if (group != null && InkBaker.isInkGroup(page.tokens, group) &&
            TextBoxBaker.readSpec(page.tokens, group) != null
        ) {
            Toast.makeText(ctx, R.string.element_editor_cannot_rotate, Toast.LENGTH_SHORT).show()
            return
        }
        val from = node.frame ?: node.bounds?.let { OBox.ofBounds(it) } ?: return
        fun turn(v: Vec) = if (clockwise) Vec(v.y, -v.x) else Vec(-v.y, v.x)
        val e1 = turn(from.e1)
        val e2 = turn(from.e2)
        val c = from.center
        val to = OBox(c - e1 * 0.5f - e2 * 0.5f, e1, e2)
        transformSelected(from, to)
    }

    // Moves the selected element flush with a page edge or onto a page axis. Measured on
    // the page as displayed (bitmap pixels), so it also holds on rotated pages.
    fun alignSelected(align: ElementAlign) {
        val t = state.pageTransform ?: return
        val node = findNode(parsed?.root ?: return, state.selectedId) ?: return
        val bounds = node.bounds ?: return
        val aspect = state.pageAspects.getOrNull(state.pageIndex) ?: return
        val pageW = aspect.widthPt * t.pxPerPt
        val pageH = aspect.heightPt * t.pxPerPt
        val r = t.toRect(bounds)
        var dx = 0f
        var dy = 0f
        when (align) {
            ElementAlign.LEFT -> dx = -r.left
            ElementAlign.CENTER -> dx = pageW / 2f - r.center.x
            ElementAlign.RIGHT -> dx = pageW - r.right
            ElementAlign.TOP -> dy = -r.top
            ElementAlign.MIDDLE -> dy = pageH / 2f - r.center.y
            ElementAlign.BOTTOM -> dy = pageH - r.bottom
        }
        if (kotlin.math.abs(dx) < 0.01f && kotlin.math.abs(dy) < 0.01f) return
        val a = t.toPdf(0f, 0f)
        val b = t.toPdf(dx, dy)
        moveSelected(b.x - a.x, b.y - a.y)
    }

    // The point stamps land on: the middle of what is on screen, else of the page.
    private fun stampCenter(): Pair<Float, Float>? {
        viewHint?.let { return it.cx to it.cy }
        val doc = document ?: return null
        val crop = doc.getPage(state.pageIndex).cropBox
        return (crop.lowerLeftX + crop.upperRightX) / 2f to (crop.lowerLeftY + crop.upperRightY) / 2f
    }

    // A one-line bold text box ("APPROVED", today's date...) dropped in the middle of the
    // view. It goes through the normal text-box bake, so it stays editable and undoable,
    // and it does not touch the "last used" formatting of the next box the user types.
    fun insertStamp(text: String, argb: Int, sizePt: Float = STAMP_TEXT_PT) {
        if (document == null || text.isBlank() || textDraft != null) return
        val (cx, cy) = stampCenter() ?: return
        val estimatedWidth = text.length * sizePt * 0.62f
        textDraft = TextDraft(
            id = UUID.randomUUID().toString(), editing = false,
            x = cx - estimatedWidth / 2f, topY = cy + sizePt / 2f, widthPt = 0f, text = text,
            family = TextFamily.SANS, bold = true, italic = false, sizePt = sizePt,
            argb = argb, align = 0,
        )
        commitTextDraft()
    }

    fun insertDateStamp() {
        val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date())
        insertStamp(date, STAMP_DATE_ARGB, STAMP_DATE_PT)
    }

    // A tick or a cross drawn as ink strokes (no font needed, so no missing glyphs). They
    // wait in pendingInk like any pen stroke, so undo drops them until they are baked.
    fun insertSymbolStamp(check: Boolean) {
        if (document == null) return
        val (cx, cy) = stampCenter() ?: return
        val s = STAMP_SYMBOL_PT
        val lines: List<FloatArray> = if (check) {
            listOf(floatArrayOf(cx - 0.5f * s, cy, cx - 0.15f * s, cy - 0.4f * s, cx + 0.55f * s, cy + 0.5f * s))
        } else {
            listOf(
                floatArrayOf(cx - 0.45f * s, cy + 0.45f * s, cx + 0.45f * s, cy - 0.45f * s),
                floatArrayOf(cx - 0.45f * s, cy - 0.45f * s, cx + 0.45f * s, cy + 0.45f * s),
            )
        }
        val batch = if (lines.size > 1) nextInkBatch++ else 0
        for (points in lines) {
            pendingInk.add(
                InkStroke(
                    pageIndex = state.pageIndex,
                    highlighter = false,
                    argb = if (check) STAMP_CHECK_ARGB else STAMP_CROSS_ARGB,
                    widthPt = STAMP_SYMBOL_STROKE_PT,
                    points = points,
                    batch = batch,
                ),
            )
        }
        state = state.copy(dirty = true, canUndo = true)
        scheduleInkFlush()
    }

    // Stamps the same line of text on every page (watermark, page numbers, header, footer).
    // Each page gets its own undo step, so undo walks back one page at a time; the history
    // keeps the newest steps only, which is why very long documents cannot be undone whole.
    fun applyPageMark(mark: PageMark) {
        val doc = document ?: return
        if (mark.text.isBlank()) return
        viewModelScope.launch {
            exclusive {
                val ctx = appContext
                state = state.copy(busy = ctx?.getString(R.string.adding_busy))
                var done = 0
                var failure: String? = null
                try {
                    withContext(NonCancellable) {
                        withContext(Dispatchers.IO) {
                            try {
                                val total = doc.numberOfPages
                                val date = java.text.DateFormat
                                    .getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date())
                                val font = fontFor(doc, TextFamily.SANS, mark.bold, false)
                                for (i in 0 until total) {
                                    val page = doc.getPage(i)
                                    val spec = PageMarks.specFor(page, font, mark, i + 1, total, date)
                                    val before = ElementEditor.snapshot(page) ?: ByteArray(0)
                                    val baked = TextBoxBaker.append(page, ContentStreamEngine.readTokens(page), spec, font)
                                    ElementEditor.rewriteContent(doc, page, baked.tokens)
                                    pushUndo(i, before)
                                    done++
                                }
                            } catch (t: Throwable) {
                                Log.w(TAG, "page mark failed", t)
                                failure = (t.message ?: t.javaClass.simpleName).take(120)
                            }
                            if (done > 0) needsFullSave = true
                        }
                    }
                    if (done > 0) {
                        resyncCacheAndReopen()
                        renderPage(state.pageIndex)
                    }
                } finally {
                    state = state.copy(
                        busy = null,
                        dirty = state.dirty || done > 0,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                    )
                }
                if (ctx != null) {
                    val msg = failure?.let { ctx.getString(R.string.ribbon_page_failed, it) }
                        ?: ctx.getString(R.string.ribbon_page_done, done)
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---- Redaction ---------------------------------------------------------------

    fun addRedactMark(box: Bounds) {
        if (box.width < 2f || box.height < 2f) return
        redactMarks.add(RedactMark(state.pageIndex, box))
    }

    fun removeLastRedactMark() {
        if (redactMarks.isNotEmpty()) redactMarks.removeAt(redactMarks.lastIndex)
    }

    fun clearRedactMarks() = redactMarks.clear()

    // Every search hit becomes a mark (a point of padding around each), so a name or a number
    // can be blacked out wherever it occurs.
    fun markSearchHits() {
        val pad = 1.5f
        for (hit in state.searchHits) {
            for (r in hit.rects) {
                redactMarks.add(RedactMark(hit.page, Bounds(r.minX - pad, r.minY - pad, r.maxX + pad, r.maxY + pad)))
            }
        }
        selectInkTool(InkTool.REDACT)
    }

    // Removes what is under the marks from the file and draws black boxes there. One undo
    // step per page; the removed data is gone from the saved file (a full rewrite is forced).
    fun applyRedactions() {
        val doc = document ?: return
        if (redactMarks.isEmpty()) return
        val marks = redactMarks.toList()
        viewModelScope.launch {
            exclusive {
                val ctx = appContext
                state = state.copy(busy = ctx?.getString(R.string.redacting_busy))
                var pages = 0
                var glyphs = 0
                var flattened = 0
                var failure: String? = null
                try {
                    withContext(NonCancellable) {
                        withContext(Dispatchers.IO) {
                            try {
                                for ((pageIndex, list) in marks.groupBy { it.page }) {
                                    val page = doc.getPage(pageIndex)
                                    val before = ElementEditor.snapshot(page) ?: ByteArray(0)
                                    val annots = NoteEditor.snapshot(page)
                                    val res = page.resources?.cosObject
                                    val r = Redactor.redact(doc, page, list.map { it.box })
                                    pushUndo(pageIndex, before, annots, res)
                                    pages++
                                    glyphs += r.glyphsRemoved
                                    if (r.flattened) flattened++
                                }
                            } catch (t: Throwable) {
                                Log.w(TAG, "redaction failed", t)
                                failure = (t.message ?: t.javaClass.simpleName).take(120)
                            }
                            // forces a full rewrite so the removed objects do not stay in the file
                            if (pages > 0) needsFullSave = true
                        }
                    }
                    if (pages > 0) {
                        redactMarks.clear()
                        resyncCacheAndReopen()
                        renderPage(state.pageIndex)
                    }
                } finally {
                    state = state.copy(
                        busy = null,
                        dirty = state.dirty || pages > 0,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                    )
                }
                if (ctx != null) {
                    val msg = failure?.let { ctx.getString(R.string.redact_failed, it) }
                        ?: ctx.getString(R.string.redact_done, pages, glyphs, flattened)
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---- Clean before sharing ------------------------------------------------------

    // Looks at the open document (after baking pending ink) and shows what it carries besides
    // the pages: metadata, attachments, bookmarks, hidden layers, annotations, scripts.
    fun scanForSanitize() {
        val doc = document ?: return
        viewModelScope.launch {
            exclusive {
                val ctx = appContext
                state = state.copy(busy = ctx?.getString(R.string.sanitize_scanning))
                try {
                    val result = withContext(Dispatchers.IO) { runCatching { PdfSanitizer.scan(doc) } }
                    result.onSuccess { sanitizeReport = it }
                    result.onFailure { t ->
                        Log.w(TAG, "sanitize scan failed", t)
                        if (ctx != null) {
                            val why = (t.message ?: t.javaClass.simpleName).take(120)
                            Toast.makeText(ctx, ctx.getString(R.string.sanitize_failed, why), Toast.LENGTH_LONG).show()
                        }
                    }
                } finally {
                    state = state.copy(busy = null)
                }
            }
        }
    }

    fun dismissSanitize() {
        sanitizeReport = null
    }

    // Removes the chosen categories from the document in memory. The change is document-wide,
    // which the per-page undo snapshots cannot reverse, so the history is cleared; the file on
    // disk stays as it was until the person saves. A full rewrite is forced, so removed objects
    // do not stay in the saved file.
    fun applySanitize(categories: Set<SanitizeCategory>) {
        val doc = document ?: return
        sanitizeReport = null
        if (categories.isEmpty()) return
        viewModelScope.launch {
            exclusive {
                val ctx = appContext
                state = state.copy(busy = ctx?.getString(R.string.sanitize_working))
                var removed: SanitizeReport? = null
                var failure: String? = null
                try {
                    withContext(NonCancellable) {
                        withContext(Dispatchers.IO) {
                            try {
                                removed = PdfSanitizer.clean(doc, categories)
                            } catch (t: Throwable) {
                                Log.w(TAG, "sanitize failed", t)
                                failure = (t.message ?: t.javaClass.simpleName).take(120)
                            }
                            // even a failed run may have changed something already
                            needsFullSave = true
                        }
                    }
                    clearHistory()
                    previewCache.clear()
                    resyncCacheAndReopen()
                    renderPage(state.pageIndex)
                } finally {
                    state = state.copy(busy = null, dirty = true, canUndo = false, canRedo = false)
                }
                if (ctx != null) {
                    val msg = failure?.let { ctx.getString(R.string.sanitize_failed, it) }
                        ?: ctx.getString(R.string.sanitize_done, removed?.total ?: 0)
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---- Highlighter / marker -------------------------------------------------

    fun selectInkTool(tool: InkTool) {
        inkTool = tool
    }

    fun changeInkColor(argb: Int) {
        inkColor = argb
    }

    // Width / size of the tool that is currently active, in PDF points.
    fun currentInkWidth(): Float = when (inkTool) {
        InkTool.HIGHLIGHTER -> highlighterWidthPt
        InkTool.ERASER -> eraserWidthPt
        else -> markerWidthPt
    }

    fun changeInkWidth(pt: Float) {
        when (inkTool) {
            InkTool.HIGHLIGHTER -> highlighterWidthPt = pt
            InkTool.ERASER -> eraserWidthPt = pt
            InkTool.SELECT, InkTool.NOTE, InkTool.TEXT, InkTool.UNDERLINE, InkTool.STRIKE -> Unit
            else -> markerWidthPt = pt
        }
    }

    // points: interleaved x,y in PDF user space. widthPt overrides the tool's width
    // (underlines size themselves to the text they sit on).
    fun addInkStroke(points: FloatArray, widthPt: Float? = null) =
        addInkStrokes(listOf(points to widthPt))

    // Strokes that belong together (one highlight laid over several lines of text): they
    // are baked together and undone with a single step.
    fun addInkStrokes(strokes: List<Pair<FloatArray, Float?>>) {
        val tool = inkTool
        if (!tool.drags || tool == InkTool.ERASER || document == null) return
        val valid = strokes.filter { it.first.size >= 4 }
        if (valid.isEmpty()) return
        val highlighter = tool == InkTool.HIGHLIGHTER
        val batch = if (valid.size > 1) nextInkBatch++ else 0
        for ((points, widthPt) in valid) {
            pendingInk.add(
                InkStroke(
                    pageIndex = state.pageIndex,
                    highlighter = highlighter,
                    argb = inkColor,
                    widthPt = widthPt ?: if (highlighter) highlighterWidthPt else markerWidthPt,
                    points = points,
                    batch = batch,
                ),
            )
        }
        state = state.copy(dirty = true, canUndo = true)
        scheduleInkFlush()
    }

    // Waits for the user to pause before touching the document, so a run of quick
    // strokes costs one re-render instead of one per stroke.
    private fun scheduleInkFlush() {
        inkFlushJob?.cancel()
        inkFlushJob = viewModelScope.launch {
            delay(INK_IDLE_MS)
            docMutex.withLock { flushInkLocked() }
        }
    }

    // Runs `block` with the document to itself, after baking any pending ink.
    private suspend fun exclusive(block: suspend () -> Unit) {
        docMutex.withLock {
            commitDraftLocked()
            flushInkLocked()
            block()
        }
    }

    // Caller holds docMutex. Each stroke becomes its own undo step; the page is
    // resynced and re-rendered once for the whole batch. Not cancellable half way:
    // a torn content stream is far worse than a slightly late cancel.
    private suspend fun flushInkLocked(): Boolean {
        if (pendingInk.isEmpty()) return false
        val doc = document
        if (doc == null) {
            pendingInk.clear()
            return false
        }
        return withContext(NonCancellable) {
            val batch = pendingInk.toList()
            inkFlushing = true
            try {
                val touched = HashSet<Int>()
                withContext(Dispatchers.IO) {
                    var previousBatch = 0
                    for (stroke in batch) {
                        if (stroke.pageIndex < 0 || stroke.pageIndex >= doc.numberOfPages) continue
                        val page = doc.getPage(stroke.pageIndex)
                        // later strokes of the same highlight share the first one's undo step
                        val continuing = stroke.batch != 0 && stroke.batch == previousBatch
                        val before = if (continuing) null else ElementEditor.snapshot(page) ?: ByteArray(0)
                        val baked = InkBaker.append(page, ContentStreamEngine.readTokens(page), stroke)
                        ElementEditor.rewriteContent(doc, page, baked.tokens)
                        if (before != null) pushUndo(stroke.pageIndex, before)
                        previousBatch = stroke.batch
                        // A new /ExtGState resource is not reachable from an incremental
                        // save (same limitation as embedded fonts), so save in full from now on.
                        if (baked.resourcesChanged) needsFullSave = true
                        touched.add(stroke.pageIndex)
                    }
                }
                resyncCacheAndReopen()
                if (state.pageIndex in touched) renderPage(state.pageIndex)
                state = state.copy(dirty = true, canUndo = true, canRedo = false)
                true
            } catch (t: Throwable) {
                Log.e(TAG, "ink flush failed", t)
                appContext?.let { Toast.makeText(it, AppStrings.get(R.string.err_could_not_apply_drawing), Toast.LENGTH_SHORT).show() }
                false
            } finally {
                // Dropped in the same main-thread step that publishes the re-rendered
                // bitmap, so the overlay and the baked stroke are never on screen twice.
                pendingInk.removeAll(batch)
                inkFlushing = false
            }
        }
    }

    private suspend fun renderPage(index: Int) {
        val doc = document ?: return
        // Whatever the page looked like a moment ago, this is a fresh render (a navigation
        // or, more often now, the result of an edit): the cached preview thumbnail for it
        // is stale the instant this starts.
        previewCache.remove(index)
        try {
            val result = withContext(Dispatchers.IO) {
                val page = doc.getPage(index)
                val crop = page.cropBox
                val scale = RENDER_DPI / 72f
                val rot = ((page.rotation % 360) + 360) % 360
                val baseW = Math.round(crop.width * scale)
                val baseH = Math.round(crop.height * scale)
                val pxW = if (rot == 90 || rot == 270) baseH else baseW
                val pxH = if (rot == 90 || rot == 270) baseW else baseH
                val bmp = renderPageBitmap(index, pxW, pxH)
                val parsedPage = ContentStreamEngine.parse(page)
                val transform = PageTransform(
                    crop.lowerLeftX, crop.lowerLeftY, crop.width, crop.height,
                    page.rotation, scale,
                )
                Rendered(bmp, parsedPage, transform, NoteEditor.list(page), FormFieldEditor.list(page))
            }
            parsed = result.parsed
            state = state.copy(
                bitmap = result.bitmap.asImageBitmap(),
                elementCount = result.parsed.leaves.size,
                page = result.parsed,
                pageTransform = result.transform,
                swatchColors = sampleLeafColors(result.bitmap, result.parsed.leaves, result.transform),
                selectedId = null,
                expanded = collectGroupIds(result.parsed.root),
                notes = result.notes,
                formFields = result.formFields,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "render failed page=$index", t)
            state = state.copy(error = t.message ?: AppStrings.get(R.string.err_failed_to_render_page))
        }
    }

    // pdfbox-android can't resolve some color spaces (Separation, etc.), so the
    // true paint color is read from the pixel pdfium actually drew at the
    // element's center. Text keeps its parsed color (glyph centers are usually
    // background).
    private fun sampleLeafColors(
        bmp: Bitmap,
        leaves: List<DrawNode>,
        t: PageTransform,
    ): Map<Int, Int> {
        val map = HashMap<Int, Int>()
        val w = bmp.width
        val h = bmp.height
        for (leaf in leaves) {
            if (leaf.kind != NodeKind.PATH && leaf.kind != NodeKind.IMAGE) continue
            val b = leaf.bounds ?: continue
            val r = t.toRect(b)
            val cx = ((r.left + r.right) * 0.5f).toInt().coerceIn(0, w - 1)
            val cy = ((r.top + r.bottom) * 0.5f).toInt().coerceIn(0, h - 1)
            val px = bmp.getPixel(cx, cy)
            if (px ushr 24 != 0) map[leaf.id] = px or (0xFF shl 24)
        }
        return map
    }

    // A modest-resolution render of a page for the scrolling list of pages, cached by page
    // index. Independent of the active page's bitmap/tile/undo pipeline: scrolling past a
    // page never touches its editable state.
    suspend fun previewBitmap(index: Int, widthPx: Int): Bitmap? {
        val doc = document ?: return null
        if (index < 0 || index >= doc.numberOfPages || widthPx <= 0) return null
        previewCache[index]?.let { if (it.width == widthPx) return it }
        return try {
            val bmp = docMutex.withLock {
                val page = doc.getPage(index)
                val crop = page.cropBox
                val rot = ((page.rotation % 360) + 360) % 360
                val aspectW = if (rot == 90 || rot == 270) crop.height else crop.width
                val aspectH = if (rot == 90 || rot == 270) crop.width else crop.height
                val heightPx = Math.round(widthPx * aspectH / aspectW).coerceAtLeast(1)
                renderPageBitmap(index, widthPx, heightPx)
            }
            previewCache[index] = bmp
            bmp
        } catch (t: Throwable) {
            Log.w(TAG, "preview render failed page=$index", t)
            null
        }
    }

    // pdfium does not draw form widgets; they are painted over its output (see FormOverlay).
    private fun formWidgetsOf(pageIndex: Int): List<FormOverlay.Widget> {
        val doc = document ?: return emptyList()
        return FormOverlay.read(doc, pageIndex)
    }

    private suspend fun renderPageBitmap(index: Int, pxW: Int, pxH: Int): Bitmap =
        try {
            renderWithPdfium(index, pxW, pxH)
        } catch (t: Throwable) {
            Log.e(TAG, "pdfium render failed page=$index, falling back to pdfbox", t)
            PDFRenderer(requireNotNull(document)).renderImageWithDPI(index, RENDER_DPI)
        }

    // pdfium leaves empty pixels transparent and PDFs assume white paper, so
    // prefill white. It is single-page and not thread-safe, hence the mutex.
    private suspend fun renderWithPdfium(index: Int, pxW: Int, pxH: Int): Bitmap =
        renderMutex.withLock {
            val renderer = requireNotNull(pdfRenderer) { "renderer not open" }
            val bmp = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            val page = renderer.openPage(index)
            try {
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                FormOverlay.draw(bmp, formWidgetsOf(index), null, page.width.toFloat(), page.height.toFloat())
            } finally {
                page.close()
            }
            bmp
        }

    // Crisp re-render of just the visible window at the current zoom. The matrix
    // maps page points (top-left, y-down) onto the tile: scale carries points to
    // tile pixels, translate pulls the region's corner to the origin. Rotation 0
    // only; rotated pages keep the upscaled base bitmap.
    suspend fun renderRegion(
        pageIndex: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        outW: Int,
        outH: Int,
    ): Bitmap? {
        val doc = document ?: return null
        if (pageIndex < 0 || pageIndex >= doc.numberOfPages) return null
        val bw = right - left
        val bh = bottom - top
        if (bw < 1f || bh < 1f) return null
        val w = outW.coerceIn(1, MAX_TILE_PX)
        val h = outH.coerceIn(1, MAX_TILE_PX)
        return withContext(Dispatchers.IO) {
            val page = doc.getPage(pageIndex)
            if (((page.rotation % 360) + 360) % 360 != 0) return@withContext null
            val s = RENDER_DPI / 72f
            val matrix = Matrix().apply {
                setScale((w / bw) * s, (h / bh) * s)
                postTranslate(-left * (w / bw), -top * (h / bh))
            }
            renderMutex.withLock {
                val renderer = pdfRenderer ?: return@withLock null
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                val pdfPage = renderer.openPage(pageIndex)
                try {
                    pdfPage.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    FormOverlay.draw(bmp, formWidgetsOf(pageIndex), matrix, pdfPage.width.toFloat(), pdfPage.height.toFloat())
                } finally {
                    pdfPage.close()
                }
                bmp
            }
        }
    }

    private fun openRenderer(file: File) {
        val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        pfd = fd
        pdfRenderer = PdfRenderer(fd)
    }

    private fun closeRenderer() {
        runCatching { pdfRenderer?.close() }
        runCatching { pfd?.close() }
        pdfRenderer = null
        pfd = null
    }

    // After an in-memory edit the cache file is stale; rewrite it and reopen
    // pdfium on the fresh bytes. saveIncremental appends only the changed objects
    // to the original, so editing one page skips re-serializing the whole doc.
    // Once a font is embedded the increment can't reach the new font objects
    // (commit only flags the page chain), so switch to full saves from then on.
    private suspend fun resyncCacheAndReopen() {
        val doc = document ?: return
        val file = cacheFile ?: return
        renderMutex.withLock {
            // The editor can be left (viewModelScope cancelled, onCleared) while this runs; the
            // document is then no longer ours to save into or to render from.
            if (document !== doc) return@withLock
            closeRenderer()
            withContext(Dispatchers.IO) {
                try {
                    if (needsFullSave) {
                        file.outputStream().use { doc.save(it) }
                    } else {
                        file.outputStream().use { doc.saveIncremental(it) }
                    }
                } catch (t: Throwable) {
                    if (document !== doc) return@withContext // closed underneath us: nothing to save
                    Log.w(TAG, "incremental save failed, full save", t)
                    file.outputStream().use { doc.save(it) }
                }
            }
            if (document !== doc) return@withLock
            openRenderer(file)
        }
    }

    private fun displayName(context: Context, uri: Uri): String {
        val fromResolver = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        return fromResolver ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf"
    }

    override fun onCleared() {
        closeRenderer()
        val doc = document
        val file = cacheFile
        document = null
        cacheFile = null
        // viewModelScope is already cancelled here, but a save/bake running on Dispatchers.IO
        // may still hold docMutex and be halfway through this very document. Closing it
        // straight away made its next save throw "Cannot save a document which has been
        // closed" on the main thread. Close it once that work has let go of the mutex.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            docMutex.withLock {
                runCatching { doc?.close() }
                runCatching { file?.delete() }
            }
        }
    }

    // ---- Eraser --------------------------------------------------------------

    // Removes every stroke the eraser path (interleaved x,y in PDF points) touches:
    // strokes still waiting to be baked, and strokes already in the page.
    fun eraseAlong(points: FloatArray, radiusPt: Float) {
        val doc = document ?: return
        if (points.size < 2) return
        val pageIndex = state.pageIndex
        if (!inkFlushing) {
            val hit = pendingInk.filter {
                it.pageIndex == pageIndex && InkBaker.eraserHits(it.points, it.widthPt, points, radiusPt)
            }
            if (hit.isNotEmpty()) {
                pendingInk.removeAll(hit)
                state = state.copy(canUndo = undoStack.isNotEmpty() || pendingInk.isNotEmpty())
            }
        }
        viewModelScope.launch {
            // No flush here: the parsed page always matches the document while the
            // lock is held, and pending strokes were handled above.
            docMutex.withLock {
                val parsedPage = parsed ?: return@withLock
                val ink = InkBaker.inkLeafIds(parsedPage)
                val ranges = ArrayList<Pair<Int, Int>>()
                for (leaf in parsedPage.leaves) {
                    if (leaf.id !in ink || leaf.kind != NodeKind.PATH) continue
                    val poly = InkBaker.polyline(parsedPage.tokens, leaf) ?: continue
                    val group = findParent(parsedPage.root, leaf.id) ?: continue
                    val width = InkBaker.groupLineWidth(parsedPage.tokens, group)
                    if (InkBaker.eraserHits(poly, width, points, radiusPt)) ranges.add(group.startIndex to group.endIndex)
                }
                if (ranges.isEmpty()) return@withLock
                withContext(Dispatchers.IO) {
                    recordUndo(doc, pageIndex)
                    ElementEditor.deleteRanges(doc, doc.getPage(pageIndex), parsedPage.tokens, ranges)
                }
                resyncCacheAndReopen()
                renderPage(pageIndex)
                state = state.copy(dirty = true, canUndo = true, canRedo = false)
            }
        }
    }

    // ---- Text boxes ----------------------------------------------------------

    // Starts a new, empty box whose top-left corner is the tapped PDF point. The box is
    // typed into directly on the page (see TextBoxOverlay) and only becomes page content
    // when it is committed.
    fun beginTextDraft(x: Float, topY: Float) {
        if (document == null) return
        textDraft = TextDraft(
            id = UUID.randomUUID().toString(), editing = false, x = x, topY = topY, widthPt = 0f, text = "",
            family = prefFamily, bold = prefBold, italic = prefItalic, sizePt = prefSize,
            argb = prefArgb, align = prefAlign, fontKey = prefFontKey,
        )
    }

    fun updateTextDraft(change: (TextDraft) -> TextDraft) {
        val next = change(textDraft ?: return).copy(pristine = false)
        prefFamily = next.family
        prefFontKey = next.fontKey
        prefBold = next.bold
        prefItalic = next.italic
        prefSize = next.sizePt
        prefArgb = next.argb
        prefAlign = next.align
        textDraft = next
    }

    // Bakes the open box (if any). Every other operation does the same on entry.
    fun commitTextDraft() {
        viewModelScope.launch { exclusive { } }
    }

    // Deleting a box being edited: an existing box was already taken off the page when
    // editing began, so dropping the draft is the whole job.
    fun discardTextDraft() {
        textDraft = null
    }

    // Reopens a baked text box for editing. The box comes off the page for the
    // duration (undoing restores it), so it is not drawn twice under the editor.
    fun beginTextEdit(boxId: String) {
        val doc = document ?: return
        viewModelScope.launch {
            exclusive {
                val parsedPage = parsed ?: return@exclusive
                val group = TextBoxBaker.findGroup(parsedPage, boxId) ?: return@exclusive
                val spec = TextBoxBaker.readSpec(parsedPage.tokens, group) ?: return@exclusive
                val pageIndex = state.pageIndex
                dirtyBeforeDraft = state.dirty
                withContext(Dispatchers.IO) {
                    recordUndo(doc, pageIndex)
                    ElementEditor.deleteRange(
                        doc, doc.getPage(pageIndex), parsedPage.tokens, group.startIndex, group.endIndex,
                    )
                }
                resyncCacheAndReopen()
                renderPage(pageIndex)
                draftBaseDepth = undoStack.size
                state = state.copy(dirty = true, canUndo = true, canRedo = false)
                textDraft = TextDraft.from(spec)
            }
        }
    }

    // Tap on text that is already in the PDF: lift its paragraph out of the page and
    // open it as a text box, so it can be typed into with reflow. The paragraph is
    // found heuristically (see TextFlow); when it cannot be, onFallback gets the run
    // id and the caller edits just that line the old way. Undo puts it all back.
    fun beginParagraphEdit(runId: Int, onFallback: (Int, String) -> Unit) {
        val doc = document ?: return
        val picked = findNode(parsed?.root ?: return, runId) ?: return
        viewModelScope.launch {
            exclusive {
                val parsedPage = parsed ?: return@exclusive
                val run = rebind(parsedPage, picked) ?: return@exclusive
                val pageIndex = state.pageIndex
                // Measure in the page as displayed (y up, points), so text on a rotated
                // page is horizontal for the paragraph finder just like on an upright one.
                val t = state.pageTransform
                val k = t?.pxPerPt ?: 1f
                val para = if (t == null) null else TextFlow.paragraph(parsedPage, run.id) { b ->
                    val r = t.toRect(b)
                    Bounds(r.left / k, -r.bottom / k, r.right / k, -r.top / k)
                }
                if (para == null || t == null) {
                    onFallback(run.id, if (t == null) "page not ready" else TextFlow.lastFailure)
                    return@exclusive
                }
                val draft = withContext(Dispatchers.IO) {
                    val font = fontFor(doc, para.family, para.bold, para.italic)
                    // the first baseline stays where it was; the box top sits an ascent above it.
                    // This assumes the box renders at the real para.sizePt (previewScale = 1, its
                    // default): scaling the rendered size differently from what this ascent math
                    // assumes is exactly what used to make the box visibly jump and resize the
                    // instant a paragraph was tapped, before any typing happened - see the removed
                    // widthScaleForFamily call that used to sit here.
                    val topUp = para.firstBaseline + TextBoxBaker.ascentOf(font) * para.sizePt
                    val anchor = t.toPdf(para.x * k, -topUp * k)
                    // The substitute face is often wider than the original (large headings
                    // most of all), which would wrap the text onto an extra line the moment
                    // it opens. Widen the box just enough to keep the original line count.
                    var boxW = para.widthPt
                    if (boxW > 0f && para.lineCount > 1) {
                        fun lines(w: Float) = TextBoxBaker.layout(para.text, font, para.sizePt, w).size
                        if (lines(boxW) > para.lineCount) {
                            var lo = boxW
                            var hi = boxW * 1.6f
                            if (lines(hi) > para.lineCount) {
                                boxW = hi
                            } else {
                                repeat(12) {
                                    val mid = (lo + hi) / 2f
                                    if (lines(mid) > para.lineCount) lo = mid else hi = mid
                                }
                                boxW = hi
                            }
                        }
                    }
                    TextDraft(
                        id = UUID.randomUUID().toString(), editing = true, x = anchor.x,
                        topY = anchor.y,
                        widthPt = boxW, text = para.text, family = para.family, bold = para.bold,
                        italic = para.italic, sizePt = para.sizePt, argb = para.argb,
                        align = if (para.justified) 3 else 0,
                        lineHeight = para.lineHeight, pristine = true,
                    )
                }
                // The box opens now, over the page as it is still rendered (while editing it
                // paints an opaque white background), so the keyboard is up and typing starts
                // at once. Lifting the paragraph out of the page, the save and the re-render
                // carry on below with the document lock held: whatever would commit the box
                // (a tap elsewhere, the next tool) waits its turn behind them. The draft must
                // not be assigned again afterwards, or it would overwrite what was typed.
                dirtyBeforeDraft = state.dirty
                textDraft = draft
                try {
                    withContext(Dispatchers.IO) {
                        recordUndo(doc, pageIndex)
                        ElementEditor.rewriteContent(
                            doc, doc.getPage(pageIndex), TextFlow.remove(parsedPage.tokens, para),
                        )
                    }
                    resyncCacheAndReopen()
                    renderPage(pageIndex)
                } catch (t: Throwable) {
                    textDraft = null
                    throw t
                }
                draftBaseDepth = undoStack.size
                state = state.copy(dirty = true, canUndo = true, canRedo = false)
            }
        }
    }

    // Faces already embedded in the open document, so one font file is added once.
    private var textFontDoc: PDDocument? = null
    private val textFonts = HashMap<String, PDFont>()

    private fun fontFor(
        doc: PDDocument, family: TextFamily, bold: Boolean, italic: Boolean, fontKey: String = "",
    ): PDFont {
        if (textFontDoc !== doc) {
            textFonts.clear()
            textFontDoc = doc
        }
        val key = "${family.ordinal}-$bold-$italic-$fontKey"
        textFonts[key]?.let { return it }
        val loaded = appContext?.let { TextFonts.load(doc, it, family, bold, italic, fontKey) }
        if (loaded == null) Log.w(TAG, "no font file found for $family, using built-in Helvetica")
        return (loaded ?: PDType1Font.HELVETICA).also { if (loaded != null) textFonts[key] = it }
    }

    // Caller holds docMutex.
    private suspend fun commitDraftLocked() {
        val draft = textDraft ?: return
        val doc = document
        if (doc == null || draft.text.isBlank()) {
            textDraft = null
            return
        }
        val pageIndex = state.pageIndex
        // Opened and closed without a change: undo the lift instead of re-baking. Only
        // valid while the lift is still the newest history entry.
        if (draft.pristine && draft.editing && undoStack.size == draftBaseDepth) {
            withContext(NonCancellable) {
                val entry = undoStack.removeLast()
                historyBytes -= entry.content.size
                withContext(Dispatchers.IO) {
                    val page = doc.getPage(entry.pageIndex)
                    ElementEditor.restore(doc, page, entry.content)
                }
            }
            textDraft = null
            resyncCacheAndReopen()
            renderPage(pageIndex)
            state = state.copy(
                dirty = dirtyBeforeDraft, canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty(),
            )
            return
        }
        var failure: String? = null
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) {
                try {
                    val page = doc.getPage(pageIndex)
                    val spec = TextBoxSpec(
                        draft.id, draft.text, draft.family, draft.bold, draft.italic, draft.sizePt,
                        draft.argb, draft.align, draft.widthPt, draft.x, draft.topY,
                        ((page.rotation % 360) + 360) % 360, draft.lineHeight, draft.fontKey,
                    )
                    val font = fontFor(doc, draft.family, draft.bold, draft.italic, draft.fontKey)
                    // An edited box already has its undo entry (taken when editing began).
                    val before = if (draft.editing) null else ElementEditor.snapshot(page) ?: ByteArray(0)
                    val baked = TextBoxBaker.append(page, ContentStreamEngine.readTokens(page), spec, font)
                    ElementEditor.rewriteContent(doc, page, baked.tokens)
                    if (before != null) pushUndo(pageIndex, before)
                    needsFullSave = true
                } catch (t: Throwable) {
                    Log.w(TAG, "text box failed", t)
                    failure = "Font problem: " + (t.message ?: t.javaClass.simpleName).take(120)
                }
            }
        }
        val message = failure
        if (message != null) {
            // Keep the draft open so nothing typed is lost.
            appContext?.let { Toast.makeText(it, message, Toast.LENGTH_LONG).show() }
            return
        }
        textDraft = null
        resyncCacheAndReopen()
        renderPage(pageIndex)
        state = state.copy(
            dirty = true, canUndo = true, canRedo = false,
            selectedId = parsed?.leaves?.lastOrNull()?.id,
        )
    }

    // Dragging a text box re-lays it out at its new position rather than wrapping it in a
    // cm, so the position stored with the text stays true.
    private fun moveTextBox(boxId: String, dx: Float, dy: Float) = rebakeTextBox(boxId) { it.moved(dx, dy) }

    // Width handles: the text reflows to the new width, keeping its size.
    private fun resizeTextBox(boxId: String, x: Float, topY: Float, widthPt: Float) =
        rebakeTextBox(boxId) { it.resized(x, topY, max(widthPt, it.sizePt)) }

    private fun rebakeTextBox(boxId: String, change: (TextBoxSpec) -> TextBoxSpec) {
        val doc = document ?: return
        viewModelScope.launch {
            exclusive {
                val parsedPage = parsed ?: return@exclusive
                val group = TextBoxBaker.findGroup(parsedPage, boxId) ?: return@exclusive
                val spec = TextBoxBaker.readSpec(parsedPage.tokens, group) ?: return@exclusive
                val pageIndex = state.pageIndex
                var ok = false
                withContext(Dispatchers.IO) {
                    try {
                        val page = doc.getPage(pageIndex)
                        val before = ElementEditor.snapshot(page) ?: ByteArray(0)
                        val kept = TextBoxBaker.without(parsedPage.tokens, group)
                        val font = fontFor(doc, spec.family, spec.bold, spec.italic, spec.fontKey)
                        val baked = TextBoxBaker.append(page, kept, change(spec), font)
                        ElementEditor.rewriteContent(doc, page, baked.tokens)
                        pushUndo(pageIndex, before)
                        needsFullSave = true
                        ok = true
                    } catch (t: Throwable) {
                        Log.w(TAG, "move text box failed", t)
                    }
                }
                if (!ok) return@exclusive
                resyncCacheAndReopen()
                renderPage(pageIndex)
                state = state.copy(
                    dirty = true, canUndo = true, canRedo = false,
                    selectedId = parsed?.leaves?.lastOrNull()?.id,
                )
            }
        }
    }

    // ---- Images and signatures ---------------------------------------------------

    fun insertImageFromUri(context: Context, uri: Uri) {
        bakeImage(context) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            var sample = 1
            while (opts.outWidth / sample > MAX_IMAGE_PX || opts.outHeight / sample > MAX_IMAGE_PX) sample *= 2
            val decode = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decode) }
        }
    }

    // A drawn signature (transparent background), placed as an image.
    fun insertBitmap(context: Context, bitmap: Bitmap) {
        bakeImage(context, widthFraction = 0.3f) { bitmap }
    }

    private fun bakeImage(context: Context, widthFraction: Float = 0.4f, load: () -> Bitmap?) {
        val doc = document ?: return
        val pageIndex = state.pageIndex
        val hint = viewHint
        viewModelScope.launch {
            exclusive {
                state = state.copy(busy = context.getString(R.string.adding_image))
                var ok = false
                withContext(Dispatchers.IO) {
                    try {
                        val bmp = load() ?: return@withContext
                        val page = doc.getPage(pageIndex)
                        val crop = page.cropBox
                        val rot = ((page.rotation % 360) + 360) % 360
                        val cx = hint?.cx ?: ((crop.lowerLeftX + crop.upperRightX) / 2f)
                        val cy = hint?.cy ?: ((crop.lowerLeftY + crop.upperRightY) / 2f)
                        val visibleW = hint?.widthPt ?: min(crop.width, crop.height)
                        val w = (visibleW * widthFraction).coerceIn(30f, min(crop.width, crop.height) * 0.8f)
                        val h = w * bmp.height / bmp.width
                        val image = if (bmp.hasAlpha()) LosslessFactory.createFromImage(doc, bmp)
                        else JPEGFactory.createFromImage(doc, bmp, 0.85f)
                        // lower-left corner such that the image is centered on (cx, cy)
                        val a = Math.toRadians(rot.toDouble())
                        val c = cos(a).toFloat()
                        val s = sin(a).toFloat()
                        val x0 = cx - (w / 2f) * c + (h / 2f) * s
                        val y0 = cy - (w / 2f) * s - (h / 2f) * c
                        val before = ElementEditor.snapshot(page) ?: ByteArray(0)
                        val baked = InkBaker.appendImage(
                            page, ContentStreamEngine.readTokens(page), image, x0, y0, w, h, rot,
                        )
                        ElementEditor.rewriteContent(doc, page, baked.tokens)
                        pushUndo(pageIndex, before)
                        needsFullSave = true
                        ok = true
                    } catch (t: Throwable) {
                        Log.w(TAG, "insert image failed", t)
                    }
                }
                if (!ok) {
                    state = state.copy(busy = null)
                    Toast.makeText(context, context.getString(R.string.could_not_insert_the_image), Toast.LENGTH_SHORT).show()
                    return@exclusive
                }
                resyncCacheAndReopen()
                renderPage(pageIndex)
                state = state.copy(
                    busy = null, dirty = true, canUndo = true, canRedo = false,
                    selectedId = parsed?.leaves?.lastOrNull()?.id,
                )
            }
        }
    }

    // ---- Notes ------------------------------------------------------------------

    // (x, y): pin center in PDF points.
    fun addNote(x: Float, y: Float, text: String) {
        if (text.isBlank()) return
        noteEdit { page -> NoteEditor.add(page, x, y, text.trim()) }
    }

    fun updateNote(index: Int, text: String) {
        if (text.isBlank()) deleteNote(index) else noteEdit { page -> NoteEditor.replace(page, index, text.trim()) }
    }

    fun deleteNote(index: Int) {
        noteEdit { page -> NoteEditor.remove(page, index) }
    }

    // Annotations are not part of the content stream, so a note edit snapshots the
    // page's annotation list next to the (unchanged) content for undo. The change is
    // only in the document; the canvas draws the pins itself.
    private fun noteEdit(change: (PDPage) -> Unit) {
        val doc = document ?: return
        val pageIndex = state.pageIndex
        viewModelScope.launch {
            exclusive {
                val notes = withContext(Dispatchers.IO) {
                    val page = doc.getPage(pageIndex)
                    pushUndo(pageIndex, ElementEditor.snapshot(page) ?: ByteArray(0), NoteEditor.snapshot(page))
                    change(page)
                    needsFullSave = true
                    NoteEditor.list(page)
                }
                state = state.copy(notes = notes, dirty = true, canUndo = true, canRedo = false)
            }
        }
    }

    // ---- Form field dialog ---------------------------------------
    // Held here so the ribbon (which opens it), the canvas (a tap on a field) and the
    // screen (which shows it) all see the same state.

    var formFieldsOpen by mutableStateOf(false)
        private set
    var formFieldFocus by mutableStateOf<Int?>(null)
        private set

    fun openFormFields(focus: Int? = null) {
        formFieldFocus = focus
        formFieldsOpen = true
    }

    fun closeFormFields() {
        formFieldsOpen = false
        formFieldFocus = null
    }

    // ---- Form fields -------------------------------------------------------------

    // Deletes form field widgets of the current page (positions in its annotation list) together
    // with the fields they stand for. Undoable: the page's annotation list and the AcroForm field
    // tree are both put back.
    fun deleteFormFields(indices: Set<Int>) {
        val doc = document ?: return
        if (indices.isEmpty()) return
        val pageIndex = state.pageIndex
        viewModelScope.launch {
            exclusive {
                state = state.copy(quietBusy = AppStrings.get(R.string.err_deleting))
                val removed = withContext(Dispatchers.IO) {
                    val page = doc.getPage(pageIndex)
                    val content = ElementEditor.snapshot(page) ?: ByteArray(0)
                    val annots = NoteEditor.snapshot(page)
                    val form = FormFieldEditor.remove(doc, page, indices)
                    if (form != null) {
                        pushUndo(pageIndex, content, annots, null, form)
                        needsFullSave = true
                    }
                    form != null
                }
                if (removed) {
                    resyncCacheAndReopen()
                    renderPage(pageIndex)
                }
                state = state.copy(
                    quietBusy = null,
                    dirty = state.dirty || removed,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty(),
                )
            }
        }
    }

    // ---- Saving over the original ---------------------------------------------------

    // Writes to a temp file first so a failure can never leave a half-written original.
    fun overwriteOriginal(context: Context, uri: Uri, onResult: (Boolean) -> Unit) {
        val doc = document
        if (doc == null) {
            onResult(false)
            return
        }
        viewModelScope.launch {
            exclusive {
                state = state.copy(busy = context.getString(R.string.saving))
                var ok = false
                try {
                    withContext(Dispatchers.IO) {
                        val tmp = File(context.cacheDir, "overwrite.pdf")
                        tmp.outputStream().use { doc.save(it) }
                        val out = context.contentResolver.openOutputStream(uri, "wt")
                            ?: throw IOException("Cannot open the original for writing")
                        out.use { o -> tmp.inputStream().use { it.copyTo(o) } }
                        tmp.delete()
                    }
                    ok = true
                    state = state.copy(dirty = false)
                } catch (t: Throwable) {
                    Log.w(TAG, "overwrite failed", t)
                } finally {
                    state = state.copy(busy = null)
                }
                onResult(ok)
            }
        }
    }

    companion object {
        const val RENDER_DPI = 144f
        private const val MAX_TILE_PX = 4096
        private const val TAG = "ElementEditor"
        private const val MAX_HISTORY = 50
        private const val INK_IDLE_MS = 1200L
        const val DEFAULT_HIGHLIGHTER_PT = 11f
        const val DEFAULT_MARKER_PT = 3f
        const val DEFAULT_ERASER_PT = 8f
        const val DEFAULT_TEXT_PT = 14f
        private const val DEFAULT_TEXT_FONT = "bundled:LiberationSans-Regular"
        private const val MAX_IMAGE_PX = 2000
        private const val STAMP_TEXT_PT = 28f
        private const val STAMP_DATE_PT = 14f
        private const val STAMP_DATE_ARGB = 0xFF1A237E.toInt()
        private const val STAMP_SYMBOL_PT = 28f
        private const val STAMP_SYMBOL_STROKE_PT = 3.5f
        private const val STAMP_CHECK_ARGB = 0xFF2E7D32.toInt()
        private const val STAMP_CROSS_ARGB = 0xFFC62828.toInt()
        private const val MAX_HISTORY_BYTES = 16L * 1024 * 1024
    }
}

// A text box while it is being typed. (x, topY) is its top-left corner in PDF user
// space; widthPt 0 sizes it to its longest line.
data class TextDraft(
    val id: String,
    val editing: Boolean,
    val x: Float,
    val topY: Float,
    val widthPt: Float,
    val text: String,
    val family: TextFamily,
    val bold: Boolean,
    val italic: Boolean,
    val sizePt: Float,
    val argb: Int,
    val align: Int, // 0 left, 1 center, 2 right, 3 justify
    val lineHeight: Float = TextBoxBaker.DEFAULT_LINE_HEIGHT,
    // Opened for editing and not touched yet: committing then puts the original back
    // instead of re-baking it with a substitute font.
    val pristine: Boolean = false,
    // Compensates the on-canvas preview for a substitute font running wider or
    // narrower than the original (see beginParagraphEdit). Never affects the saved
    // sizePt/widthPt, only how big TextBoxOverlay renders the field while typing.
    val previewScale: Float = 1f,
    // A specific font from FontLibrary; "" means the generic family above.
    val fontKey: String = "",
) {
    companion object {
        fun from(spec: TextBoxSpec) = TextDraft(
            id = spec.id, editing = true, x = spec.x, topY = spec.topY, widthPt = spec.widthPt,
            text = spec.text, family = spec.family, bold = spec.bold, italic = spec.italic,
            sizePt = spec.sizePt, argb = spec.argb, align = spec.align,
            lineHeight = spec.lineHeight, pristine = true, fontKey = spec.fontKey,
        )
    }
}

private class Rendered(
    val bitmap: Bitmap,
    val parsed: ParsedPage,
    val transform: PageTransform,
    val notes: List<NoteItem>,
    val formFields: List<FormFieldItem>,
)

// A rectangle marked for redaction, in PDF user space on one page. Nothing is removed
// from the file until the marks are applied.
class RedactMark(val page: Int, val box: Bounds)

private class EditSnapshot(
    val pageIndex: Int,
    val content: ByteArray,
    val annots: List<PDAnnotation>? = null,
    // The page's /Resources as they were; only redaction replaces them (a flattened page).
    val resources: com.tom_roush.pdfbox.cos.COSDictionary? = null,
    // The AcroForm field tree as it was, set only by deleting form fields.
    val form: FormTreeState? = null,
)

class EditTarget(
    val node: DrawNode,
    val caps: EditCaps,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val fillArgb: Int?,
    val strokeArgb: Int?,
    val text: String?,
    val colorSpace: String?,
    val fontOptions: List<FontOption> = emptyList(),
)

data class PdfUiState(
    val loading: Boolean = false,
    val busy: String? = null,
    val hasDocument: Boolean = false,
    val bitmap: ImageBitmap? = null,
    val pageIndex: Int = 0,
    val pageCount: Int = 0,
    val elementCount: Int = 0,
    val fileName: String = "",
    val page: ParsedPage? = null,
    val pageTransform: PageTransform? = null,
    val selectedId: Int? = null,
    val editingId: Int? = null,
    val swatchColors: Map<Int, Int> = emptyMap(),
    val revealTick: Int = 0,
    val expanded: Set<Int> = emptySet(),
    val showRaw: Boolean = false,
    val dirty: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val documentToken: Int = 0,
    val fontCatalogTick: Int = 0,
    val error: String? = null,
    val passwordRequired: Boolean = false,
    val searchResults: List<Int> = emptyList(),
    // Every occurrence of the search text, in document order, and the one the arrows are on.
    val searchHits: List<SearchHit> = emptyList(),
    val searchCurrent: Int = -1,
    val searchQuery: String = "",
    val notes: List<NoteItem> = emptyList(),
    // Form field widgets on the page. They are annotations, so the content-stream tree does
    // not list them; this is what lets the editor select and delete them.
    val formFields: List<FormFieldItem> = emptyList(),
    // A small corner note ("Applying edits", "Working") for edits that already show their
    // own live preview (drag, undo/redo, delete, duplicate, page turn): unlike `busy`, it
    // never dims or blocks the canvas, since there is nothing stale left to hide.
    val quietBusy: String? = null,
    // Width/height (PDF points, already accounting for the page's own rotation) of every
    // page, known as soon as the document opens so the continuous page list can size each
    // page's slot correctly before it has ever been rendered.
    val pageAspects: List<PageAspect> = emptyList(),
)

data class PageAspect(val widthPt: Float, val heightPt: Float)