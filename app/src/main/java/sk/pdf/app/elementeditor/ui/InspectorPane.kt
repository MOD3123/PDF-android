// Copyright (c) 2026 Shardul Vikram Singh
// Originally from https://github.com/shardulvs/pdfinspector-android (MIT)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: MIT

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.elementeditor.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewSidebar
import sk.pdf.app.elementeditor.engine.DrawNode
import sk.pdf.app.elementeditor.engine.NodeKind
import sk.pdf.app.elementeditor.engine.ParsedPage
import sk.pdf.app.ui.theme.ExpressiveMotion
import sk.pdf.app.ui.theme.expressiveIconShape
import androidx.compose.ui.res.stringResource
import sk.pdf.app.R

private class TreeRow(
    val node: DrawNode,
    val depth: Int,
    val hasChildren: Boolean,
    val expanded: Boolean,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun InspectorPane(
    page: ParsedPage,
    expanded: Set<Int>,
    selectedId: Int?,
    swatchColors: Map<Int, Int>,
    revealTick: Int,
    showRaw: Boolean,
    canDelete: Boolean,
    dock: Dock,
    transparent: Boolean,
    onSelect: (Int) -> Unit,
    onToggleExpand: (Int) -> Unit,
    onToggleRaw: () -> Unit,
    onToggleDock: () -> Unit,
    onToggleTransparent: () -> Unit,
    onDelete: () -> Unit,
    onEdit: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.inspector),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${page.leaves.size} elements",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ExpressiveIconToggle(
                checked = showRaw,
                onCheckedChange = { onToggleRaw() },
                icon = Icons.Filled.Code,
                contentDescription = stringResource(R.string.toggle_raw_operators),
            )
            IconButton(onClick = onToggleDock, shapes = IconButtonDefaults.shapes()) {
                Icon(
                    imageVector = if (dock == Dock.BOTTOM) Icons.Filled.ViewSidebar else Icons.Filled.ViewAgenda,
                    contentDescription = stringResource(R.string.dock_side_or_bottom),
                )
            }
            ExpressiveIconToggle(
                checked = transparent,
                onCheckedChange = { onToggleTransparent() },
                icon = Icons.Filled.Opacity,
                contentDescription = stringResource(R.string.toggle_transparency),
            )
            FilledTonalIconButton(
                onClick = onDelete,
                enabled = canDelete,
                shapes = IconButtonDefaults.shapes(),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Icon(Icons.Filled.Delete, stringResource(R.string.delete_element))
            }
        }

        val rows = remember(page, expanded) { flatten(page.root, expanded) }
        val listState = rememberLazyListState()
        LaunchedEffect(revealTick) {
            if (selectedId != null) {
                val index = rows.indexOfFirst { it.node.id == selectedId }
                if (index >= 0) listState.animateScrollToItem(index)
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp),
        ) {
            items(rows, key = { it.node.id }) { row ->
                val swatch = swatchColors[row.node.id] ?: row.node.colorArgb
                TreeRowItem(row, row.node.id == selectedId, showRaw, swatch, onSelect, onToggleExpand, onEdit)
            }
        }
    }
}

private fun flatten(root: DrawNode, expanded: Set<Int>): List<TreeRow> {
    val out = ArrayList<TreeRow>()
    fun walk(node: DrawNode, depth: Int) {
        for (child in node.children) {
            val hasChildren = child.children.isNotEmpty()
            val isOpen = child.id in expanded
            out.add(TreeRow(child, depth, hasChildren, isOpen))
            if (hasChildren && isOpen) walk(child, depth + 1)
        }
    }
    walk(root, 0)
    return out
}

@Composable
private fun TreeRowItem(
    row: TreeRow,
    selected: Boolean,
    showRaw: Boolean,
    swatchColor: Int?,
    onSelect: (Int) -> Unit,
    onToggleExpand: (Int) -> Unit,
    onEdit: (Int) -> Unit,
) {
    val node = row.node
    // The selection is a rounded tonal pill that fades in, instead of a full-bleed bar.
    val background by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        animationSpec = ExpressiveMotion.effects(),
        label = "rowBackground",
    )
    val chevron by animateFloatAsState(
        targetValue = if (row.expanded) 90f else 0f,
        animationSpec = ExpressiveMotion.spatial(),
        label = "rowChevron",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(background)
            .clickable { onSelect(node.id) }
            .padding(start = (4 + row.depth * 16).dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            if (row.hasChildren) {
                Icon(
                    imageVector = Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { onToggleExpand(node.id) }
                        .padding(4.dp)
                        .rotate(chevron),
                )
            }
        }
        KindBadge(node.kind)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = node.label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val secondary = if (showRaw) node.raw else node.detail
            if (secondary.isNotEmpty()) {
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = if (showRaw) FontFamily.Monospace else FontFamily.Default,
                    maxLines = if (showRaw) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        swatchColor?.let { argb ->
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            )
        }
        if (selected && node.kind != NodeKind.GROUP) {
            Spacer(Modifier.width(6.dp))
            FilledTonalIconButton(
                onClick = { onEdit(node.id) },
                modifier = Modifier.size(32.dp),
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(Icons.Filled.Edit, stringResource(R.string.edit_element), Modifier.size(18.dp))
            }
        }
    }
}

// The kind of a node as a small badge in one of Material's expressive shapes (cookie,
// clover, sunny), coloured from the scheme; groups stay a plain rounded square.
@Composable
private fun KindBadge(kind: NodeKind) {
    val scheme = MaterialTheme.colorScheme
    val text = expressiveIconShape(0)
    val image = expressiveIconShape(1)
    val path = expressiveIconShape(3)
    val group = RoundedCornerShape(8.dp)
    val (label, container, content, shape) = when (kind) {
        NodeKind.GROUP -> Badge("{ }", scheme.surfaceVariant, scheme.onSurfaceVariant, group)
        NodeKind.TEXT -> Badge("T", scheme.primaryContainer, scheme.onPrimaryContainer, text)
        NodeKind.PATH -> Badge("◑", scheme.tertiaryContainer, scheme.onTertiaryContainer, path)
        NodeKind.IMAGE -> Badge("▣", scheme.secondaryContainer, scheme.onSecondaryContainer, image)
    }
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(shape)
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = content)
    }
}

private data class Badge(
    val label: String,
    val container: Color,
    val content: Color,
    val shape: androidx.compose.ui.graphics.Shape,
)
