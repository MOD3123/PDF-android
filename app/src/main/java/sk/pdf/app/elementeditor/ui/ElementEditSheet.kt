// Copyright (c) 2026 Shardul Vikram Singh
// Originally from https://github.com/shardulvs/pdfinspector-android (MIT)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: MIT

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.elementeditor.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.pdf.app.elementeditor.AUTO_FONT_ID
import sk.pdf.app.elementeditor.EditTarget
import sk.pdf.app.elementeditor.FontOption
import sk.pdf.app.elementeditor.FontSource
import sk.pdf.app.elementeditor.engine.EditRequest
import sk.pdf.app.elementeditor.engine.NodeKind
import sk.pdf.app.ui.theme.ExpressiveShapes
import sk.pdf.app.ui.theme.expressiveIconShape
import sk.pdf.app.ui.theme.expressiveTone
import androidx.compose.ui.res.stringResource
import sk.pdf.app.R

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ElementEditSheet(
    target: EditTarget,
    onApply: (EditRequest) -> Unit,
    onImportFont: (Uri) -> Unit,
    onDismiss: () -> Unit,
) {
    val caps = target.caps
    val id = target.node.id
    var x by remember(id) { mutableStateOf(fmt(target.x)) }
    var y by remember(id) { mutableStateOf(fmt(target.y)) }
    var w by remember(id) { mutableStateOf(fmt(target.w)) }
    var h by remember(id) { mutableStateOf(fmt(target.h)) }
    var fill by remember(id) { mutableStateOf(target.fillArgb?.let(::argbToHex) ?: "") }
    var stroke by remember(id) { mutableStateOf(target.strokeArgb?.let(::argbToHex) ?: "") }
    var text by remember(id) { mutableStateOf(target.text ?: "") }
    var useFallback by remember(id) { mutableStateOf(true) }
    var fontId by remember(id) { mutableStateOf<String?>(AUTO_FONT_ID) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri: Uri? -> if (uri != null) onImportFont(uri) }

    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header: the element kind as an expressive-shaped badge, then its name.
            val kindIndex = when (target.node.kind) {
                NodeKind.TEXT -> 0
                NodeKind.PATH -> 3
                NodeKind.IMAGE -> 1
                NodeKind.GROUP -> 2
            }
            val tone = expressiveTone(kindIndex)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(expressiveIconShape(kindIndex))
                        .background(tone.container),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = kindIcon(target.node.kind),
                        contentDescription = null,
                        tint = tone.onContainer,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    target.node.label,
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (caps.canGeom) {
                SheetSection(title = stringResource(R.string.position_size), icon = Icons.Filled.OpenWith) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        NumberField("X", x, { x = it }, Modifier.weight(1f))
                        NumberField("Y", y, { y = it }, Modifier.weight(1f))
                    }
                    Text(
                        stringResource(R.string.pdf_points_origin_bottom_left),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        NumberField("W", w, { w = it }, Modifier.weight(1f))
                        NumberField("H", h, { h = it }, Modifier.weight(1f))
                    }
                }
            }

            if (caps.canFill || caps.canStroke) {
                SheetSection(title = stringResource(R.string.colors), icon = Icons.Filled.CropSquare) {
                    if (caps.canFill) {
                        ColorHexField(stringResource(R.string.fill_color_rrggbb), fill) { fill = it }
                    }
                    if (caps.canStroke) {
                        ColorHexField(stringResource(R.string.stroke_color_rrggbb), stroke) { stroke = it }
                    }
                    val cs = target.colorSpace
                    if (cs != null && cs != "RGB") {
                        Text(
                            stringResource(R.string.color_space_editing_saves_it, cs),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (caps.canText) {
                SheetSection(title = stringResource(R.string.element_editor_tool_text), icon = Icons.Filled.TextFields) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(R.string.element_editor_tool_text)) },
                        shape = ExpressiveShapes.rounded(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.use_fallback_font),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = useFallback,
                            onCheckedChange = { on ->
                                useFallback = on
                                if (on && fontId == null) fontId = AUTO_FONT_ID
                            },
                            thumbContent = if (useFallback) {
                                {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else null,
                        )
                    }
                    if (useFallback) {
                        FontPicker(
                            options = target.fontOptions,
                            selectedId = fontId ?: AUTO_FONT_ID,
                            onSelect = { fontId = it },
                            onAddCustom = { importLauncher.launch("*/*") },
                        )
                    }
                    Text(
                        if (useFallback) {
                            stringResource(R.string.font_fallback_auto_hint)
                        } else {
                            stringResource(R.string.font_fallback_exact_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
                Button(
                    onClick = {
                        onApply(
                            buildRequest(
                                target, x, y, w, h, fill, stroke, text,
                                if (useFallback) fontId ?: AUTO_FONT_ID else null,
                            ),
                        )
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.ribbon_page_apply))
                }
            }
        }
    }
}

private fun kindIcon(kind: NodeKind): ImageVector = when (kind) {
    NodeKind.TEXT -> Icons.Filled.TextFields
    NodeKind.IMAGE -> Icons.Filled.Image
    NodeKind.PATH -> Icons.Filled.CropSquare
    NodeKind.GROUP -> Icons.Filled.Code
}

/** A tonal rounded "card" that groups related fields under a small titled header. */
@Composable
private fun SheetSection(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = ExpressiveShapes.Container,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            content()
        }
    }
}

