// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

// Plain 2D vector; the editor maths below is kept free of Android/Compose types so it
// can be unit-tested on the JVM.
class Vec(val x: Float, val y: Float) {
    operator fun plus(o: Vec) = Vec(x + o.x, y + o.y)
    operator fun minus(o: Vec) = Vec(x - o.x, y - o.y)
    operator fun times(k: Float) = Vec(x * k, y * k)
    fun dot(o: Vec) = x * o.x + y * o.y
    val length: Float get() = sqrt(x * x + y * y)
}

// An oriented (possibly rotated or mirrored) box: every point o + s*e1 + t*e2 with s,t in
// 0..1. Unlike Bounds it keeps its orientation, so an element that was rotated can still be
// framed, resized along its own axes and rotated again without shearing.
//
// The same class is used in PDF user space (e2 usually points "up") and in bitmap-pixel
// space (y grows downward); the maths does not care which.
class OBox(val o: Vec, val e1: Vec, val e2: Vec) {
    val width: Float get() = e1.length
    val height: Float get() = e2.length
    val center: Vec get() = o + e1 * 0.5f + e2 * 0.5f

    fun at(s: Float, t: Float): Vec = o + e1 * s + e2 * t

    fun corners(): List<Vec> = listOf(at(0f, 0f), at(1f, 0f), at(1f, 1f), at(0f, 1f))

    // Local unit square -> this box, as a PDF matrix [a b c d e f].
    fun matrix(): Affine = Affine(e1.x, e1.y, e2.x, e2.y, o.x, o.y)

    fun translated(d: Vec) = OBox(o + d, e1, e2)

    // Maps the three defining points through a point transform (e.g. PDF space -> pixels).
    fun map(f: (Vec) -> Vec): OBox {
        val p0 = f(o)
        val p1 = f(o + e1)
        val p2 = f(o + e2)
        return OBox(p0, p1 - p0, p2 - p0)
    }

    fun aabb(): Bounds {
        val b = Bounds.empty()
        for (c in corners()) b.include(c.x, c.y)
        return b
    }

    // Is p inside the box, grown by `slop` (same units as the box) on every side?
    fun contains(p: Vec, slop: Float = 0f): Boolean {
        val det = e1.x * e2.y - e1.y * e2.x
        if (abs(det) < 1e-6f) {
            val b = aabb()
            return p.x >= b.minX - slop && p.x <= b.maxX + slop && p.y >= b.minY - slop && p.y <= b.maxY + slop
        }
        val d = p - o
        val s = (d.x * e2.y - d.y * e2.x) / det
        val t = (e1.x * d.y - e1.y * d.x) / det
        val sSlop = slop / max(width, 1e-3f)
        val tSlop = slop / max(height, 1e-3f)
        return s >= -sSlop && s <= 1f + sSlop && t >= -tSlop && t <= 1f + tSlop
    }

    // Same box, grown symmetrically about its centre so neither side is shorter than
    // minLen. Used to place handles on hairlines and tiny shapes where they would overlap.
    fun inflatedToMin(minLen: Float): OBox {
        val w = width
        val h = height
        val k1 = if (w > 1e-6f && w < minLen) minLen / w else 1f
        val k2 = if (h > 1e-6f && h < minLen) minLen / h else 1f
        if (k1 == 1f && k2 == 1f) return this
        val c = center
        val n1 = e1 * k1
        val n2 = e2 * k2
        return OBox(c - n1 * 0.5f - n2 * 0.5f, n1, n2)
    }

