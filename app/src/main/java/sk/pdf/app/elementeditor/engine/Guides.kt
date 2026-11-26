// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Axis-aligned rectangle, y grows downward (bitmap pixels).
class PxBox(val l: Float, val t: Float, val r: Float, val b: Float) {
    val cx: Float get() = (l + r) / 2f
    val cy: Float get() = (t + b) / 2f
    val width: Float get() = r - l
    val height: Float get() = b - t

    fun moved(dx: Float, dy: Float) = PxBox(l + dx, t + dy, r + dx, b + dy)
}

// One alignment line to draw. A vertical guide sits at x = pos and runs from y = from to
// y = to; a horizontal one sits at y = pos and runs along x.
class Guide(val vertical: Boolean, val pos: Float, val from: Float, val to: Float)

// dx / dy: how far to shift so the edges land exactly on their targets (0 when nothing is
// close enough). guides: the lines to show for those hits.
class Snap(val dx: Float, val dy: Float, val guides: List<Guide>) {
    companion object {
        val NONE = Snap(0f, 0f, emptyList())
    }
}

// Alignment help while an element is dragged or resized: edges and centres snap to the
// edges and centres of the other elements and of the page, like the smart guides in
// Acrobat or Slides.
object Guides {

    // Boxes worth snapping to: not the moving one's own, not empty, and not a background
    // that fills (nearly) the whole page, which would drag everything to the page edges.
    fun targetsFor(all: List<PxBox>, page: PxBox): List<PxBox> = all.filter {
        it.width > 0.5f && it.height > 0.5f &&
            !(it.width > page.width * 0.92f && it.height > page.height * 0.92f)
    }

    // movingX / movingY: the coordinates allowed to snap (left, centre, right for a drag;
    // just the dragged edge for a resize), null to leave an axis alone. `extent` is the
    // box being moved, used to size the guide lines.
    fun snap(
        movingX: FloatArray?,
        movingY: FloatArray?,
        extent: PxBox,
        others: List<PxBox>,
        page: PxBox,
        threshold: Float,
    ): Snap {
        val dx = if (movingX != null) bestDelta(movingX, others, page, threshold, true) else 0f
        val dy = if (movingY != null) bestDelta(movingY, others, page, threshold, false) else 0f
        val guides = ArrayList<Guide>()
        val shifted = extent.moved(dx, dy)
        if (movingX != null) collect(movingX, dx, shifted, others, page, true, guides)
        if (movingY != null) collect(movingY, dy, shifted, others, page, false, guides)
        if (dx == 0f && dy == 0f && guides.isEmpty()) return Snap.NONE
        return Snap(dx, dy, guides)
    }

    fun snapMove(moving: PxBox, others: List<PxBox>, page: PxBox, threshold: Float): Snap = snap(
        floatArrayOf(moving.l, moving.cx, moving.r),
        floatArrayOf(moving.t, moving.cy, moving.b),
        moving, others, page, threshold,
    )

    private fun targetValues(b: PxBox, vertical: Boolean): FloatArray =
        if (vertical) floatArrayOf(b.l, b.cx, b.r) else floatArrayOf(b.t, b.cy, b.b)

    private fun bestDelta(
        moving: FloatArray,
        others: List<PxBox>,
        page: PxBox,
        threshold: Float,
        vertical: Boolean,
    ): Float {
        var best = 0f
        var bestAbs = threshold + 1e-3f
        fun consider(v: FloatArray) {
            for (m in moving) for (t in v) {
                val d = t - m
                if (abs(d) < bestAbs) {
                    bestAbs = abs(d)
                    best = d
                }
            }
        }
        consider(targetValues(page, vertical))
        for (o in others) consider(targetValues(o, vertical))
        return if (bestAbs <= threshold) best else 0f
    }

    private fun collect(
        moving: FloatArray,
        delta: Float,
        extent: PxBox,
        others: List<PxBox>,
        page: PxBox,
        vertical: Boolean,
        out: MutableList<Guide>,
    ) {
        val eps = 0.5f
        fun add(pos: Float, target: PxBox, isPage: Boolean) {
            val from: Float
            val to: Float
            if (isPage) {
                from = if (vertical) page.t else page.l
                to = if (vertical) page.b else page.r
            } else if (vertical) {
                from = min(extent.t, target.t)
                to = max(extent.b, target.b)
            } else {
                from = min(extent.l, target.l)
                to = max(extent.r, target.r)
            }
            val i = out.indexOfFirst { it.vertical == vertical && abs(it.pos - pos) < eps }
            if (i >= 0) {
                val g = out[i]
                out[i] = Guide(vertical, g.pos, min(g.from, from), max(g.to, to))
            } else {
                out.add(Guide(vertical, pos, from, to))
            }
        }
        for (m in moving) {
            val at = m + delta
            for (t in targetValues(page, vertical)) if (abs(t - at) <= eps) add(t, page, true)
            for (o in others) for (t in targetValues(o, vertical)) if (abs(t - at) <= eps) add(t, o, false)
        }
    }
}
