// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package sk.pdf.app.elementeditor.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sk.pdf.app.R
import sk.pdf.app.elementeditor.FontFamilyEntry
import sk.pdf.app.elementeditor.FontGroup
import sk.pdf.app.elementeditor.FontLibrary
import sk.pdf.app.elementeditor.TextFonts
import sk.pdf.app.ui.theme.ExpressiveScope
import sk.pdf.app.ui.theme.expressiveIconShape

// A Compose typeface for a face file, or null when it cannot be loaded.
internal fun composeFontFamily(context: Context, face: TextFonts.Face?): FontFamily? = try {
    when (face) {
        is TextFonts.Face.Asset -> FontFamily(Font(path = face.path, assetManager = context.assets))
        is TextFonts.Face.SystemFile -> FontFamily(Font(file = face.file))
        null -> null
    }
} catch (_: Exception) {
    null
}

// The entry's Regular face as a Compose typeface, for drawing its own name in it.
@Composable
internal fun rememberEntryFontFamily(entry: FontFamilyEntry?): FontFamily? {
    val context = LocalContext.current
    return remember(entry?.key) {
        entry?.let { composeFontFamily(context, it.faces["Regular"] ?: it.faces.values.firstOrNull()) }
    }
}

private val FilterOrder = listOf<FontGroup?>(
    null, FontGroup.SANS, FontGroup.SERIF, FontGroup.MONO, FontGroup.DISPLAY, FontGroup.CUSTOM,
)

@Composable
private fun groupLabel(group: FontGroup?): String = stringResource(
    when (group) {
        null -> R.string.font_group_all
        FontGroup.SANS -> R.string.font_group_sans
        FontGroup.SERIF -> R.string.font_group_serif
        FontGroup.MONO -> R.string.font_group_mono
        FontGroup.DISPLAY -> R.string.font_group_display
        FontGroup.CUSTOM -> R.string.font_group_custom
    },
)

// Word-style font chooser in Material 3 Expressive: a rounded sheet with a pill search field,
// a connected filter button group, and the fonts as segmented list items - "recently used"
// first, then everything alphabetically - each name drawn in its own typeface next to an
// "Aa" badge in an expressive shape. Rows load their font lazily as they scroll into view.
@Composable
fun FontPickerSheet(
    selectedKey: String,
    libraryTick: Int,
    onSelect: (FontFamilyEntry) -> Unit,
    onImport: (Uri) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf<FontGroup?>(null) }

    val all = remember(libraryTick) { FontLibrary.families(context) }
    val recent = remember(all) {
        FontLibrary.recents(context).mapNotNull { k -> all.firstOrNull { it.key == k } }
    }
    val filters = remember(all) {
        FilterOrder.filter { g -> g == null || g != FontGroup.CUSTOM || all.any { it.group == FontGroup.CUSTOM } }
    }
    val filtered = remember(all, query, group) {
        val q = query.trim()
        all.filter { (group == null || it.group == group) && (q.isEmpty() || it.label.contains(q, ignoreCase = true)) }
    }
    val showRecent = query.isBlank() && group == null && recent.isNotEmpty()

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) onImport(uri)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        ExpressiveScope {
            Column(Modifier.fillMaxHeight(0.88f).imePadding()) {
                Text(
                    stringResource(R.string.font_picker_title),
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
                )
                SearchField(
                    query = query,
                    onQueryChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                // Connected button group: the checked segment becomes a pill and morphs.
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                ) {
                    filters.forEachIndexed { index, g ->
                        ToggleButton(
                            checked = group == g,
                            onCheckedChange = { if (it) group = g },
                            modifier = Modifier.semantics { role = Role.RadioButton },
                            shapes = when (index) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                filters.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            },
                        ) {
                            Text(groupLabel(g), maxLines = 1)
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                ) {
                    if (showRecent) {
                        item(key = "hdr-recent") { SectionHeader(stringResource(R.string.font_picker_recent)) }
                        itemsIndexed(recent, key = { _, e -> "r-" + e.key }) { i, e ->
                            FontRow(e, i, recent.size, e.key == selectedKey) { onSelect(e) }
                        }
                        item(key = "hdr-all") { SectionHeader(stringResource(R.string.font_picker_all)) }
                    }
                    if (filtered.isEmpty()) {
                        item(key = "empty") { EmptyState() }
                    }
                    itemsIndexed(filtered, key = { _, e -> "a-" + e.key }) { i, e ->
                        FontRow(e, i, filtered.size, e.key == selectedKey) { onSelect(e) }
                    }
                }
                FilledTonalButton(
                    onClick = { importLauncher.launch("*/*") },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.font_picker_import))
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    TextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        shape = CircleShape,
        placeholder = { Text(stringResource(R.string.font_picker_search)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Filled.Close, contentDescription = null) }
            }
        },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = c.surfaceContainerHighest,
            unfocusedContainerColor = c.surfaceContainerHighest,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent,
        ),
        modifier = modifier,
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmallEmphasized,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun EmptyState() {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(88.dp).clip(expressiveIconShape(1)).background(c.tertiaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = c.onTertiaryContainer, modifier = Modifier.size(40.dp))
        }
        Spacer(Modifier.size(16.dp))
        Text(
            stringResource(R.string.font_picker_none),
            style = MaterialTheme.typography.titleMediumEmphasized,
            color = c.onSurfaceVariant,
        )
    }
}

// One font: an "Aa" badge in an expressive shape and the family name, both set in the font
// itself. The chosen font gets the primary container and a check.
@Composable
private fun FontRow(entry: FontFamilyEntry, index: Int, count: Int, selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val family = rememberEntryFontFamily(entry)
    val onRow = if (selected) c.onPrimaryContainer else c.onSurface
    val badgeBg = if (selected) c.primary else c.secondaryContainer
    val badgeFg = if (selected) c.onPrimary else c.onSecondaryContainer
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(
            containerColor = if (selected) c.primaryContainer else c.surfaceContainerHigh,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        leadingContent = {
            Box(
                Modifier.size(48.dp).clip(expressiveIconShape(index)).background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Text("Aa", fontFamily = family, fontSize = 20.sp, color = badgeFg, maxLines = 1)
            }
        },
        supportingContent = {
            Text(
                groupLabel(entry.group),
                color = if (selected) c.onPrimaryContainer else c.onSurfaceVariant,
                maxLines = 1,
            )
        },
        trailingContent = if (selected) {
            {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(c.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = c.onPrimary, modifier = Modifier.size(18.dp))
                }
            }
        } else null,
    ) {
        Text(
            entry.label,
            fontFamily = family,
            fontSize = 20.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = onRow,
        )
    }
}
