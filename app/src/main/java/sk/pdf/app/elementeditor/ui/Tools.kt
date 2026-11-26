// Copyright (c) 2026 Shardul Vikram Singh
// Originally from https://github.com/shardulvs/pdfinspector-android (MIT)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: MIT

package sk.pdf.app.elementeditor.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class Dock { BOTTOM, SIDE }

enum class FitMode { NONE, WIDTH, HEIGHT }

// Where the Element tab's Align menu puts the selected element, relative to the page.
enum class ElementAlign { LEFT, CENTER, RIGHT, TOP, MIDDLE, BOTTOM }

// SELECT: one finger pans (or drags the selected element), a tap picks an element.
// Every other tool keeps two-finger pinch/pan and tap-to-select.
//  - HIGHLIGHTER / MARKER: freehand strokes.
//  - ERASER: drag over baked or pending strokes to remove them.
//  - UNDERLINE / STRIKE: drag across text to line it.
//  - RECT / ELLIPSE / LINE / ARROW: drag from one corner/end to the other.
//  - REDACT: drag a box over what is to be removed; the boxes are applied together.
//  - NOTE: tap the page to pin a note. TEXT: tap to type a new text box in place;
//    tap an existing text box to edit it.
enum class InkTool {
    SELECT, HIGHLIGHTER, MARKER, ERASER, UNDERLINE, STRIKE, RECT, ELLIPSE, LINE, ARROW, NOTE, TEXT, REDACT;

    val isShape: Boolean get() = this == RECT || this == ELLIPSE || this == LINE || this == ARROW
    val isMarkup: Boolean get() = this == UNDERLINE || this == STRIKE

    // One finger drags out a gesture (instead of panning) with this tool.
    val drags: Boolean
        get() = this == HIGHLIGHTER || this == MARKER || this == ERASER || isShape || isMarkup || this == REDACT

    // Tools that use the shared line-width slider.
    val hasWidth: Boolean
        get() = this == HIGHLIGHTER || this == MARKER || this == ERASER || isShape

    // Pen colour. Text boxes carry their own formatting bar instead.
    val usesColor: Boolean get() = this != SELECT && this != ERASER && this != NOTE && this != TEXT && this != REDACT
}

// A not-yet-baked stroke in bitmap-pixel space, ready for the canvas to paint.
class InkOverlayStroke(
    val points: List<Offset>,
    val color: Color,
    val widthPx: Float,
    val highlighter: Boolean,
)

// A pinned note, center in bitmap pixels.
class NotePin(val index: Int, val center: Offset)

// A form field widget, in bitmap pixels. index is its position in the page's annotation list.
class FormFieldBox(val index: Int, val rect: androidx.compose.ui.geometry.Rect)

// The polyline for a shape dragged from a to b (any coordinate space; headLen is in
// the same units). Rectangles and ellipses are closed, arrows carry a two-stroke head.
fun shapePolyline(tool: InkTool, a: Offset, b: Offset, headLen: Float): List<Offset> = when (tool) {
    InkTool.LINE -> listOf(a, b)
    InkTool.ARROW -> {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len = sqrt(dx * dx + dy * dy)
        if (len < 1e-3f) {
            listOf(a, b)
        } else {
            val ux = dx / len
            val uy = dy / len
            val head = min(headLen, len * 0.6f)
            val ang = (25.0 * PI / 180.0).toFloat()
            fun wing(sign: Float): Offset {
                val c = cos(ang)
                val s = sin(ang) * sign
                val rx = ux * c - uy * s
                val ry = ux * s + uy * c
                return Offset(b.x - head * rx, b.y - head * ry)
            }
            listOf(a, b, wing(1f), b, wing(-1f))
        }
    }
    InkTool.RECT -> listOf(a, Offset(b.x, a.y), b, Offset(a.x, b.y), a)
    InkTool.ELLIPSE -> {
        val cx = (a.x + b.x) / 2f
        val cy = (a.y + b.y) / 2f
        val rx = kotlin.math.abs(b.x - a.x) / 2f
        val ry = kotlin.math.abs(b.y - a.y) / 2f
        val n = 64
        List(n + 1) { i ->
            val t = (2.0 * PI * i / n).toFloat()
            Offset(cx + rx * cos(t), cy + ry * sin(t))
        }
    }
    else -> listOf(a, b)
}

// Arrow-head length for a given line width, shared by the live preview and the bake.
fun arrowHeadLength(widthPx: Float): Float = max(widthPx * 4f, 24f)