/** #RRGGBB entry with a live colour preview once the value parses. */
@Composable
private fun ColorHexField(label: String, value: String, onValueChange: (String) -> Unit) {
    val parsed = parseHex(value)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        shape = ExpressiveShapes.rounded(16.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        trailingIcon = if (parsed != null) {
            {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(parsed)),
                )
            }
        } else null,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        shape = ExpressiveShapes.rounded(16.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
private fun FontPicker(
    options: List<FontOption>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onAddCustom: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = if (selectedId == AUTO_FONT_ID) {
        stringResource(R.string.auto_match_original)
    } else {
        options.firstOrNull { it.id == selectedId }?.let(::fontLabel) ?: stringResource(R.string.auto_match_original)
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = label,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.fallback_font)) },
            shape = ExpressiveShapes.rounded(16.dp),
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
            modifier = Modifier.fillMaxWidth(),
        )
        // A read-only text field doesn't reliably forward taps, so an invisible
        // clickable overlay opens the menu instead — stable across Material3
        // versions, unlike ExposedDropdownMenuBox's still-shifting API.
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) { expanded = true },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = ExpressiveShapes.Container,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.auto_match_original)) },
                onClick = { onSelect(AUTO_FONT_ID); expanded = false },
            )
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(fontLabel(opt)) },
                    onClick = { onSelect(opt.id); expanded = false },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.add_custom_font)) },
                onClick = { expanded = false; onAddCustom() },
            )
        }
    }
}

private fun fontLabel(o: FontOption): String = when (o.source) {
    FontSource.SYSTEM -> sk.pdf.app.util.AppStrings.get(R.string.font_source_system, o.displayName)
    FontSource.CUSTOM -> sk.pdf.app.util.AppStrings.get(R.string.font_source_custom, o.displayName)
    FontSource.BUNDLED -> o.displayName
}

private fun buildRequest(
    target: EditTarget,
    x: String,
    y: String,
    w: String,
    h: String,
    fill: String,
    stroke: String,
    text: String,
    fontId: String?,
): EditRequest {
    val caps = target.caps
    val nx = x.toFloatOrNull() ?: target.x
    val ny = y.toFloatOrNull() ?: target.y
    val nw = w.toFloatOrNull() ?: target.w
    val nh = h.toFloatOrNull() ?: target.h
    val parsedFill = if (caps.canFill) parseHex(fill) else null
    val parsedStroke = if (caps.canStroke) parseHex(stroke) else null
    val textChanged = caps.canText && text != (target.text ?: "")
    val fontChosen = caps.canText && fontId != null
    return EditRequest(
        dx = if (caps.canGeom) nx - target.x else 0f,
        dy = if (caps.canGeom) ny - target.y else 0f,
        scaleX = if (caps.canGeom && target.w != 0f && nw > 0f) nw / target.w else 1f,
        scaleY = if (caps.canGeom && target.h != 0f && nh > 0f) nh / target.h else 1f,
        fillArgb = if (parsedFill != null && parsedFill != target.fillArgb) parsedFill else null,
        strokeArgb = if (parsedStroke != null && parsedStroke != target.strokeArgb) parsedStroke else null,
        newText = if (textChanged || fontChosen) text else null,
        fontEntryId = if (fontChosen) fontId else null,
    )
}

private fun fmt(v: Float): String =
    if (v == v.toLong().toFloat()) v.toLong().toString() else String.format("%.2f", v)

private fun argbToHex(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)

private fun parseHex(s: String): Int? {
    val t = s.trim().removePrefix("#")
    if (t.length != 6) return null
    val v = t.toIntOrNull(16) ?: return null
    return (0xFF shl 24) or v
}