    companion object {
        fun ofBounds(b: Bounds) = OBox(Vec(b.minX, b.minY), Vec(b.width, 0f), Vec(0f, b.height))

        // The box a local-space rectangle covers after the CTM, i.e. the true (rotated)
        // outline of a path or image rather than its axis-aligned bounds.
        fun ofLocal(ctm: Affine, minX: Float, minY: Float, maxX: Float, maxY: Float): OBox {
            var x0 = minX
            var x1 = maxX
            var y0 = minY
            var y1 = maxY
            // never thinner than half a point on the page, whatever the CTM scale
            val sx = sqrt(ctm.a * ctm.a + ctm.b * ctm.b)
            val sy = sqrt(ctm.c * ctm.c + ctm.d * ctm.d)
            val minX2 = if (sx > 1e-9f) MIN_PAGE / sx else MIN_PAGE
            val minY2 = if (sy > 1e-9f) MIN_PAGE / sy else MIN_PAGE
            if (x1 - x0 < minX2) { val c = (x0 + x1) / 2f; x0 = c - minX2 / 2f; x1 = c + minX2 / 2f }
            if (y1 - y0 < minY2) { val c = (y0 + y1) / 2f; y0 = c - minY2 / 2f; y1 = c + minY2 / 2f }
            val o = Vec(ctm.mapX(x0, y0), ctm.mapY(x0, y0))
            val p1 = Vec(ctm.mapX(x1, y0), ctm.mapY(x1, y0))
            val p2 = Vec(ctm.mapX(x0, y1), ctm.mapY(x0, y1))
            return OBox(o, p1 - o, p2 - o)
        }

        // Tight box around points (interleaved x,y) measured along a direction: e1 lies on
        // angleRad, e2 is 90 degrees to its left. For text this follows the baseline.
        fun ofPoints(pts: FloatArray, count: Int, angleRad: Float): OBox? {
            if (count <= 0) return null
            val ux = cos(angleRad)
            val uy = sin(angleRad)
            var s0 = Float.MAX_VALUE
            var s1 = -Float.MAX_VALUE
            var t0 = Float.MAX_VALUE
            var t1 = -Float.MAX_VALUE
            for (i in 0 until count) {
                val x = pts[2 * i]
                val y = pts[2 * i + 1]
                val s = x * ux + y * uy
                val t = -x * uy + y * ux
                if (s < s0) s0 = s
                if (s > s1) s1 = s
                if (t < t0) t0 = t
                if (t > t1) t1 = t
            }
            val o = Vec(s0 * ux - t0 * uy, s0 * uy + t0 * ux)
            return OBox(o, Vec((s1 - s0) * ux, (s1 - s0) * uy), Vec(-(t1 - t0) * uy, (t1 - t0) * ux))
        }

        private const val MIN_PAGE = 0.5f
    }
}

enum class HandleKind { CORNER, EDGE, ROTATE }

// A grab point on a box, in the box's own (s, t) coordinates: (0,0) is o, (1,1) the far
// corner, (0.5, 0) the middle of an edge.
class Handle(val hs: Float, val ht: Float, val kind: HandleKind) {
    companion object {
        val CORNERS = listOf(
            Handle(0f, 0f, HandleKind.CORNER), Handle(1f, 0f, HandleKind.CORNER),
            Handle(1f, 1f, HandleKind.CORNER), Handle(0f, 1f, HandleKind.CORNER),
        )
        val EDGES = listOf(
            Handle(0.5f, 0f, HandleKind.EDGE), Handle(1f, 0.5f, HandleKind.EDGE),
            Handle(0.5f, 1f, HandleKind.EDGE), Handle(0f, 0.5f, HandleKind.EDGE),
        )
        val LEFT_MID = Handle(0f, 0.5f, HandleKind.EDGE)
        val RIGHT_MID = Handle(1f, 0.5f, HandleKind.EDGE)
        val ROTATE = Handle(0.5f, 0.5f, HandleKind.ROTATE)
    }
}

object FrameOps {

    // Where the rotate knob sits: `gap` beyond the middle of whichever edge is highest on
    // screen (smallest y), so it never ends up underneath the box.
    fun rotateKnob(box: OBox, gap: Float): Vec {
        val c = box.center
        var best = box.at(0.5f, 1f)
        for (m in listOf(box.at(0.5f, 0f), box.at(0.5f, 1f), box.at(0f, 0.5f), box.at(1f, 0.5f))) {
            if (m.y < best.y) best = m
        }
        val out = best - c
        val len = out.length
        return if (len < 1e-6f) Vec(best.x, best.y - gap) else best + out * (gap / len)
    }

    fun handlePoint(box: OBox, h: Handle): Vec = box.at(h.hs, h.ht)

