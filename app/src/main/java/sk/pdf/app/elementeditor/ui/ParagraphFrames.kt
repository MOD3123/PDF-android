// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.ui

import androidx.compose.ui.geometry.Rect
import sk.pdf.app.elementeditor.engine.Bounds
import sk.pdf.app.elementeditor.engine.ParsedPage
import sk.pdf.app.elementeditor.engine.TextFlow

// One frame per block of text on the page, so the whole page can show what is tappable
// before anything is tapped. Each frame's id is one of the block's own runs: handing it
// to beginParagraphEdit opens exactly that block. A run that TextFlow cannot group keeps
// its own single-run frame and takes the usual line-edit fallback when tapped.
//
// TextFlow.paragraph scans the whole page on every call, so only one call is made per
// block (runs already inside a found block are skipped). Still meant for a background
// dispatcher on busy pages.
fun paragraphFrames(
    page: ParsedPage,
    t: PageTransform,
    runBoxes: List<LeafRect>,
): List<LeafRect> {
    val k = t.pxPerPt
    // The same page-as-displayed mapping beginParagraphEdit measures in (y up, points).
    val toView: (Bounds) -> Bounds = { b ->
        val r = t.toRect(b)
        Bounds(r.left / k, -r.bottom / k, r.right / k, -r.top / k)
    }
    val covered = HashSet<Int>()
    val out = ArrayList<LeafRect>()
    for (rb in runBoxes) {
        if (rb.id in covered) continue
        val para = TextFlow.paragraph(page, rb.id, toView)
        if (para == null) {
            covered.add(rb.id)
            out.add(rb)
            continue
        }
        para.runs.forEach { covered.add(it.id) }
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (b in para.viewBounds.values) {
            if (b.minX < minX) minX = b.minX
            if (b.minY < minY) minY = b.minY
            if (b.maxX > maxX) maxX = b.maxX
            if (b.maxY > maxY) maxY = b.maxY
        }
        // back from (y up, points) to bitmap pixels (y down)
        out.add(LeafRect(rb.id, Rect(minX * k, -maxY * k, maxX * k, -minY * k)))
    }
    return out
}
