// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.domain.operations

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode

/**
 * One line of a PDF's table of contents / bookmarks.
 *
 * @property level 0 = top level, 1 = child of the previous level-0 entry, ...
 * @property pageIndex zero-based target page, or -1 if the target is unknown
 */
data class OutlineEntry(
    val title: String,
    val level: Int,
    val pageIndex: Int
)

/** Reads and writes the bookmark tree (outline) of a PDF as a flat, ordered list. */
object PdfOutline {

    private const val MAX_ENTRIES = 5000
    private const val MAX_DEPTH = 32

    /** Flattened outline in document order. Empty if the PDF has no bookmarks. */
    fun read(doc: PDDocument): List<OutlineEntry> {
        val outline = try {
            doc.documentCatalog.documentOutline
        } catch (_: Exception) {
            null
        } ?: return emptyList()

        val result = ArrayList<OutlineEntry>()

        fun walk(node: PDOutlineNode, level: Int) {
            if (level > MAX_DEPTH) return
            var item: PDOutlineItem? = node.firstChild
            while (item != null && result.size < MAX_ENTRIES) {
                val pageIndex = try {
                    item.findDestinationPage(doc)?.let { doc.pages.indexOf(it) } ?: -1
                } catch (_: Exception) {
                    -1
                }
                result.add(OutlineEntry(item.title.orEmpty(), level, pageIndex))
                walk(item, level + 1)
                item = item.nextSibling
            }
        }

        walk(outline, 0)
        return result
    }

    /**
     * Replaces the document's outline with [entries]. A level can be at most one deeper than
     * the entry before it (the tree has to stay connected); deeper values are clamped.
     * Entries pointing at a page that does not exist are linked to the first page.
     * An empty list removes the outline.
     */
    fun write(doc: PDDocument, entries: List<OutlineEntry>) {
        val catalog = doc.documentCatalog
        if (entries.isEmpty()) {
            catalog.documentOutline = null
            return
        }

        val outline = PDDocumentOutline()
        val parents = ArrayList<PDOutlineNode>() // parents[i] = last item added at level i
        val pageCount = doc.numberOfPages

        for (entry in entries) {
            val level = entry.level.coerceIn(0, parents.size)
            val item = PDOutlineItem()
            item.title = entry.title

            if (pageCount > 0) {
                val dest = PDPageFitDestination()
                dest.page = doc.getPage(entry.pageIndex.coerceIn(0, pageCount - 1))
                item.destination = dest
            }

            val parent: PDOutlineNode = if (level == 0) outline else parents[level - 1]
            parent.addLast(item)

            while (parents.size > level) parents.removeAt(parents.size - 1)
            parents.add(item)
        }

        outline.openNode()
        catalog.documentOutline = outline
    }
}
