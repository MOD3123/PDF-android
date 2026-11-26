// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Comment
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import sk.pdf.app.R
import sk.pdf.app.domain.operations.JsKind
import sk.pdf.app.domain.operations.SanitizeCategory
import sk.pdf.app.domain.operations.SanitizeGroup
import sk.pdf.app.domain.operations.SanitizeItem
import sk.pdf.app.domain.operations.SanitizeKind
import sk.pdf.app.domain.operations.SanitizeReport

// How many findings a category card shows before "...and N more".
private const val PREVIEW_ITEMS = 5

/** The categories that have something in them: what "clean" removes unless unticked. */
fun SanitizeReport.defaultSelection(): Set<SanitizeCategory> =
    groups.filter { it.count > 0 }.map { it.category }.toSet()

/**
 * One card per category: a checkbox, what it covers, how many findings, and the first few
 * of them, so the person sees what the file would give away before removing it.
 */
@Composable
fun SanitizeChecklist(
    report: SanitizeReport,
    selected: Set<SanitizeCategory>,
    onToggle: (SanitizeCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        report.groups.forEach { g ->
            SanitizeCategoryCard(g, checked = g.category in selected, onToggle = { onToggle(g.category) })
        }
    }
}

@Composable
private fun SanitizeCategoryCard(group: SanitizeGroup, checked: Boolean, onToggle: () -> Unit) {
    val has = group.count > 0
    var expanded by remember(group) { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(
            containerColor = if (has) MaterialTheme.colorScheme.surfaceContainerHigh
            else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = has, onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked && has, onCheckedChange = null, enabled = has)
                Spacer(Modifier.width(8.dp))
                CookieBadge(
                    icon = categoryIcon(group.category),
                    badgeSize = 40.dp,
                    iconSize = 22.dp,
                    containerColor = if (has) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (has) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(categoryTitle(group.category)),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(categoryNote(group.category)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    if (has) group.count.toString() else stringResource(R.string.sanitize_none_found),
                    style = if (has) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelSmall,
                    color = if (has) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (has) {
                val shown = if (expanded) group.items else group.items.take(PREVIEW_ITEMS)
                shown.forEach { item ->
                    Text(
                        itemText(item),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
                val hiddenInList = group.items.size - shown.size
                val beyondList = group.count - group.items.sumOf { it.count }
                if (hiddenInList > 0) {
                    Text(
                        stringResource(R.string.sanitize_more, hiddenInList + beyondList.coerceAtLeast(0)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable { expanded = true }
                            .padding(start = 4.dp),
                    )
                } else if (beyondList > 0) {
                    Text(
                        stringResource(R.string.sanitize_more, beyondList),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
    }
}

/**
 * The editor ribbon's "Clean before sharing": what the open document holds, ticked by default,
 * and one button to remove it. The result is not on the Undo stack, so the dialog says so.
 */
@Composable
fun SanitizeDialog(
    report: SanitizeReport,
    onDismiss: () -> Unit,
    onClean: (Set<SanitizeCategory>) -> Unit,
) {
    var selected by remember(report) { mutableStateOf(report.defaultSelection()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tool_sanitize)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (report.isClean) {
                    Text(stringResource(R.string.sanitize_nothing), style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(stringResource(R.string.sanitize_found, report.total), style = MaterialTheme.typography.titleSmall)
                    SanitizeChecklist(
                        report = report,
                        selected = selected,
                        onToggle = { c -> selected = if (c in selected) selected - c else selected + c },
                    )
                    Text(
                        stringResource(R.string.sanitize_dialog_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (report.isClean) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
            } else {
                TextButton(enabled = selected.isNotEmpty(), onClick = { onClean(selected) }) {
                    Text(stringResource(R.string.sanitize_action_clean))
                }
            }
        },
        dismissButton = {
            if (!report.isClean) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

private fun categoryIcon(c: SanitizeCategory): ImageVector = when (c) {
    SanitizeCategory.METADATA -> Icons.Filled.Info
    SanitizeCategory.ATTACHMENTS -> Icons.Filled.AttachFile
    SanitizeCategory.BOOKMARKS -> Icons.Filled.Bookmark
    SanitizeCategory.HIDDEN_LAYERS -> Icons.Filled.Layers
    SanitizeCategory.ANNOTATIONS -> Icons.Filled.Comment
    SanitizeCategory.JAVASCRIPT -> Icons.Filled.Code
}

private fun categoryTitle(c: SanitizeCategory): Int = when (c) {
    SanitizeCategory.METADATA -> R.string.sanitize_cat_metadata
    SanitizeCategory.ATTACHMENTS -> R.string.sanitize_cat_attachments
    SanitizeCategory.BOOKMARKS -> R.string.sanitize_cat_bookmarks
    SanitizeCategory.HIDDEN_LAYERS -> R.string.sanitize_cat_layers
    SanitizeCategory.ANNOTATIONS -> R.string.sanitize_cat_annotations
    SanitizeCategory.JAVASCRIPT -> R.string.sanitize_cat_scripts
}

private fun categoryNote(c: SanitizeCategory): Int = when (c) {
    SanitizeCategory.METADATA -> R.string.sanitize_note_metadata
    SanitizeCategory.ATTACHMENTS -> R.string.sanitize_note_attachments
    SanitizeCategory.BOOKMARKS -> R.string.sanitize_note_bookmarks
    SanitizeCategory.HIDDEN_LAYERS -> R.string.sanitize_note_layers
    SanitizeCategory.ANNOTATIONS -> R.string.sanitize_note_annotations
    SanitizeCategory.JAVASCRIPT -> R.string.sanitize_note_scripts
}

private fun jsKindRes(k: JsKind): Int = when (k) {
    JsKind.NAMED -> R.string.js_kind_named
    JsKind.OPEN_ACTION -> R.string.js_kind_open
    JsKind.DOCUMENT_EVENT -> R.string.js_kind_document
    JsKind.PAGE_EVENT -> R.string.js_kind_page
    JsKind.ANNOTATION_ACTION -> R.string.js_kind_action
    JsKind.ANNOTATION_EVENT -> R.string.js_kind_field
    JsKind.BOOKMARK -> R.string.js_kind_bookmark
    JsKind.XFA -> R.string.js_kind_xfa
}

// One line describing a finding.
@Composable
private fun itemText(item: SanitizeItem): String {
    val unnamed = stringResource(R.string.sanitize_unnamed)
    val name = item.name?.takeIf { it.isNotBlank() }
    val page = item.page?.let { stringResource(R.string.js_on_page, it) }
    val head: String = when (item.kind) {
        SanitizeKind.INFO_FIELD -> listOfNotNull(name, item.value).joinToString(": ")
        SanitizeKind.XMP -> listOfNotNull(stringResource(R.string.sanitize_kind_xmp), item.value).joinToString(" · ")
        SanitizeKind.PAGE_METADATA -> stringResource(R.string.sanitize_kind_page_meta, item.count)
        SanitizeKind.PIECE_INFO ->
            if (item.count > 1) stringResource(R.string.sanitize_kind_piece_many, item.count)
            else stringResource(R.string.sanitize_kind_piece)
        SanitizeKind.THUMBNAIL -> stringResource(R.string.sanitize_kind_thumb, item.count)
        SanitizeKind.EMBEDDED_FILE ->
            stringResource(R.string.sanitize_kind_embedded) + ": " + (name ?: unnamed) + sizeSuffix(item)
        SanitizeKind.ASSOCIATED_FILE ->
            stringResource(R.string.sanitize_kind_associated) + ": " + (name ?: unnamed) + sizeSuffix(item)
        SanitizeKind.FILE_ANNOTATION ->
            stringResource(R.string.sanitize_kind_file_annot) + ": " + (name ?: unnamed) + sizeSuffix(item)
        SanitizeKind.PORTFOLIO -> stringResource(R.string.sanitize_kind_portfolio)
        SanitizeKind.BOOKMARK -> name ?: unnamed
        SanitizeKind.LAYER -> {
            val base = stringResource(R.string.sanitize_kind_layer) + ": " + (name ?: unnamed)
            item.elements?.let { base + " · " + stringResource(R.string.sanitize_elements, it) } ?: base
        }
        SanitizeKind.HIDDEN_ANNOTATION ->
            stringResource(R.string.sanitize_kind_hidden_annot) + (name?.let { " ($it)" } ?: "")
        SanitizeKind.ANNOTATION -> listOfNotNull(name, item.value).joinToString(" · ")
        SanitizeKind.SCRIPT -> listOfNotNull(
            item.jsKind?.let { stringResource(jsKindRes(it)) },
            name,
        ).joinToString(" · ").ifEmpty { unnamed }
    }
    return if (page != null) "$head · $page" else head
}

private fun sizeSuffix(item: SanitizeItem): String = item.value?.let { " ($it)" } ?: ""