    // Drags handle h by `delta`; the opposite corner / edge stays put. Scaling happens along
    // the box's own axes, so a rotated box stays rotated. lockAspect makes corners scale
    // uniformly. Sides never get shorter than minLen and never flip.
    fun resize(box: OBox, h: Handle, delta: Vec, lockAspect: Boolean, minLen: Float): OBox {
        val det = box.e1.x * box.e2.y - box.e1.y * box.e2.x
        if (abs(det) < 1e-6f) return box
        val sx = 2f * h.hs - 1f
        val sy = 2f * h.ht - 1f
        val anchor = box.at(1f - h.hs, 1f - h.ht)
        val d = box.at(h.hs, h.ht) + delta - anchor
        // d expressed in the (e1, e2) basis
        val alpha = (d.x * box.e2.y - d.y * box.e2.x) / det
        val beta = (box.e1.x * d.y - box.e1.y * d.x) / det
        var k1 = if (sx != 0f) alpha / sx else 1f
        var k2 = if (sy != 0f) beta / sy else 1f
        if (lockAspect && h.kind == HandleKind.CORNER) {
            val diag = box.e1 * sx + box.e2 * sy
            val dl = diag.dot(diag)
            val k = if (dl > 1e-9f) d.dot(diag) / dl else 1f
            k1 = k
            k2 = k
        }
        val w = box.width
        val hgt = box.height
        if (sx != 0f) k1 = max(k1, if (w > 1e-6f) minLen / w else 1f)
        if (sy != 0f) k2 = max(k2, if (hgt > 1e-6f) minLen / hgt else 1f)
        if (lockAspect && h.kind == HandleKind.CORNER) {
            val k = max(k1, k2)
            k1 = k
            k2 = k
        }
        val n1 = box.e1 * k1
        val n2 = box.e2 * k2
        return OBox(anchor - n1 * (1f - h.hs) - n2 * (1f - h.ht), n1, n2)
    }

    fun rotate(box: OBox, pivot: Vec, angleRad: Float): OBox {
        val c = cos(angleRad)
        val s = sin(angleRad)
        fun rot(v: Vec) = Vec(v.x * c - v.y * s, v.x * s + v.y * c)
        return OBox(pivot + rot(box.o - pivot), rot(box.e1), rot(box.e2))
    }

    // Direction of the box's first axis, in degrees.
    fun angleDeg(box: OBox): Float = (atan2(box.e1.y, box.e1.x) * 180.0 / PI).toFloat()

    // Nudges a rotation of `deltaRad` so the box ends up on a multiple of stepDeg when it is
    // within tolDeg of one, which makes upright and right angles easy to hit by finger.
    fun snapRotation(box: OBox, deltaRad: Float, stepDeg: Float = 15f, tolDeg: Float = 4f): Float {
        if (box.width < 1e-6f) return deltaRad
        val target = angleDeg(box) + (deltaRad * 180.0 / PI).toFloat()
        val nearest = round(target / stepDeg) * stepDeg
        if (abs(target - nearest) > tolDeg) return deltaRad
        return deltaRad + ((nearest - target) * PI / 180.0).toFloat()
    }

    // The page-space transform that carries `from` onto `to` (what the content stream needs).
    fun transformBetween(from: OBox, to: OBox): Affine? {
        val inv = from.matrix().inverse() ?: return null
        return inv.then(to.matrix())
    }

    // Rotation of the pointer around the pivot between two positions, in radians.
    fun sweep(pivot: Vec, from: Vec, to: Vec): Float {
        val a0 = atan2(from.y - pivot.y, from.x - pivot.x)
        val a1 = atan2(to.y - pivot.y, to.x - pivot.x)
        var d = a1 - a0
        while (d > PI) d -= (2 * PI).toFloat()
        while (d < -PI) d += (2 * PI).toFloat()
        return d
    }

    // Closest handle to p within `reach`, or null. On a tie the later entry wins, so list the
    // rotate knob last.
    fun hit(handles: List<Pair<Handle, Vec>>, p: Vec, reach: Float): Handle? {
        var best: Handle? = null
        var bestD = reach
        for ((h, pos) in handles) {
            val d = (pos - p).length
            if (d <= bestD) {
                bestD = d
                best = h
            }
        }
        return best
    }
}
