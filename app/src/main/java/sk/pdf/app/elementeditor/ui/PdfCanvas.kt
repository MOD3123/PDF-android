// Copyright (c) 2026 Shardul Vikram Singh
// Originally from https://github.com/shardulvs/pdfinspector-android (MIT)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: MIT

package sk.pdf.app.elementeditor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import sk.pdf.app.elementeditor.engine.FrameOps
import sk.pdf.app.elementeditor.engine.Guide
import sk.pdf.app.elementeditor.engine.Guides
import sk.pdf.app.elementeditor.engine.Handle
import sk.pdf.app.elementeditor.engine.HandleKind
import sk.pdf.app.elementeditor.engine.OBox
import sk.pdf.app.elementeditor.engine.PxBox
import sk.pdf.app.elementeditor.engine.TextSnap
import sk.pdf.app.elementeditor.engine.Vec

data class LeafRect(val id: Int, val rect: Rect)

// The selected element as the canvas frames it, in bitmap pixels: its (possibly rotated)
// outline plus which grab points to offer. An empty handle list means move only.
class SelectionUi(
    val frame: OBox,
    val handles: List<Handle>,
    val rotatable: Boolean,
    // Corners scale uniformly (images, text) instead of freely (shapes).
    val lockCorners: Boolean,
)

// What a drag in progress would do: the element's frame right now, the alignment lines
// that are snapping it, and (while rotating) the angle to show.
private class LiveEdit(val box: OBox, val guides: List<Guide>, val angleDeg: Float?)

private data class SharpTile(val image: ImageBitmap, val src: Rect)

private const val MIN_SCALE = 0.1f
private const val MAX_SCALE = 12f
private const val SIDE_SLACK = 0.25f
private const val MAX_TILE_PX = 4096
private const val SETTLE_MS = 150L
private const val INK_HIGHLIGHT_ALPHA = 0.35f

