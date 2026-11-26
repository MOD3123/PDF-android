// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// One freehand / shape / markup stroke. Points are interleaved x,y in PDF user
// space (points, y up), so the stroke is independent of zoom and of the page's
// display rotation. Shapes and underlines are just polylines.
class InkStroke(
    val pageIndex: Int,
    val highlighter: Boolean,
    val argb: Int,
    val widthPt: Float,
    val points: FloatArray,
    // Strokes that share a non-zero batch (one highlight over several lines) are a single
    // undo step.
    val batch: Int = 0,
)

// Turns strokes and images into ordinary content-stream objects appended to
// the page. Baked objects are real PATH / TEXT / IMAGE elements: they show up in
// the inspector, can be selected, moved, recolored and deleted like anything else,
// and ride the same undo history and save path as every other edit.
object InkBaker {

    // Same look as the viewer's live highlighter: 35% ink multiplied onto the page.
    const val HIGHLIGHT_ALPHA = 0.35f

    internal const val GS_HIGHLIGHT = "InkHl"
    internal const val GS_SOLID = "InkSolid"

    // Points closer than this (in pt) to the previous kept point add nothing visible.
    private const val MIN_STEP_PT = 0.4f

    class Result(val tokens: List<Any>, val resourcesChanged: Boolean)

    fun append(page: PDPage, tokens: List<Any>, stroke: InkStroke): Result {
        val res = resourcesOf(page)
        val gsName = if (stroke.highlighter) GS_HIGHLIGHT else GS_SOLID
        val changed = if (stroke.highlighter) {
            ensureGs(res, GS_HIGHLIGHT, HIGHLIGHT_ALPHA, "Multiply")
        } else {
            ensureGs(res, GS_SOLID, 1f, "Normal")
        }

        val pts = decimate(stroke.points)
        val out = openTokens(tokens, pts.size + 40)
        if (pts.size >= 4) {
            out.add(op("q"))
            out.add(COSName.getPDFName(gsName)); out.add(op("gs"))
            addRgb(out, stroke.argb, "RG")
            out.add(COSFloat(stroke.widthPt)); out.add(op("w"))
            out.add(COSInteger.get(1L)); out.add(op("J"))
            out.add(COSInteger.get(1L)); out.add(op("j"))
            out.add(COSArray()); out.add(COSInteger.get(0L)); out.add(op("d"))
            out.add(COSFloat(pts[0])); out.add(COSFloat(pts[1])); out.add(op("m"))
            var i = 2
            while (i + 1 < pts.size) {
                out.add(COSFloat(pts[i])); out.add(COSFloat(pts[i + 1])); out.add(op("l"))
                i += 2
            }
            out.add(op("S"))
            out.add(op("Q"))
        }
        return Result(out, changed)
    }

    // Places the image with its (unrotated) lower-left corner at (x, y), w x h points,
    // turned by rotationDeg (the page /Rotate) so it reads upright on a rotated page.
    fun appendImage(
        page: PDPage,
        tokens: List<Any>,
        image: PDImageXObject,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        rotationDeg: Int = 0,
    ): Result {
        val res = resourcesOf(page)
        ensureGs(res, GS_SOLID, 1f, "Normal")
        val name = res.add(image)
        val out = openTokens(tokens, 24)
        out.add(op("q"))
        out.add(COSName.getPDFName(GS_SOLID)); out.add(op("gs"))
        val rot = ((rotationDeg % 360) + 360) % 360
        val ang = Math.toRadians(rot.toDouble())
        val c = Math.cos(ang).toFloat()
        val s = Math.sin(ang).toFloat()
        out.add(COSFloat(w * c)); out.add(COSFloat(w * s))
        out.add(COSFloat(-h * s)); out.add(COSFloat(h * c))
        out.add(COSFloat(x)); out.add(COSFloat(y))
        out.add(op("cm"))
        out.add(name); out.add(op("Do"))
        out.add(op("Q"))
        return Result(out, true)
    }

