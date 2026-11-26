// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.elementeditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatAlignJustify
import androidx.compose.material.icons.filled.FormatAlignLeft
import androidx.compose.material.icons.filled.FormatAlignRight
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import sk.pdf.app.ui.theme.ExpressiveShapes
import sk.pdf.app.ui.theme.expressiveIconShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import sk.pdf.app.elementeditor.TextDraft
import sk.pdf.app.elementeditor.FontLibrary
import sk.pdf.app.elementeditor.TextFonts
import kotlin.math.abs
import kotlin.math.roundToInt

private val SizeSteps = listOf(8f, 9f, 10f, 11f, 12f, 14f, 16f, 18f, 20f, 24f, 28f, 32f, 36f, 48f, 60f, 72f)

private val TextPalette = listOf(
    Color.Black, Color(0xFF424242), Color.Red, Color(0xFF1565C0),
    Color(0xFF2E7D32), Color(0xFFEF6C00), Color(0xFF6A1B9A), Color.White,
)

// The text box being typed, drawn straight on the page: type where the text will be,
// drag the round handle (top-left) to move the box, drag the one on its right edge to
// set the width the text wraps to. Formatting lives in TextFormatBar.
@Composable
fun TextBoxOverlay(
    draft: TextDraft,
    transform: PageTransform,
    scaleState: State<Float>,
    offsetState: State<Offset>,
    onChange: ((TextDraft) -> TextDraft) -> Unit,
    onHeightChanged: (Int) -> Unit = {},
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val latestDraft by rememberUpdatedState(draft)
    val latestOnChange by rememberUpdatedState(onChange)
    val latestOnHeight by rememberUpdatedState(onHeightChanged)

    // Composition-time snapshot: fine for things that can lag a frame behind a pinch
    // gesture (font preview, drag-handle math). The box's position and width below
    // are recomputed a second time, straight from scaleState/offsetState, inside the
    // layout-phase lambdas (Modifier.offset{}, the width layout{} modifier further
    // down) instead of from these plain values. PdfCanvas repaints the page every
    // frame from a direct read of the same state, with no recomposition in between;
    // reading it here as an ordinary parameter only refreshes on this composable's
    // next recomposition, which during a fast pinch can trail the canvas by a frame
    // or more. The visible result was this box briefly sitting at the wrong spot and
    // width, double-exposed against the page it's supposed to be covering, while the
    // user was still zooming.
    val scale = scaleState.value
    val offset = offsetState.value

    // screen pixels per PDF point (used for drags, which happen in screen pixels)
    val pxPerPt = transform.pxPerPt * scale
    // The text itself is laid out ONCE at page-bitmap resolution (zoom 1) and only scaled
    // visually with a graphics layer (see the layout{} below). Laying it out at the live
    // zoom made it re-wrap and jump around while pinching, because font sizes and line
    // breaks do not scale linearly.
    // previewScale compensates for the stand-in face used here running wider or
    // narrower than the font this text was originally set in; see beginParagraphEdit.
    val fontPx = draft.sizePt * transform.pxPerPt * draft.previewScale
    val fontSp = with(density) { fontPx.toSp() }

    // Preview with the face the text will be embedded with.
    val fontFamily = remember(draft.family, draft.bold, draft.italic, draft.fontKey) {
        when (val face = TextFonts.locateOrNearest(context, draft.family, draft.bold, draft.italic, draft.fontKey)) {
            is TextFonts.Face.Asset -> FontFamily(Font(path = face.path, assetManager = context.assets))
            is TextFonts.Face.SystemFile -> FontFamily(Font(file = face.file))
            null -> null
        }
    }

    var value by remember(draft.id) { mutableStateOf(TextFieldValue(draft.text, TextRange(draft.text.length))) }
    var fieldWidthPx by remember { mutableStateOf(0) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(draft.id) {
        focus.requestFocus()
        keyboard?.show()
    }

    fun toPdfDelta(dxScreen: Float, dyScreen: Float): Offset {
        val a = transform.toPdf(0f, 0f)
        val b = transform.toPdf(dxScreen / scale, dyScreen / scale)
        return Offset(b.x - a.x, b.y - a.y)
    }

    // Margins around the frame that hold the handles, so the handles sit fully outside
    // the box and never cover the text: the move handle above the top-left corner, the
    // width handle beside the right edge. Frame border + padding follow inside.
    val marginStart = 14.dp
    val marginTop = 34.dp
    val marginEnd = 28.dp
    // slimmer padding around existing text, so it sits on the page nearly as it did
    val pad = if (draft.editing) 2.dp else 4.dp
    val insetXPx = with(density) { (marginStart + 1.dp + pad).toPx() }
    val insetYPx = with(density) { (marginTop + 1.dp + pad).toPx() }
    val color = Color(draft.argb)
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val moveShape = expressiveIconShape(0)
    val frameShape = RoundedCornerShape(6.dp)

    Box(
        modifier = Modifier
            // Measure the whole overlay without the screen as a ceiling: when zoomed in, a
            // box wider than the phone must keep its real width instead of being squeezed
            // (and clipped) to the screen width.
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            .offset {
                // Read straight from state here (layout phase) instead of from a
                // `left`/`top` computed once at composition time, so this tracks
                // PdfCanvas's own scale/offset on the same frame during a pinch.
                val s = scaleState.value
                val o = offsetState.value
                val tl = transform.toPixel(draft.x, draft.topY)
                val l = tl.x * s + o.x
                val t = tl.y * s + o.y
                IntOffset((l - insetXPx).roundToInt(), (t - insetYPx).roundToInt())
            }
            // The field reports its own height at zoom 1 (see onHeightChanged), so the caller
            // can keep scrolling the growing bottom edge into view as a long paragraph wraps
            // onto more lines while typing (see the auto-scroll effect in ElementEditorScreen).
            .padding(start = marginStart, top = marginTop, end = marginEnd),
    ) {
        // Editing existing page content: that content was lifted out of the page for the
        // duration (see beginTextEdit/beginParagraphEdit), but whatever sits *after* it
        // (the next paragraph, say) is untouched and still renders right where the box
        // ends. An opaque backing keeps this box from visually merging with that content
        // if it needs more room than the original text did (e.g. a substitute font that
        // isn't quite as narrow). A brand-new box (editing=false) stays see-through so the
        // page is still visible while it is being positioned.
        Box(
            Modifier
                .clip(frameShape)
                .border(2.dp, primary, frameShape)
                .padding(pad),
        ) {
            BasicTextField(
                value = value,
                onValueChange = {
                    value = it
                    if (it.text != latestDraft.text) latestOnChange { d -> d.copy(text = it.text) }
                },
                textStyle = TextStyle(
                    color = color,
                    fontSize = fontSp,
                    fontFamily = fontFamily,
                    textAlign = when (draft.align) {
                        1 -> TextAlign.Center
                        2 -> TextAlign.End
                        // Native platform justification (Android O+); BasicTextField
                        // supports it the same as Text. The last line of each
                        // paragraph is left as Compose lays it out (start-aligned),
                        // matching how TextBoxBaker bakes it.
                        // While untouched, the stand-in face is often wider than the original,
                        // so the paragraph wraps differently and justifying it opens huge gaps
                        // between words; show it ragged until the user starts typing.
                        3 -> if (draft.pristine) TextAlign.Start else TextAlign.Justify
                        else -> TextAlign.Start
                    },
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    // The natural pitch of the bundled faces is ~1.15; only override when a
                    // converted paragraph has its own.
                    lineHeight = if (abs(draft.lineHeight - 1.15f) > 0.04f) {
                        with(density) { (draft.lineHeight * fontPx).toSp() }
                    } else {
                        TextUnit.Unspecified
                    },
                ),
                cursorBrush = SolidColor(if (color == Color.White) Color.Gray else color),
                modifier = Modifier
                    // Lay the field out at zoom 1, then draw it scaled by the live zoom. The
                    // reported size is the scaled one, so the frame, handles and padding stay
                    // a constant size on screen. scaleState is read in the layout / layer
                    // phase, so this follows the canvas frame-for-frame during a pinch.
                    .layout { measurable, constraints ->
                        val s0 = scaleState.value.coerceAtLeast(0.01f)
                        // A box with an explicit width keeps exactly that width at any zoom; only
                        // an auto-width box wraps at the available width (in zoom-1 pixels).
                        val maxW = if (draft.widthPt <= 0f && constraints.hasBoundedWidth) {
                            (constraints.maxWidth / s0).roundToInt().coerceAtLeast(1)
                        } else {
                            androidx.compose.ui.unit.Constraints.Infinity
                        }
                        val placeable = measurable.measure(androidx.compose.ui.unit.Constraints(maxWidth = maxW))
                        layout((placeable.width * s0).roundToInt(), (placeable.height * s0).roundToInt()) {
                            placeable.placeWithLayer(0, 0) {
                                val live = scaleState.value.coerceAtLeast(0.01f)
                                scaleX = live
                                scaleY = live
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                            }
                        }
                    }
                    .then(
                        if (draft.widthPt > 0f) {
                            Modifier.width(with(density) { (draft.widthPt * transform.pxPerPt).roundToInt().coerceAtLeast(1).toDp() })
                        } else {
                            // a one-word label should not balloon over its neighbours
                            Modifier.widthIn(min = with(density) { (fontPx * (if (draft.editing) 1.5f else 4f)).toDp() })
                        },
                    )
                    // Size at zoom 1 (unaffected by the layer above).
                    .onSizeChanged {
                        fieldWidthPx = it.width
                        latestOnHeight(it.height)
                    }
                    .focusRequester(focus),
            )
        }
        // Move handle: just above the top-left corner, clear of the text.
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = -marginStart, y = -(marginTop - 2.dp))
                .size(30.dp)
                .clip(moveShape)
                .background(primary)
                .pointerInput(draft.id, transform, scale) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        val d = toPdfDelta(drag.x, drag.y)
                        latestOnChange { it.copy(x = it.x + d.x, topY = it.topY + d.y) }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.OpenWith, contentDescription = null, tint = onPrimary, modifier = Modifier.size(16.dp))
        }
        // Width handle: just outside the middle of the right edge, clear of the text.
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .offset(x = marginEnd - 2.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(primary)
                .pointerInput(draft.id, transform, scale) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        val d = latestDraft
                        val base = if (d.widthPt > 0f) d.widthPt else fieldWidthPx / transform.pxPerPt
                        latestOnChange { it.copy(widthPt = (base + drag.x / pxPerPt).coerceAtLeast(24f)) }
                    }
                },
        )
    }
}