@Composable
fun PdfCanvas(
    bitmap: ImageBitmap,
    pageIndex: Int,
    scaleState: MutableState<Float>,
    offsetState: MutableState<Offset>,
    leaves: List<LeafRect>,
    selectedRect: Rect?,
    highlightColor: Color,
    backdropColor: Color,
    runBoxes: List<LeafRect>,
    // One frame per block of text (see paragraphFrames); each id is a run inside the block.
    paragraphBoxes: List<LeafRect> = emptyList(),
    editingRunId: Int?,
    textBoxColor: Color,
    onEditRun: (Int) -> Unit,
    debugRows: List<Pair<String, String>> = emptyList(),
    fitMode: FitMode,
    onUserTransform: () -> Unit,
    onSelect: (Int?) -> Unit,
    selectedId: Int? = null,
    inkTool: InkTool = InkTool.SELECT,
    inkColor: Color = Color.Yellow,
    inkWidthPx: Float = 0f,
    inkStrokes: List<InkOverlayStroke> = emptyList(),
    inkLeafIds: Set<Int> = emptySet(),
    onInkStroke: (List<Offset>) -> Unit = {},
    notes: List<NotePin> = emptyList(),
    notePinMinRadiusPx: Float = 0f,
    onNoteTap: (Int) -> Unit = {},
    // Form fields are annotations, so they are not in `leaves`; with the Select tool they
    // are framed and a tap on one reports its annotation index.
    formFields: List<FormFieldBox> = emptyList(),
    focusedFormField: Int? = null,
    onFormFieldTap: (Int) -> Unit = {},
    onPlace: (Offset) -> Unit = {},
    movable: Boolean = false,
    onMoveElement: (Offset) -> Unit = {},
    selection: SelectionUi? = null,
    onTransformElement: (from: OBox, to: OBox) -> Unit = { _, _ -> },
    onViewportChange: (center: Offset, visibleWidthPx: Float) -> Unit = { _, _ -> },
    textBoxLeafIds: Set<Int> = emptySet(),
    // Find-in-document matches on this page, in bitmap pixels; the flag marks the one the
    // search arrows are currently on.
    searchRects: List<Pair<Rect, Boolean>> = emptyList(),
    // Areas marked for redaction on this page, in bitmap pixels.
    redactRects: List<Rect> = emptyList(),
    onEditTextBox: (Int) -> Unit = {},
    textEditing: Boolean = false,
    onTextOutsideTap: () -> Unit = {},
    renderTile: (suspend (pageIndex: Int, src: Rect, outW: Int, outH: Int) -> ImageBitmap?)? = null,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val viewportW = constraints.maxWidth.toFloat()
        val viewportH = constraints.maxHeight.toFloat()

        // Hoisted by the caller so zoom/pan survive the canvas moving between the
        // docked and transparent layout branches.
        var scale by scaleState
        var offset by offsetState
        var sharpTile by remember { mutableStateOf<SharpTile?>(null) }

        // The stroke being drawn right now, in bitmap-pixel space.
        val liveStroke = remember { mutableStateListOf<Offset>() }
        val currentOnInkStroke by rememberUpdatedState(onInkStroke)
        val currentOnMove by rememberUpdatedState(onMoveElement)
        val currentOnTransform by rememberUpdatedState(onTransformElement)
        val currentOnViewport by rememberUpdatedState(onViewportChange)
        val drawing = inkTool.drags
        // The selected element mid-drag (move, resize or rotate), in bitmap pixels.
        var live by remember { mutableStateOf<LiveEdit?>(null) }
        // Frozen at the drag's landing spot the instant the finger lifts, and shown in its
        // place: the real edit is applied and re-rendered in the background (no blocking
        // spinner any more), so without this the element would flash back to its old,
        // unedited position for a moment. Cleared the instant the fresh bitmap lands, or
        // after a short timeout if the edit was rejected and no new bitmap is coming.
        var committing by remember { mutableStateOf<LiveEdit?>(null) }
        LaunchedEffect(bitmap) { committing = null }
        LaunchedEffect(committing) {
            if (committing != null) {
                delay(4000)
                committing = null
            }
        }
        val pageBox = remember(bitmap) { PxBox(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()) }
        // Edges and centres the dragged element snaps to: the other elements on the page.
        val snapTargets = remember(leaves, selectedId, pageBox) {
            Guides.targetsFor(
                leaves.filter { it.id != selectedId }
                    .map { PxBox(it.rect.left, it.rect.top, it.rect.right, it.rect.bottom) },
                pageBox,
            )
        }
        val runSnapBoxes = remember(runBoxes) {
            runBoxes.map { PxBox(it.rect.left, it.rect.top, it.rect.right, it.rect.bottom) }
        }
        val ghostBitmap = remember(bitmap) { bitmap.asAndroidBitmap() }
        val ghostPaint = remember {
            android.graphics.Paint().apply {
                alpha = 210
                isFilterBitmap = true
            }
        }
        val badgeBg = remember {
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6202020.toInt() }
        }
        val badgeText = remember {
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textAlign = android.graphics.Paint.Align.CENTER
            }
        }

        var showDebug by remember { mutableStateOf(false) }
        var mem by remember { mutableStateOf(MemStats(0, 0, 0)) }
        LaunchedEffect(showDebug) {
            while (showDebug) {
                mem = readMemStats()
                delay(1000)
            }
        }

        // Keeps the page reachable while still letting it move freely sideways: when it is
        // narrower than the viewport it is centered by default but can be dragged left/right
        // by up to SIDE_SLACK of the viewport width; when it is wider it can be dragged
        // past its own edges by the same slack. Vertically it stays clamped to the page.
        fun clampOffset(off: Offset, sc: Float): Offset {
            val contentW = bitmap.width * sc
            val contentH = bitmap.height * sc
            val slack = viewportW * SIDE_SLACK
            val x = if (contentW <= viewportW) {
                val centered = (viewportW - contentW) / 2f
                val room = centered + slack
                off.x.coerceIn(centered - room, centered + room)
            } else {
                off.x.coerceIn(viewportW - contentW - slack, slack)
            }
            val y = if (contentH <= viewportH) {
                (viewportH - contentH) / 2f
            } else {
                off.y.coerceIn(viewportH - contentH, 0f)
            }
            return Offset(x, y)
        }

        fun fitWidth() {
            if (viewportW > 0f && bitmap.width > 0) {
                val s = viewportW / bitmap.width
                scale = s
                offset = Offset(0f, ((viewportH - bitmap.height * s) / 2f).coerceAtLeast(0f))
            }
        }

        fun fitHeight() {
            if (viewportH > 0f && bitmap.height > 0) {
                val s = viewportH / bitmap.height
                scale = s
                offset = Offset(((viewportW - bitmap.width * s) / 2f).coerceAtLeast(0f), 0f)
            }
        }

        // Global zoom: kept across pages; only re-fit while a fit mode is active.
        LaunchedEffect(bitmap, viewportW, viewportH, fitMode) {
            when (fitMode) {
                FitMode.WIDTH -> fitWidth()
                FitMode.HEIGHT -> fitHeight()
                FitMode.NONE -> Unit
            }
        }

        // Tells the caller which part of the page is on screen once zoom/pan settles.
        LaunchedEffect(bitmap, viewportW, viewportH) {
            snapshotFlow { scale to offset }.collectLatest { (sc, off) ->
                delay(120)
                if (sc <= 0f || viewportW <= 0f) return@collectLatest
                val cx = ((viewportW / 2f - off.x) / sc).coerceIn(0f, bitmap.width.toFloat())
                val cy = ((viewportH / 2f - off.y) / sc).coerceIn(0f, bitmap.height.toFloat())
                currentOnViewport(Offset(cx, cy), (viewportW / sc).coerceAtMost(bitmap.width.toFloat()))
            }
        }

        // Once a zoom/pan settles, re-render the visible window crisply. The base
        // bitmap (interpolated, soft) shows during the gesture; the tile replaces
        // it on the same page rect the instant it lands.
        if (renderTile != null) {
            LaunchedEffect(bitmap, pageIndex, viewportW, viewportH) {
                sharpTile = null
                snapshotFlow { scale to offset }.collectLatest { (sc, off) ->
                    if (sc <= 1f) {
                        sharpTile = null
                        return@collectLatest
                    }
                    delay(SETTLE_MS)
                    val w = bitmap.width.toFloat()
                    val h = bitmap.height.toFloat()
                    val left = ((0f - off.x) / sc).coerceIn(0f, w)
                    val top = ((0f - off.y) / sc).coerceIn(0f, h)
                    val right = ((viewportW - off.x) / sc).coerceIn(0f, w)
                    val bottom = ((viewportH - off.y) / sc).coerceIn(0f, h)
                    if (right - left < 1f || bottom - top < 1f) return@collectLatest
                    val outW = ((right - left) * sc).roundToInt().coerceIn(1, MAX_TILE_PX)
                    val outH = ((bottom - top) * sc).roundToInt().coerceIn(1, MAX_TILE_PX)
                    val src = Rect(left, top, right, bottom)
                    renderTile(pageIndex, src, outW, outH)?.let { sharpTile = SharpTile(it, src) }
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .fourFingerTap {
                    showDebug = !showDebug
                    android.util.Log.d("DebugHud", "toggle=$showDebug")
                }
                .pointerInput(bitmap, drawing, inkTool, movable, selection) {
                    if (!drawing) {
                        val ownReach = HANDLE_REACH_DP.dp.toPx()
                        val ownBodyReach = 12.dp.toPx()
                        val ownMinSide = HANDLE_MIN_SIDE_DP.dp.toPx()
                        val ownKnobGap = KNOB_GAP_DP.dp.toPx()
                        awaitEachGesture {
                            val first = awaitFirstDown(requireUnconsumed = false)
                            // A finger that lands on the selected element (its body or a
                            // handle) belongs to the move/resize handler below, so one finger
                            // there must not also pan the page. Two fingers still pan/zoom.
                            val sel = selection
                            val ownedBySelection = if (sel != null && movable && inkTool == InkTool.SELECT) {
                                val start = Vec((first.position.x - offset.x) / scale, (first.position.y - offset.y) / scale)
                                val grabPoints = handleLayout(sel.frame, sel, scale, ownMinSide, ownKnobGap)
                                FrameOps.hit(grabPoints, start, ownReach / scale) != null ||
                                        sel.frame.contains(start, ownBodyReach / scale)
                            } else {
                                false
                            }
                            // The canvas is a single page (pages are picked from the grid),
                            // so a one-finger drag always pans it - sideways as well as up
                            // and down - and two fingers pan and pinch-zoom.
                            do {
                                val event = awaitPointerEvent()
                                val multiTouch = event.changes.count { it.pressed } >= 2
                                if (!multiTouch && (ownedBySelection || event.changes.any { it.isConsumed })) {
                                    continue
                                }
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                if (zoom != 1f || pan != Offset.Zero) {
                                    onUserTransform()
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    val newScale = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                                    val newOffset = centroid - (centroid - offset) * (newScale / scale) + pan
                                    offset = clampOffset(newOffset, newScale)
                                    scale = newScale
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } while (event.changes.any { it.pressed })
                        }
                    } else {
                        // Drawing tool: one finger draws, two fingers pinch/pan. A press
                        // that never leaves the touch slop is not consumed, so the tap
                        // handler below still selects elements while a pen is active.
                        val slop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var inking = false
                            var transforming = false
                            do {
                                val event = awaitPointerEvent()
                                val pressedCount = event.changes.count { it.pressed }
                                if (!transforming && pressedCount >= 2) {
                                    transforming = true
                                    if (inking) {
                                        inking = false
                                        liveStroke.clear()
                                    }
                                }
                                if (transforming) {
                                    val zoom = event.calculateZoom()
                                    val pan = event.calculatePan()
                                    if (zoom != 1f || pan != Offset.Zero) {
                                        val centroid = event.calculateCentroid(useCurrent = false)
                                        onUserTransform()
                                        val newScale = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                                        val newOffset = centroid - (centroid - offset) * (newScale / scale) + pan
                                        offset = clampOffset(newOffset, newScale)
                                        scale = newScale
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                } else {
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.pressed) {
                                        val here = Offset(
                                            (change.position.x - offset.x) / scale,
                                            (change.position.y - offset.y) / scale,
                                        )
                                        if (!inking) {
                                            if ((change.position - down.position).getDistance() > slop) {
                                                inking = true
                                                liveStroke.clear()
                                                liveStroke.add(
                                                    Offset(
                                                        (down.position.x - offset.x) / scale,
                                                        (down.position.y - offset.y) / scale,
                                                    ),
                                                )
                                                liveStroke.add(here)
                                                change.consume()
                                            }
                                        } else {
                                            if (inkTool.isShape || inkTool == InkTool.REDACT) liveStroke[1] = here else liveStroke.add(here)
                                            change.consume()
                                        }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                            if (inking && liveStroke.size >= 2) currentOnInkStroke(liveStroke.toList())
                            liveStroke.clear()
                        }
                    }
                }
                .pointerInput(bitmap, inkTool, movable, selection, snapTargets, pageBox) {
                    // Work on the selected element with the Select tool: a handle resizes or
                    // rotates it, its body moves it. Only a press that lands on the element
                    // starts anything. Consumes the drag so the pan handler above and the
                    // tap handler below stand down.
                    val sel = selection
                    if (inkTool != InkTool.SELECT || !movable || sel == null) return@pointerInput
                    val slop = viewConfiguration.touchSlop
                    val handleReach = HANDLE_REACH_DP.dp.toPx()
                    val bodyReach = 12.dp.toPx()
                    val snapReach = 6.dp.toPx()
                    val minSidePx = HANDLE_MIN_SIDE_DP.dp.toPx()
                    val knobGapPx = KNOB_GAP_DP.dp.toPx()
                    val minLenPx = 4.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = Vec((down.position.x - offset.x) / scale, (down.position.y - offset.y) / scale)
                        val handles = handleLayout(sel.frame, sel, scale, minSidePx, knobGapPx)
                        val grabbed = FrameOps.hit(handles, start, handleReach / scale)
                        if (grabbed == null && !sel.frame.contains(start, bodyReach / scale)) return@awaitEachGesture
                        var moving = false
                        var cancelled = false
                        var edit: LiveEdit? = null
                        do {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } >= 2) {
                                cancelled = true
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.pressed) {
                                if (!moving && (change.position - down.position).getDistance() > slop) moving = true
                                if (moving) {
                                    val here = Vec(
                                        (change.position.x - offset.x) / scale,
                                        (change.position.y - offset.y) / scale,
                                    )
                                    edit = dragEdit(sel, grabbed, start, here, snapTargets, pageBox, snapReach / scale, minLenPx / scale)
                                    live = edit
                                    change.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })
                        val result = edit
                        // Keep showing where it landed until the real edit lands too.
                        committing = if (moving && !cancelled) live else null
                        live = null
                        if (moving && !cancelled && result != null) {
                            if (grabbed == null) {
                                currentOnMove(Offset(result.box.o.x - sel.frame.o.x, result.box.o.y - sel.frame.o.y))
                            } else {
                                currentOnTransform(sel.frame, result.box)
                            }
                        }
                    }
                }
                .pointerInput(bitmap, leaves, runBoxes, paragraphBoxes, inkLeafIds, selectedId, notes, formFields, inkTool, textBoxLeafIds, textEditing, selection) {
                    detectTapGestures(
                        // Hold on any element to select it (then drag to move it): the way
                        // to pick up existing text, which a plain tap edits instead.
                        onLongPress = { press ->
                            if (!textEditing) {
                                val at = Offset((press.x - offset.x) / scale, (press.y - offset.y) / scale)
                                leaves.lastOrNull { it.rect.contains(at) }?.let { onSelect(it.id) }
                            }
                        },
                    ) { tap ->
                        val point = Offset((tap.x - offset.x) / scale, (tap.y - offset.y) / scale)
                        // A box is being typed: a tap anywhere else finishes it.
                        if (textEditing) {
                            onTextOutsideTap()
                            return@detectTapGestures
                        }
                        // A tap on a handle of the selected element is not a tap on the page
                        // behind it.
                        val sel = selection
                        if (sel != null && inkTool == InkTool.SELECT) {
                            val grabPoints = handleLayout(
                                sel.frame, sel, scale, HANDLE_MIN_SIDE_DP.dp.toPx(), KNOB_GAP_DP.dp.toPx(),
                            )
                            if (FrameOps.hit(grabPoints, Vec(point.x, point.y), HANDLE_REACH_DP.dp.toPx() / scale) != null) {
                                return@detectTapGestures
                            }
                        }
                        // Pinned notes first; then, with Note / Text, a tap places a new one.
                        val pinReach = max(22.dp.toPx() / scale, notePinMinRadiusPx)
                        val pin = notes.lastOrNull { (it.center - point).getDistance() <= pinReach }
                        if (pin != null) {
                            onNoteTap(pin.index)
                            return@detectTapGestures
                        }
                        // A form field sits on top of the page, so with the Select tool it gets
                        // the tap before anything underneath it.
                        if (inkTool == InkTool.SELECT && formFields.isNotEmpty()) {
                            val minField = 28.dp.toPx() / scale
                            val field = formFields.lastOrNull { it.rect.withMinSide(minField).contains(point) }
                            if (field != null) {
                                onFormFieldTap(field.index)
                                return@detectTapGestures
                            }
                        }
                        // Our own text boxes: with the Text tool a tap edits; otherwise the first
                        // tap selects (drag to move) and a tap on the selected box edits.
                        val box = if (textBoxLeafIds.isEmpty()) null else leaves.lastOrNull {
                            it.id in textBoxLeafIds && it.rect.withMinSide(28.dp.toPx() / scale).contains(point)
                        }
                        if (box != null) {
                            if (inkTool == InkTool.TEXT || box.id == selectedId) onEditTextBox(box.id) else onSelect(box.id)
                            return@detectTapGestures
                        }
                        // Text tool on the PDF's own text edits that paragraph; between lines
                        // is forgiven a little so a tap next to text does not start a new box.
                        if (inkTool == InkTool.TEXT) {
                            val block = paragraphBoxes.lastOrNull { it.rect.contains(point) }
                            if (block != null) {
                                onEditRun(block.id)
                                return@detectTapGestures
                            }
                            val run = runBoxes.lastOrNull {
                                val r = it.rect
                                Rect(r.left, r.top - r.height * 0.15f, r.right, r.bottom + r.height * 0.15f).contains(point)
                            }
                            if (run != null) {
                                onEditRun(run.id)
                                return@detectTapGestures
                            }
                        }
                        if (inkTool == InkTool.NOTE || inkTool == InkTool.TEXT) {
                            onPlace(point)
                            return@detectTapGestures
                        }
                        // Baked ink is usually laid over text, so give it the first tap
                        // (with a finger-sized target); a second tap on the already
                        // selected stroke falls through to the text underneath.
                        val minInkSide = 28.dp.toPx() / scale
                        val ink = if (inkLeafIds.isEmpty()) null else leaves.lastOrNull {
                            it.id in inkLeafIds && it.id != selectedId &&
                                    it.rect.withMinSide(minInkSide).contains(point)
                        }
                        if (ink != null) {
                            onSelect(ink.id)
                            return@detectTapGestures
                        }
                        val block = paragraphBoxes.lastOrNull { it.rect.contains(point) }
                        val run = block ?: runBoxes.lastOrNull { it.rect.contains(point) }
                        if (run != null) {
                            onEditRun(run.id)
                        } else {
                            val hit = leaves.lastOrNull { it.rect.contains(point) }
                            onSelect(hit?.id)
                        }
                    }
                },
        ) {
            drawRect(color = backdropColor, size = size)
            withTransform({
                translate(offset.x, offset.y)
                scale(scale, scale, pivot = Offset.Zero)
            }) {
                drawImage(image = bitmap, topLeft = Offset.Zero)
                sharpTile?.let { tile ->
                    val img = tile.image
                    withTransform({
                        translate(tile.src.left, tile.src.top)
                        scale(
                            tile.src.width / img.width.toFloat(),
                            tile.src.height / img.height.toFloat(),
                            pivot = Offset.Zero,
                        )
                    }) {
                        drawImage(
                            image = img,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(img.width, img.height),
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(img.width, img.height),
                            filterQuality = FilterQuality.High,
                        )
                    }
                }
                // Search matches sit under the editing frames so they never hide a handle.
                for ((r, current) in searchRects) {
                    val pad = 1.5f
                    val tl = Offset(r.left - pad, r.top - pad)
                    val sz = Size(r.width + 2 * pad, r.height + 2 * pad)
                    if (current) {
                        drawRect(color = Color(0xFFFF9800).copy(alpha = 0.5f), topLeft = tl, size = sz)
                        drawRect(
                            color = Color(0xFFE65100), topLeft = tl, size = sz,
                            style = Stroke(width = (2f / scale).coerceAtLeast(0.6f)),
                        )
                    } else {
                        drawRect(color = Color(0xFFFFEB3B).copy(alpha = 0.45f), topLeft = tl, size = sz)
                    }
                }
                for (r in redactRects) {
                    drawRect(color = Color(0xFFD50000).copy(alpha = 0.28f), topLeft = r.topLeft, size = r.size)
                    drawRect(
                        color = Color(0xFFD50000), topLeft = r.topLeft, size = r.size,
                        style = Stroke(width = (2f / scale).coerceAtLeast(0.6f)),
                    )
                }
                // Frames around form fields (Select only), so it is visible they can be picked.
                if (inkTool == InkTool.SELECT && !textEditing && formFields.isNotEmpty()) {
                    val fieldDash = PathEffect.dashPathEffect(floatArrayOf(5f / scale, 3f / scale))
                    for (f in formFields) {
                        val focused = f.index == focusedFormField
                        if (focused) {
                            drawRect(color = Color(0xFFE65100).copy(alpha = 0.22f), topLeft = f.rect.topLeft, size = f.rect.size)
                        }
                        drawRect(
                            color = if (focused) Color(0xFFE65100) else Color(0xFF1565C0),
                            topLeft = f.rect.topLeft,
                            size = f.rect.size,
                            style = Stroke(
                                width = ((if (focused) 2.5f else 1.5f) / scale).coerceAtLeast(0.5f),
                                pathEffect = if (focused) null else fieldDash,
                            ),
                        )
                    }
                }
                val runStroke = (1f / scale).coerceAtLeast(0.4f)
                // Dotted frames around every block of text, like Acrobat's edit mode: shown
                // with the tools that edit text, hidden for drawing tools and while a box is open.
                if ((inkTool == InkTool.SELECT || inkTool == InkTool.TEXT) && !textEditing) {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4f / scale, 3f / scale))
                    for (pb in paragraphBoxes) {
                        if (pb.id == editingRunId) continue
                        drawRect(color = textBoxColor.copy(alpha = 0.04f), topLeft = pb.rect.topLeft, size = pb.rect.size)
                        drawRect(
                            color = textBoxColor.copy(alpha = 0.7f),
                            topLeft = pb.rect.topLeft,
                            size = pb.rect.size,
                            style = Stroke(width = runStroke, pathEffect = dash),
                        )
                    }
                }
                val editNow = live ?: committing
                val selUi = selection
                if (textEditing) {
                    // No frame / tint on the element while its text is being typed.
                } else if (selUi != null) {
                    // The outline follows the element's own orientation; handles ride on it.
                    val shown = editNow?.box ?: selUi.frame
                    drawFrame(shown, highlightColor, 2f / scale)
                    drawHandles(shown, selUi, scale, highlightColor)
                } else {
                    selectedRect?.let { r ->
                        drawRect(color = highlightColor.copy(alpha = 0.18f), topLeft = r.topLeft, size = r.size)
                        drawRect(
                            color = highlightColor,
                            topLeft = r.topLeft,
                            size = r.size,
                            style = Stroke(width = 2f / scale),
                        )
                    }
                }
                for (stroke in inkStrokes) {
                    drawInk(stroke.points, stroke.color, stroke.widthPx, stroke.highlighter)
                }
                if (liveStroke.isNotEmpty()) {
                    when {
                        inkTool == InkTool.REDACT ->
                            if (liveStroke.size >= 2) {
                                drawInk(
                                    shapePolyline(InkTool.RECT, liveStroke[0], liveStroke[1], 0f),
                                    Color(0xFFD50000), (2f / scale).coerceAtLeast(0.6f), false,
                                )
                            }
                        inkTool.isShape ->
                            if (liveStroke.size >= 2) {
                                drawInk(
                                    shapePolyline(inkTool, liveStroke[0], liveStroke[1], arrowHeadLength(inkWidthPx)),
                                    inkColor, inkWidthPx, false,
                                )
                            }
                        inkTool == InkTool.ERASER -> drawInk(liveStroke, Color(0x66888888), inkWidthPx * 2f, false)
                        inkTool.isMarkup -> drawInk(liveStroke, inkColor.copy(alpha = 0.6f), max(2f, 2.dp.toPx() / scale), false)
                        inkTool == InkTool.HIGHLIGHTER -> drawHighlightPreview(liveStroke, runSnapBoxes, inkColor, inkWidthPx)
                        else -> drawInk(liveStroke, inkColor, inkWidthPx, false)
                    }
                }
                // Ghost of the element being dragged, resized or rotated: its pixels carried
                // by the same transform the edit will write, plus the alignment lines.
                val edit = live
                if (edit != null && selUi != null) {
                    val hull = selUi.frame.aabb()
                    val gl = hull.minX.coerceIn(0f, bitmap.width.toFloat()).toInt()
                    val gt = hull.minY.coerceIn(0f, bitmap.height.toFloat()).toInt()
                    val gr = hull.maxX.coerceIn(0f, bitmap.width.toFloat()).toInt()
                    val gb = hull.maxY.coerceIn(0f, bitmap.height.toFloat()).toInt()
                    val m = FrameOps.transformBetween(selUi.frame, edit.box)
                    if (m != null && gr > gl && gb > gt) {
                        val src = android.graphics.Rect(gl, gt, gr, gb)
                        val matrix = android.graphics.Matrix()
                        matrix.setValues(floatArrayOf(m.a, m.c, m.e, m.b, m.d, m.f, 0f, 0f, 1f))
                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            nc.save()
                            nc.concat(matrix)
                            nc.drawBitmap(ghostBitmap, src, src, ghostPaint)
                            nc.restore()
                        }
                    }
                    val guideColor = Color(0xFFFF2D95)
                    for (g in edit.guides) {
                        if (g.vertical) {
                            drawLine(guideColor, Offset(g.pos, g.from), Offset(g.pos, g.to), strokeWidth = 1.2.dp.toPx() / scale)
                        } else {
                            drawLine(guideColor, Offset(g.from, g.pos), Offset(g.to, g.pos), strokeWidth = 1.2.dp.toPx() / scale)
                        }
                    }
                    edit.angleDeg?.let { deg ->
                        val knob = FrameOps.rotateKnob(
                            edit.box.inflatedToMin(HANDLE_MIN_SIDE_DP.dp.toPx() / scale),
                            KNOB_GAP_DP.dp.toPx() / scale,
                        )
                        val label = "${deg.roundToInt() % 360}°"
                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            val textPx = 13.dp.toPx() / scale
                            badgeText.textSize = textPx
                            val half = badgeText.measureText(label) / 2f + textPx * 0.6f
                            val cx = knob.x
                            val cy = knob.y - 24.dp.toPx() / scale
                            nc.drawRoundRect(
                                cx - half, cy - textPx * 1.3f, cx + half, cy + textPx * 0.55f,
                                textPx * 0.5f, textPx * 0.5f, badgeBg,
                            )
                            nc.drawText(label, cx, cy, badgeText)
                        }
                    }
                }
                // Note pins are opaque and never smaller than the icon a PDF renderer may
                // draw for the same annotation, so the two can't show up twice.
                for (pin in notes) {
                    val r = max(14.dp.toPx() / scale, notePinMinRadiusPx)
                    drawCircle(color = Color(0xFFFFEB3B), radius = r, center = pin.center)
                    drawCircle(
                        color = Color(0xFF8A6D00), radius = r, center = pin.center,
                        style = Stroke(width = 1.5.dp.toPx() / scale),
                    )
                    val half = r * 0.45f
                    for (i in -1..1) {
                        val yy = pin.center.y + i * r * 0.32f
                        drawLine(
                            color = Color(0xFF8A6D00),
                            start = Offset(pin.center.x - half, yy),
                            end = Offset(pin.center.x + half, yy),
                            strokeWidth = r * 0.1f,
                        )
                    }
                }
            }
        }

        if (showDebug) {
            DebugOverlay(
                bitmap = bitmap,
                scale = scale,
                mem = mem,
                tilePx = sharpTile?.let { IntSize(it.image.width, it.image.height) },
                extraRows = debugRows,
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}

private const val HANDLE_REACH_DP = 26
private const val HANDLE_MIN_SIDE_DP = 56
private const val KNOB_GAP_DP = 34

// Where the grab points of a frame sit (bitmap pixels). Tiny elements and hairlines get
// their handles on a frame grown to a finger-friendly size, so they never pile up.
private fun handleLayout(
    box: OBox,
    sel: SelectionUi,
    scale: Float,
    minSidePx: Float,
    knobGapPx: Float,
): List<Pair<Handle, Vec>> {
    val shown = box.inflatedToMin(minSidePx / scale)
    val out = ArrayList<Pair<Handle, Vec>>(sel.handles.size + 1)
    for (h in sel.handles) out.add(h to FrameOps.handlePoint(shown, h))
    // last, so it wins when it overlaps another handle
    if (sel.rotatable) out.add(Handle.ROTATE to FrameOps.rotateKnob(shown, knobGapPx / scale))
    return out
}

private fun isAxisAligned(box: OBox): Boolean {
    fun horizontal(v: Vec) = abs(v.y) < 0.5f
    fun vertical(v: Vec) = abs(v.x) < 0.5f
    return (horizontal(box.e1) && vertical(box.e2)) || (vertical(box.e1) && horizontal(box.e2))
}

// The element's frame while a finger drags `grabbed` (null = the body) from `start` to
// `here`, all in bitmap pixels.
private fun dragEdit(
    sel: SelectionUi,
    grabbed: Handle?,
    start: Vec,
    here: Vec,
    targets: List<PxBox>,
    page: PxBox,
    snapReach: Float,
    minLen: Float,
): LiveEdit {
    val delta = here - start
    if (grabbed == null) {
        val hull = sel.frame.aabb()
        val moving = PxBox(hull.minX, hull.minY, hull.maxX, hull.maxY).moved(delta.x, delta.y)
        val s = Guides.snapMove(moving, targets, page, snapReach)
        return LiveEdit(sel.frame.translated(Vec(delta.x + s.dx, delta.y + s.dy)), s.guides, null)
    }
    if (grabbed.kind == HandleKind.ROTATE) {
        val pivot = sel.frame.center
        val angle = FrameOps.snapRotation(sel.frame, FrameOps.sweep(pivot, start, here))
        val box = FrameOps.rotate(sel.frame, pivot, angle)
        var deg = FrameOps.angleDeg(box) % 360f
        if (deg < 0f) deg += 360f
        return LiveEdit(box, emptyList(), deg)
    }
    var box = FrameOps.resize(sel.frame, grabbed, delta, sel.lockCorners, minLen)
    var guides: List<Guide> = emptyList()
    // Edges only snap on upright boxes, and not on aspect-locked corners (both axes would
    // fight over one drag).
    val lockedCorner = sel.lockCorners && grabbed.kind == HandleKind.CORNER
    if (!lockedCorner && isAxisAligned(sel.frame)) {
        val p = box.at(grabbed.hs, grabbed.ht)
        val e1Horizontal = abs(sel.frame.e1.x) >= abs(sel.frame.e1.y)
        val e1Moves = grabbed.hs != 0.5f
        val e2Moves = grabbed.ht != 0.5f
        val movesX = (e1Moves && e1Horizontal) || (e2Moves && !e1Horizontal)
        val movesY = (e1Moves && !e1Horizontal) || (e2Moves && e1Horizontal)
        val hull = box.aabb()
        val s = Guides.snap(
            if (movesX) floatArrayOf(p.x) else null,
            if (movesY) floatArrayOf(p.y) else null,
            PxBox(hull.minX, hull.minY, hull.maxX, hull.maxY), targets, page, snapReach,
        )
        if (s.dx != 0f || s.dy != 0f) {
            box = FrameOps.resize(sel.frame, grabbed, Vec(delta.x + s.dx, delta.y + s.dy), sel.lockCorners, minLen)
        }
        guides = s.guides
    }
    return LiveEdit(box, guides, null)
}

private fun DrawScope.drawFrame(box: OBox, color: Color, strokePx: Float) {
    val c = box.corners()
    val path = Path().apply {
        moveTo(c[0].x, c[0].y)
        lineTo(c[1].x, c[1].y)
        lineTo(c[2].x, c[2].y)
        lineTo(c[3].x, c[3].y)
        close()
    }
    drawPath(path = path, color = color.copy(alpha = 0.14f))
    drawPath(path = path, color = color, style = Stroke(width = strokePx, join = StrokeJoin.Round))
}

private fun DrawScope.drawHandles(box: OBox, sel: SelectionUi, scale: Float, color: Color) {
    val ring = 2.dp.toPx() / scale
    val gap = KNOB_GAP_DP.dp.toPx() / scale
    val c0 = box.center
    for ((h, p) in handleLayout(box, sel, scale, HANDLE_MIN_SIDE_DP.dp.toPx(), KNOB_GAP_DP.dp.toPx())) {
        val at = Offset(p.x, p.y)
        when (h.kind) {
            HandleKind.ROTATE -> {
                val dx = p.x - c0.x
                val dy = p.y - c0.y
                val len = sqrt(dx * dx + dy * dy)
                if (len > 1e-3f) {
                    val stem = Offset(p.x - dx / len * gap, p.y - dy / len * gap)
                    drawLine(color, stem, at, strokeWidth = ring)
                }
                drawCircle(color = color, radius = 10.dp.toPx() / scale, center = at)
                drawCircle(color = Color.White, radius = 5.dp.toPx() / scale, center = at)
                drawCircle(color = color, radius = 2.dp.toPx() / scale, center = at)
            }
            HandleKind.CORNER -> {
                drawCircle(color = Color.White, radius = 7.dp.toPx() / scale, center = at)
                drawCircle(color = color, radius = 7.dp.toPx() / scale, center = at, style = Stroke(width = ring))
            }
            HandleKind.EDGE -> {
                drawCircle(color = Color.White, radius = 5.5.dp.toPx() / scale, center = at)
                drawCircle(color = color, radius = 5.5.dp.toPx() / scale, center = at, style = Stroke(width = ring))
            }
        }
    }
}

// The highlighter as it will be baked: snapped to the text lines under the drag, or a plain
// bar when the finger is not over any text.
private fun DrawScope.drawHighlightPreview(points: List<Offset>, runs: List<PxBox>, color: Color, widthPx: Float) {
    if (points.size < 2) return
    val spans = TextSnap.spans(points.map { Vec(it.x, it.y) }, runs)
    if (spans.isEmpty()) {
        val y = points.map { it.y }.average().toFloat()
        drawInk(listOf(Offset(points.minOf { it.x }, y), Offset(points.maxOf { it.x }, y)), color, widthPx, true)
        return
    }
    for (span in spans) {
        val e = span.strokeEnds()
        drawInk(listOf(Offset(e[0], e[1]), Offset(e[2], e[3])), color, span.height, true)
    }
}

// Grows a rect to at least minSide in each dimension, keeping its center, so thin
// strokes are still easy to hit with a finger.
private fun Rect.withMinSide(minSide: Float): Rect {
    val padX = ((minSide - width) / 2f).coerceAtLeast(0f)
    val padY = ((minSide - height) / 2f).coerceAtLeast(0f)
    return if (padX == 0f && padY == 0f) this else Rect(left - padX, top - padY, right + padX, bottom + padY)
}

// Highlighter multiplies 35% ink onto the page (text stays readable); the marker
// paints solid. Matches how the stroke is written into the PDF.
private fun DrawScope.drawInk(points: List<Offset>, color: Color, widthPx: Float, highlighter: Boolean) {
    if (points.isEmpty() || widthPx <= 0f) return
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
    }
    drawPath(
        path = path,
        color = if (highlighter) color.copy(alpha = INK_HIGHLIGHT_ALPHA) else color,
        style = Stroke(width = widthPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        blendMode = if (highlighter) BlendMode.Multiply else BlendMode.SrcOver,
    )
}