    // A group that InkBaker wrote: exactly one drawing object plus its graphics-state
    // setup. Deleting the object alone would leave the empty q ... Q shell behind.
    fun isInkGroup(tokens: List<Any>, group: DrawNode): Boolean {
        if (group.kind != NodeKind.GROUP || group.id == 0) return false
        if (group.children.size != 1 || group.children[0].kind == NodeKind.GROUP) return false
        val end = minOf(group.endIndex, tokens.lastIndex)
        var i = group.startIndex
        while (i < end) {
            val t = tokens[i]
            if (t is COSName && (t.name == GS_HIGHLIGHT || t.name == GS_SOLID)) {
                val next = tokens.getOrNull(i + 1)
                if (next is Operator && next.name == "gs") return true
            }
            i++
        }
        return false
    }

    // Ids of the leaves (paths, text, images) that InkBaker wrote.
    fun inkLeafIds(page: ParsedPage): Set<Int> {
        val ids = HashSet<Int>()
        fun walk(node: DrawNode) {
            if (node.kind != NodeKind.GROUP) return
            if (isInkGroup(page.tokens, node)) ids.add(node.children[0].id)
            for (c in node.children) walk(c)
        }
        walk(page.root)
        return ids
    }

    // Vertices of a baked stroke in page space, or null when the node is not a
    // simple m/l polyline.
    fun polyline(tokens: List<Any>, node: DrawNode): FloatArray? {
        val m = node.ctm ?: Affine.IDENTITY
        val out = ArrayList<Float>()
        val operands = ArrayList<Float>()
        var i = node.startIndex
        while (i <= node.endIndex && i < tokens.size) {
            when (val t = tokens[i]) {
                is COSNumber -> operands.add(t.floatValue())
                is Operator -> {
                    if ((t.name == "m" || t.name == "l") && operands.size >= 2) {
                        val x = operands[operands.size - 2]
                        val y = operands[operands.size - 1]
                        out.add(m.mapX(x, y)); out.add(m.mapY(x, y))
                    }
                    operands.clear()
                }
                else -> operands.clear()
            }
            i++
        }
        return if (out.size >= 4) out.toFloatArray() else null
    }

    // Line width set inside an ink group (the operand before its `w`), default 1.
    fun groupLineWidth(tokens: List<Any>, group: DrawNode): Float {
        var i = group.startIndex
        val end = minOf(group.endIndex, tokens.lastIndex)
        while (i <= end) {
            val t = tokens[i]
            if (t is Operator && t.name == "w") {
                val n = tokens.getOrNull(i - 1)
                if (n is COSNumber) return n.floatValue()
            }
            i++
        }
        return 1f
    }

    // Does a stroke (polyline, width) come within `radius` of the eraser path?
    fun eraserHits(stroke: FloatArray, strokeWidth: Float, eraser: FloatArray, radius: Float): Boolean {
        val reach = radius + strokeWidth / 2f
        val ne = eraser.size / 2
        val ns = stroke.size / 2
        if (ne == 0 || ns == 0) return false
        for (j in 0 until ns - 1) {
            val ax = stroke[2 * j]; val ay = stroke[2 * j + 1]
            val bx = stroke[2 * j + 2]; val by = stroke[2 * j + 3]
            if (ne == 1) {
                if (pointSegDist(eraser[0], eraser[1], ax, ay, bx, by) <= reach) return true
                continue
            }
            for (k in 0 until ne - 1) {
                val cx = eraser[2 * k]; val cy = eraser[2 * k + 1]
                val dx = eraser[2 * k + 2]; val dy = eraser[2 * k + 3]
                if (segSegDist(ax, ay, bx, by, cx, cy, dx, dy) <= reach) return true
            }
        }
        if (ns == 1) {
            for (k in 0 until ne) {
                val dx = eraser[2 * k] - stroke[0]; val dy = eraser[2 * k + 1] - stroke[1]
                if (sqrt(dx * dx + dy * dy) <= reach) return true
            }
        }
        return false
    }

