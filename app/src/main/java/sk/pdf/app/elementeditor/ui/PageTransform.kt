// Copyright (c) 2026 Shardul Vikram Singh
// Originally from https://github.com/shardulvs/pdfinspector-android (MIT)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: MIT

package sk.pdf.app.elementeditor.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import sk.pdf.app.elementeditor.engine.Bounds

// Maps PDF user-space bounds onto the rendered page bitmap (pixels). Rotation
// 0 is exact; 90/180/270 are best-effort and may be slightly off on the canvas
// highlight, but tree selection and deletion never depend on this mapping.
class PageTransform(
    private val cropX: Float,
    private val cropY: Float,
    private val cropW: Float,
    private val cropH: Float,
    private val rotation: Int,
    private val scale: Float,
) {
    // Bitmap pixels per PDF point.
    val pxPerPt: Float get() = scale

    // One user-space point -> bitmap pixel.
    fun toPixel(x: Float, y: Float): Offset {
        val rot = ((rotation % 360) + 360) % 360
        val u = x - cropX
        val v = y - cropY
        val dx: Float
        val dy: Float
        when (rot) {
            90 -> { dx = v; dy = u }
            180 -> { dx = cropW - u; dy = v }
            270 -> { dx = cropH - v; dy = cropW - u }
            else -> { dx = u; dy = cropH - v }
        }
        return Offset(dx * scale, dy * scale)
    }

    // Inverse of toPixel: bitmap pixel -> user-space point.
    fun toPdf(px: Float, py: Float): Offset {
        val rot = ((rotation % 360) + 360) % 360
        val dx = px / scale
        val dy = py / scale
        val u: Float
        val v: Float
        when (rot) {
            90 -> { v = dx; u = dy }
            180 -> { u = cropW - dx; v = dy }
            270 -> { v = cropH - dx; u = cropW - dy }
            else -> { u = dx; v = cropH - dy }
        }
        return Offset(u + cropX, v + cropY)
    }

    fun toRect(b: Bounds): Rect {
        val xs = floatArrayOf(b.minX, b.maxX, b.maxX, b.minX)
        val ys = floatArrayOf(b.minY, b.minY, b.maxY, b.maxY)
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (i in 0..3) {
            val p = toPixel(xs[i], ys[i])
            if (p.x < left) left = p.x
            if (p.y < top) top = p.y
            if (p.x > right) right = p.x
            if (p.y > bottom) bottom = p.y
        }
        return Rect(left, top, right, bottom)
    }
}
