// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.elementeditor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import sk.pdf.app.R
import sk.pdf.app.elementeditor.engine.MarkPlace
import sk.pdf.app.elementeditor.engine.PageMark
import kotlin.math.roundToInt

// What the dialog is for; it only changes the starting text, position and colour.
internal enum class PageMarkKind { WATERMARK, NUMBERS, HEADER }

private val MarkColors = listOf(
    Color.Black, Color(0xFF808080), Color(0xFFC62828), Color(0xFF1565C0), Color(0xFF2E7D32),
)

// "#RRGGBB", "RRGGBB" or "#AARRGGBB" -> opaque ARGB, or null while it is not valid yet.
internal fun parseHexColor(input: String): Int? {
    val h = input.trim().removePrefix("#")
    if (h.length != 6 && h.length != 8) return null
    val v = h.toLongOrNull(16) ?: return null
    return if (h.length == 6) (0xFF000000L or v).toInt() else v.toInt()
}

internal fun hexOf(argb: Int): String = "#%06X".format(argb and 0xFFFFFF)

/**
 * Text that goes on every page: a diagonal watermark, page numbers, or a header/footer.
 * {n} is the page number, {N} the page count and {date} today's date.
 */
@Composable
internal fun PageMarkDialog(
    kind: PageMarkKind,
    onDismiss: () -> Unit,
    onApply: (PageMark) -> Unit,
) {
    val watermark = kind == PageMarkKind.WATERMARK
    val initialText = when (kind) {
        PageMarkKind.WATERMARK -> stringResource(R.string.ribbon_stamp_confidential)
        PageMarkKind.NUMBERS -> "{n} / {N}"
        PageMarkKind.HEADER -> ""
    }
    var text by remember { mutableStateOf(initialText) }
    var place by remember {
        mutableStateOf(
            when (kind) {
                PageMarkKind.WATERMARK -> MarkPlace.DIAGONAL
                PageMarkKind.NUMBERS -> MarkPlace.BOTTOM_CENTER
                PageMarkKind.HEADER -> MarkPlace.TOP_CENTER
            },
        )
    }
    var sizePt by remember { mutableStateOf(10f) }
    var colorArgb by remember { mutableStateOf(if (watermark) MarkColors[1].toArgb() else Color.Black.toArgb()) }
    var hex by remember { mutableStateOf(hexOf(colorArgb)) }

    val title = when (kind) {
        PageMarkKind.WATERMARK -> R.string.ribbon_page_watermark
        PageMarkKind.NUMBERS -> R.string.ribbon_page_numbers
        PageMarkKind.HEADER -> R.string.ribbon_page_header
    }
    val places = listOf(
        MarkPlace.TOP_LEFT to R.string.ribbon_page_pos_top_left,
        MarkPlace.TOP_CENTER to R.string.ribbon_page_pos_top_center,
        MarkPlace.TOP_RIGHT to R.string.ribbon_page_pos_top_right,
        MarkPlace.BOTTOM_LEFT to R.string.ribbon_page_pos_bottom_left,
        MarkPlace.BOTTOM_CENTER to R.string.ribbon_page_pos_bottom_center,
        MarkPlace.BOTTOM_RIGHT to R.string.ribbon_page_pos_bottom_right,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FixDialogSoftInput()
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.ribbon_page_text)) },
                    supportingText = { if (!watermark) Text(stringResource(R.string.ribbon_page_tokens)) },
                )
                if (!watermark) {
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.ribbon_page_position), style = MaterialTheme.typography.titleSmall)
                    places.chunked(3).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            row.forEach { (p, label) ->
                                FilterChip(
                                    selected = place == p,
                                    onClick = { place = p },
                                    label = { Text(stringResource(label), maxLines = 1) },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.ribbon_page_size), style = MaterialTheme.typography.titleSmall)
                        Text("${sizePt.roundToInt()} pt", style = MaterialTheme.typography.labelLarge)
                    }
                    Slider(value = sizePt, onValueChange = { sizePt = it }, valueRange = 6f..36f)
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MarkColors.forEach { c ->
                        ColorSwatch(
                            color = c,
                            selected = c.toArgb() == colorArgb,
                            onClick = {
                                colorArgb = c.toArgb()
                                hex = hexOf(colorArgb)
                            },
                            size = 32.dp,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = hex,
                    onValueChange = { v ->
                        hex = v
                        parseHexColor(v)?.let { colorArgb = it }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = parseHexColor(hex) == null,
                    label = { Text(stringResource(R.string.ribbon_color_hex)) },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank() && parseHexColor(hex) != null,
                onClick = {
                    onApply(
                        PageMark(
                            text = text,
                            place = place,
                            // watermarks size themselves to span the page
                            sizePt = if (watermark) 0f else sizePt,
                            argb = colorArgb,
                            bold = watermark,
                        ),
                    )
                },
            ) { Text(stringResource(R.string.ribbon_page_apply)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** A small dialog to type any colour as hex, for the pen / highlighter colour. */
@Composable
internal fun CustomColorDialog(
    initialArgb: Int,
    onDismiss: () -> Unit,
    onPick: (Int) -> Unit,
) {
    var hex by remember { mutableStateOf(hexOf(initialArgb)) }
    val parsed = parseHexColor(hex)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ribbon_color_custom)) },
        text = {
            Column {
                FixDialogSoftInput()
                OutlinedTextField(
                    value = hex,
                    onValueChange = { hex = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = parsed == null,
                    label = { Text(stringResource(R.string.ribbon_color_hex)) },
                )
                Spacer(Modifier.height(12.dp))
                ColorSwatch(
                    color = parsed?.let { Color(it) } ?: Color.Transparent,
                    selected = true,
                    onClick = {},
                    size = 40.dp,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null, onClick = { parsed?.let(onPick) }) {
                Text(stringResource(R.string.ribbon_page_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