    private fun pointSegDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val vx = bx - ax; val vy = by - ay
        val len2 = vx * vx + vy * vy
        val t = if (len2 == 0f) 0f else max(0f, min(1f, ((px - ax) * vx + (py - ay) * vy) / len2))
        val cx = ax + t * vx; val cy = ay + t * vy
        val dx = px - cx; val dy = py - cy
        return sqrt(dx * dx + dy * dy)
    }

    private fun cross(ax: Float, ay: Float, bx: Float, by: Float) = ax * by - ay * bx

    private fun segSegDist(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float,
    ): Float {
        // proper intersection => 0
        val d1 = cross(bx - ax, by - ay, cx - ax, cy - ay)
        val d2 = cross(bx - ax, by - ay, dx - ax, dy - ay)
        val d3 = cross(dx - cx, dy - cy, ax - cx, ay - cy)
        val d4 = cross(dx - cx, dy - cy, bx - cx, by - cy)
        if (d1 * d2 < 0f && d3 * d4 < 0f) return 0f
        return minOf(
            pointSegDist(ax, ay, cx, cy, dx, dy), pointSegDist(bx, by, cx, cy, dx, dy),
            pointSegDist(cx, cy, ax, ay, bx, by), pointSegDist(dx, dy, ax, ay, bx, by),
        )
    }

    internal fun resourcesOf(page: PDPage): PDResources =
        page.resources ?: PDResources().also { page.resources = it }

    // Copies the original tokens and leaves the graphics state at its defaults for
    // whatever is appended next. A stream that changes the CTM outside any q/Q would
    // otherwise leave the new objects transformed, so wrap it; any q left open is
    // closed for the same reason.
    internal fun openTokens(tokens: List<Any>, extra: Int): ArrayList<Any> {
        var depth = 0
        var wrap = false
        for (t in tokens) {
            if (t !is Operator) continue
            when (t.name) {
                "q" -> depth++
                "Q" -> if (depth > 0) depth--
                "cm" -> if (depth == 0) wrap = true
            }
        }
        val out = ArrayList<Any>(tokens.size + extra + 4)
        if (wrap) out.add(op("q"))
        out.addAll(tokens)
        repeat(depth + if (wrap) 1 else 0) { out.add(op("Q")) }
        return out
    }

    internal fun addRgb(out: MutableList<Any>, argb: Int, opName: String) {
        out.add(COSFloat(((argb shr 16) and 0xFF) / 255f))
        out.add(COSFloat(((argb shr 8) and 0xFF) / 255f))
        out.add(COSFloat((argb and 0xFF) / 255f))
        out.add(op(opName))
    }

    // Registers the extended graphics state once per page. Returns true when a new
    // resource was added, which the caller uses to force a full (non-incremental) save.
    internal fun ensureGs(res: PDResources, name: String, alpha: Float, blendMode: String): Boolean {
        val key = COSName.getPDFName(name)
        val existing = try {
            res.getExtGState(key)
        } catch (_: Exception) {
            null
        }
        if (existing != null) return false
        val gs = PDExtendedGraphicsState()
        gs.strokingAlphaConstant = alpha
        gs.nonStrokingAlphaConstant = alpha
        gs.cosObject.setItem(COSName.getPDFName("BM"), COSName.getPDFName(blendMode))
        res.put(key, gs)
        return true
    }

    private fun decimate(p: FloatArray): FloatArray {
        val n = p.size / 2
        if (n <= 2) return p
        val keep = FloatArray(p.size)
        keep[0] = p[0]
        keep[1] = p[1]
        var k = 2
        val min2 = MIN_STEP_PT * MIN_STEP_PT
        for (i in 1 until n - 1) {
            val dx = p[2 * i] - keep[k - 2]
            val dy = p[2 * i + 1] - keep[k - 1]
            if (dx * dx + dy * dy >= min2) {
                keep[k++] = p[2 * i]
                keep[k++] = p[2 * i + 1]
            }
        }
        keep[k++] = p[2 * (n - 1)]
        keep[k++] = p[2 * (n - 1) + 1]
        return keep.copyOf(k)
    }

    internal fun op(name: String): Operator = Operator.getOperator(name)
}