// Formatting for the box being typed: font, bold/italic, size, colour, alignment,
// delete and done. Normally floats as its own card; pass flat=true to render as a
// plain row instead, for embedding inside another surface (e.g. the edit ribbon).
// Material 3 Expressive: a tonal font button, morphing bold/italic toggles, a pill size
// stepper, and tonal / filled delete + done buttons.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TextFormatBar(
    draft: TextDraft,
    onChange: ((TextDraft) -> TextDraft) -> Unit,
    onDone: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    flat: Boolean = false,
    // Bumped whenever the font list changes (an imported font), so the picker re-reads it.
    libraryTick: Int = 0,
    onImportFont: (Uri) -> Unit = {},
) {
    val context = LocalContext.current
    var fontPicker by remember { mutableStateOf(false) }
    val selectedKey = draft.fontKey.ifEmpty { FontLibrary.defaultKey(draft.family) }
    val currentEntry = remember(selectedKey, libraryTick) { FontLibrary.find(context, selectedKey) }
    val currentFamily = rememberEntryFontFamily(currentEntry)
    var colorMenu by remember { mutableStateOf(false) }
    val swatchShape = expressiveIconShape(2)
    val rowContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = if (flat) 10.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The formatting controls scroll when the screen is narrow; delete and done stay put.
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilledTonalButton(
                    onClick = { fontPicker = true },
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 8.dp),
                ) {
                    Text(
                        currentEntry?.label ?: draft.family.label,
                        fontFamily = currentFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 150.dp),
                    )
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                }
                ExpressiveIconToggle(
                    checked = draft.bold,
                    onCheckedChange = { on -> onChange { it.copy(bold = on) } },
                    icon = Icons.Filled.FormatBold,
                    contentDescription = null,
                )
                ExpressiveIconToggle(
                    checked = draft.italic,
                    onCheckedChange = { on -> onChange { it.copy(italic = on) } },
                    icon = Icons.Filled.FormatItalic,
                    contentDescription = null,
                )
                // Size stepper: one pill holding  -  12  +
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                onChange { d -> d.copy(sizePt = SizeSteps.lastOrNull { it < d.sizePt - 0.01f } ?: d.sizePt) }
                            },
                            shapes = IconButtonDefaults.shapes(),
                        ) { Icon(Icons.Filled.Remove, contentDescription = null) }
                        Text(
                            "${draft.sizePt.roundToInt()}",
                            style = MaterialTheme.typography.titleSmallEmphasized,
                            modifier = Modifier.widthIn(min = 24.dp),
                            textAlign = TextAlign.Center,
                        )
                        IconButton(
                            onClick = {
                                onChange { d -> d.copy(sizePt = SizeSteps.firstOrNull { it > d.sizePt + 0.01f } ?: d.sizePt) }
                            },
                            shapes = IconButtonDefaults.shapes(),
                        ) { Icon(Icons.Filled.Add, contentDescription = null) }
                    }
                }
                Box {
                    FilledTonalIconButton(
                        onClick = { colorMenu = true },
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(swatchShape)
                                .background(Color(draft.argb))
                                .border(1.dp, MaterialTheme.colorScheme.outline, swatchShape),
                        )
                    }
                    DropdownMenu(
                        expanded = colorMenu,
                        onDismissRequest = { colorMenu = false },
                        shape = ExpressiveShapes.Container,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextPalette.forEach { c ->
                                ColorSwatch(
                                    color = c,
                                    selected = c.toArgb() == draft.argb,
                                    onClick = { colorMenu = false; onChange { it.copy(argb = c.toArgb()) } },
                                    size = 30.dp,
                                )
                            }
                        }
                    }
                }
                FilledTonalIconButton(
                    onClick = { onChange { it.copy(align = (it.align + 1) % 4) } },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        when (draft.align) {
                            1 -> Icons.Filled.FormatAlignCenter
                            2 -> Icons.Filled.FormatAlignRight
                            3 -> Icons.Filled.FormatAlignJustify
                            else -> Icons.Filled.FormatAlignLeft
                        },
                        contentDescription = null,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            FilledTonalIconButton(
                onClick = onDelete,
                shapes = IconButtonDefaults.shapes(),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Icon(Icons.Filled.Delete, contentDescription = null)
            }
            Spacer(Modifier.width(4.dp))
            FilledIconButton(onClick = onDone, shapes = IconButtonDefaults.shapes()) {
                Icon(Icons.Filled.Check, contentDescription = null)
            }
        }
    }
    if (fontPicker) {
        FontPickerSheet(
            selectedKey = selectedKey,
            libraryTick = libraryTick,
            onSelect = { entry ->
                fontPicker = false
                FontLibrary.pushRecent(context, entry.key)
                onChange { it.copy(fontKey = entry.key, family = entry.genericFamily) }
            },
            onImport = onImportFont,
            onDismiss = { fontPicker = false },
        )
    }
    if (flat) {
        Box(modifier) { rowContent() }
    } else {
        Surface(
            modifier = modifier,
            shape = ExpressiveShapes.Container,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp,
        ) { rowContent() }
    }
}