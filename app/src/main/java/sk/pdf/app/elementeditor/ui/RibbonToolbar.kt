// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.elementeditor.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AlignHorizontalCenter
import androidx.compose.material.icons.filled.AlignHorizontalLeft
import androidx.compose.material.icons.filled.AlignHorizontalRight
import androidx.compose.material.icons.filled.AlignVerticalBottom
import androidx.compose.material.icons.filled.AlignVerticalCenter
import androidx.compose.material.icons.filled.AlignVerticalTop
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CopyAll
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.BrandingWatermark
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.RotateLeft
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import sk.pdf.app.R
import sk.pdf.app.elementeditor.ElementEditorViewModel
import sk.pdf.app.elementeditor.engine.DrawNode
import sk.pdf.app.elementeditor.engine.EditCaps
import sk.pdf.app.elementeditor.engine.ElementEditor
import sk.pdf.app.elementeditor.engine.NodeKind
import sk.pdf.app.elementeditor.engine.findNode
import sk.pdf.app.ui.theme.ExpressiveMotion
import sk.pdf.app.ui.theme.ExpressiveShapes
import sk.pdf.app.ui.theme.expressiveIconShape

// The ribbon tabs, mirroring how Word groups its editing commands: Home
// (selection/find/cleanup), Draw (pen presets & shape tools), Insert (new content &
// stamps), Element (contextual: only while something is selected - colour, arrange,
// rotate) and File (page navigation, saving & sharing - no ink tool of its own, so its
// list is empty).
private enum class RibbonTab(val labelRes: Int, val tools: List<InkTool>) {
    HOME(R.string.ribbon_tab_home, listOf(InkTool.SELECT, InkTool.ERASER, InkTool.REDACT)),
    DRAW(
        R.string.ribbon_tab_draw,
        listOf(
            InkTool.HIGHLIGHTER, InkTool.MARKER, InkTool.UNDERLINE, InkTool.STRIKE,
            InkTool.RECT, InkTool.ELLIPSE, InkTool.LINE, InkTool.ARROW,
        ),
    ),
    INSERT(R.string.ribbon_tab_insert, listOf(InkTool.TEXT, InkTool.NOTE)),
    ELEMENT(R.string.ribbon_tab_element, emptyList()),
    FILE(R.string.ribbon_tab_file, emptyList()),
}

// A one-tap pen: arms a tool, sets its colour and (for pens) its width, like the pen
// gallery in Word's Draw tab. Highlighters keep whatever width was last chosen.
private class PenPreset(val tool: InkTool, val color: Color, val widthPt: Float?, val labelRes: Int)

private val PenPresets = listOf(
    PenPreset(InkTool.MARKER, Color.Black, 1f, R.string.ribbon_pen_black),
    PenPreset(InkTool.MARKER, Color.Red, 2.5f, R.string.ribbon_pen_red),
    PenPreset(InkTool.MARKER, Color.Blue, 2.5f, R.string.ribbon_pen_blue),
    PenPreset(InkTool.HIGHLIGHTER, Color.Yellow, null, R.string.ribbon_pen_yellow),
    PenPreset(InkTool.HIGHLIGHTER, Color.Green, null, R.string.ribbon_pen_green),
    PenPreset(InkTool.HIGHLIGHTER, Color(0xFFFF80AB), null, R.string.ribbon_pen_pink),
)

// Text stamps on the Insert tab: label (also the stamped text) and its colour.
private val StampOptions = listOf(
    R.string.ribbon_stamp_approved to 0xFF2E7D32.toInt(),
    R.string.ribbon_stamp_draft to 0xFFEF6C00.toInt(),
    R.string.ribbon_stamp_confidential to 0xFFC62828.toInt(),
)

// Entries of the Element tab's Align menu.
private class AlignOption(val align: ElementAlign, val icon: ImageVector, val labelRes: Int)

private val AlignOptions = listOf(
    AlignOption(ElementAlign.LEFT, Icons.Filled.AlignHorizontalLeft, R.string.ribbon_align_left),
    AlignOption(ElementAlign.CENTER, Icons.Filled.AlignHorizontalCenter, R.string.ribbon_align_center),
    AlignOption(ElementAlign.RIGHT, Icons.Filled.AlignHorizontalRight, R.string.ribbon_align_right),
    AlignOption(ElementAlign.TOP, Icons.Filled.AlignVerticalTop, R.string.ribbon_align_top),
    AlignOption(ElementAlign.MIDDLE, Icons.Filled.AlignVerticalCenter, R.string.ribbon_align_middle),
    AlignOption(ElementAlign.BOTTOM, Icons.Filled.AlignVerticalBottom, R.string.ribbon_align_bottom),
)

// How far (PDF points, down and right) a duplicate lands from its original.
private const val DUPLICATE_OFFSET_PT = 14f

// Which ribbon group (with its own caption underneath, like Word's "Font"/"Paragraph"
// groups) each tool belongs to, within its tab.
private val ToolGroup: Map<InkTool, Int> = mapOf(
    InkTool.SELECT to R.string.ribbon_group_tools,
    InkTool.ERASER to R.string.ribbon_group_tools,
    InkTool.REDACT to R.string.redact_group,
    InkTool.HIGHLIGHTER to R.string.ribbon_group_highlight,
    InkTool.MARKER to R.string.ribbon_group_highlight,
    InkTool.UNDERLINE to R.string.ribbon_group_highlight,
    InkTool.STRIKE to R.string.ribbon_group_highlight,
    InkTool.RECT to R.string.ribbon_group_shapes,
    InkTool.ELLIPSE to R.string.ribbon_group_shapes,
    InkTool.LINE to R.string.ribbon_group_shapes,
    InkTool.ARROW to R.string.ribbon_group_shapes,
    InkTool.TEXT to R.string.ribbon_group_insert,
    InkTool.NOTE to R.string.ribbon_group_insert,
)

/**
 * The editor ribbon in Material 3 Expressive: a connected toggle-button group as the tab
 * strip, then the active tab's commands as tonal group "cards" whose tool buttons morph
 * pill <-> rounded square when selected. The whole container hangs from the app bar with
 * large rounded bottom corners.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun EditorRibbon(
    viewModel: ElementEditorViewModel,
    hasWork: Boolean,
    canOverwrite: Boolean,
    onOverwrite: () -> Unit,
    onSaveCopy: () -> Unit,
    onShowPages: () -> Unit,
    onShowFormFields: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val state = viewModel.state
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var showImageMenu by remember { mutableStateOf(false) }
    var showSignature by remember { mutableStateOf(false) }
    var confirmRedact by remember { mutableStateOf(false) }
    var showFind by rememberSaveable { mutableStateOf(false) }
    var findQuery by rememberSaveable { mutableStateOf("") }
    val tool = viewModel.inkTool
    val textDraft = viewModel.textDraft
    val toolDefByTool = remember { ToolDefs.associateBy { it.tool } }
    var selectedTab by rememberSaveable {
        mutableStateOf(RibbonTab.values().first { tool in it.tools }.name)
    }
    // The element under the selection (and what may be done to it) drives the Selection
    // group and the contextual Element tab.
    val selectedNode = remember(state.page, state.selectedId) {
        state.page?.let { findNode(it.root, state.selectedId) }
    }
    val selectedCaps = remember(state.page, selectedNode) {
        val page = state.page
        if (selectedNode != null && page != null) ElementEditor.capabilities(page.tokens, selectedNode) else null
    }
    val hasSelection = selectedNode != null
    val visibleTabs = RibbonTab.values().filter { it != RibbonTab.ELEMENT || hasSelection }
    val activeTab = runCatching { RibbonTab.valueOf(selectedTab) }.getOrNull()?.takeIf { it in visibleTabs } ?: RibbonTab.HOME
    // The contextual tab goes away with the selection; don't pop back open on the next one.
    LaunchedEffect(hasSelection) {
        if (!hasSelection && selectedTab == RibbonTab.ELEMENT.name) selectedTab = RibbonTab.HOME.name
    }
    val pickImage = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? -> uri?.let { viewModel.insertImageFromUri(context, it) } }
    val hasOptions = tool.usesColor || tool.hasWidth

    Column {
        AnimatedVisibility(
            visible = showOptions && hasOptions,
            enter = expandVertically(ExpressiveMotion.spatial()) + fadeIn(ExpressiveMotion.effects()),
            exit = shrinkVertically(ExpressiveMotion.spatial()) + fadeOut(ExpressiveMotion.effects()),
        ) {
            InkOptionsPanel(
                tool = tool,
                colorArgb = viewModel.inkColor,
                widthPt = viewModel.currentInkWidth(),
                onColor = { viewModel.changeInkColor(it) },
                onWidth = { viewModel.changeInkWidth(it) },
            )
        }
        AnimatedVisibility(
            visible = tool == InkTool.REDACT && textDraft == null,
            enter = expandVertically(ExpressiveMotion.spatial()) + fadeIn(ExpressiveMotion.effects()),
            exit = shrinkVertically(ExpressiveMotion.spatial()) + fadeOut(ExpressiveMotion.effects()),
        ) {
            RedactPanel(
                markCount = viewModel.redactMarks.size,
                hitCount = state.searchHits.size,
                onMarkHits = { viewModel.markSearchHits() },
                onUndoMark = { viewModel.removeLastRedactMark() },
                onClear = { viewModel.clearRedactMarks() },
                onApply = { confirmRedact = true },
            )
        }
        AnimatedVisibility(
            visible = showFind && textDraft == null,
            enter = expandVertically(ExpressiveMotion.spatial()) + fadeIn(ExpressiveMotion.effects()),
            exit = shrinkVertically(ExpressiveMotion.spatial()) + fadeOut(ExpressiveMotion.effects()),
        ) {
            FindPanel(
                query = findQuery,
                onQueryChange = { findQuery = it },
                searchedQuery = state.searchQuery,
                hitCount = state.searchHits.size,
                hitCurrent = state.searchCurrent,
                pageCount = state.searchResults.size,
                searching = state.busy != null,
                onSearch = {
                    val q = findQuery.trim()
                    if (q.isEmpty()) viewModel.clearSearch() else viewModel.search(q)
                },
                onPrev = { viewModel.stepSearch(forward = false) },
                onNext = { viewModel.stepSearch(forward = true) },
                onClose = {
                    showFind = false
                    viewModel.clearSearch()
                },
            )
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
            shadowElevation = 6.dp,
        ) {
            if (textDraft != null) {
                // Contextual "Text" ribbon: font, size, style and colour, always visible
                // here at the top - never hidden behind the keyboard. Shown the same way
                // whether this is a brand-new box or existing text (paragraph or saved
                // text box) reopened for editing, since both are typed straight on the
                // page via TextBoxOverlay.
                TextFormatBar(
                    draft = textDraft,
                    onChange = { viewModel.updateTextDraft(it) },
                    onDone = { viewModel.commitTextDraft() },
                    onDelete = { viewModel.discardTextDraft() },
                    flat = true,
                    libraryTick = state.fontCatalogTick,
                    onImportFont = { viewModel.importFont(context, it) },
                    modifier = Modifier.fillMaxWidth(),
                )
                return@Surface
            }
            Column(Modifier.padding(top = 10.dp, bottom = 12.dp)) {
                // The tab strip: an official connected button group, like the filter
                // group on the Recent screen.
                RibbonTabStrip(
                    tabs = visibleTabs,
                    active = activeTab,
                    modifier = Modifier.padding(horizontal = 12.dp),
                    onSelect = { rt ->
                        selectedTab = rt.name
                        // Jumping to a tab also arms its first tool, so the canvas gesture
                        // behaviour always matches what's shown. The File tab has no ink
                        // tool of its own, so it leaves whichever tool was active alone.
                        // The Element tab arms Select, so a stray drag can't draw over the
                        // element being worked on.
                        if (rt.tools.isNotEmpty() && tool !in rt.tools) {
                            viewModel.selectInkTool(rt.tools.first())
                        } else if (rt == RibbonTab.ELEMENT && tool != InkTool.SELECT) {
                            viewModel.selectInkTool(InkTool.SELECT)
                        }
                    },
                )
                Spacer(Modifier.height(10.dp))
                // The command row for the current tab: captioned tonal group cards.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (activeTab) {
                            RibbonTab.FILE -> {
                                // The File tab: no ink tool of its own, just page navigation,
                                // saving and sharing.
                                if (state.pageCount > 1) {
                                    RibbonGroup(label = stringResource(R.string.ribbon_group_page)) {
                                        FilledTonalIconButton(
                                            onClick = { viewModel.showPage(state.pageIndex - 1) },
                                            enabled = state.pageIndex > 0,
                                            shapes = IconButtonDefaults.shapes(),
                                        ) {
                                            Icon(
                                                Icons.Filled.ChevronLeft,
                                                contentDescription = stringResource(R.string.element_editor_prev_page),
                                            )
                                        }
                                        Text(
                                            "${state.pageIndex + 1} / ${state.pageCount}",
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier.padding(horizontal = 6.dp),
                                        )
                                        FilledTonalIconButton(
                                            onClick = { viewModel.showPage(state.pageIndex + 1) },
                                            enabled = state.pageIndex < state.pageCount - 1,
                                            shapes = IconButtonDefaults.shapes(),
                                        ) {
                                            Icon(
                                                Icons.Filled.ChevronRight,
                                                contentDescription = stringResource(R.string.element_editor_next_page),
                                            )
                                        }
                                        RibbonToolButton(
                                            icon = Icons.Filled.GridView,
                                            label = stringResource(R.string.ribbon_all_pages),
                                            selected = false,
                                            onClick = onShowPages,
                                        )
                                    }
                                }
                                RibbonGroup(label = stringResource(R.string.ribbon_group_save)) {
                                    SaveMenuButton(
                                        enabled = hasWork,
                                        canOverwrite = canOverwrite,
                                        onOverwrite = onOverwrite,
                                        onSaveCopy = onSaveCopy,
                                    )
                                }
                                RibbonGroup(label = stringResource(R.string.ribbon_group_share)) {
                                    RibbonToolButton(
                                        icon = Icons.Filled.Share,
                                        label = stringResource(R.string.ribbon_share),
                                        selected = false,
                                        enabled = state.hasDocument,
                                        onClick = { shareSnapshot(context, viewModel) },
                                    )
                                }
                                RibbonGroup(label = stringResource(R.string.ribbon_group_document)) {
                                    RibbonToolButton(
                                        icon = Icons.Filled.Close,
                                        label = stringResource(R.string.action_close),
                                        selected = false,
                                        onClick = onClose,
                                    )
                                }
                            }
                            RibbonTab.ELEMENT -> {
                                // Contextual: everything here acts on the selected element.
                                SelectionGroup(viewModel, selectedNode, selectedCaps)
                                RibbonGroup(label = stringResource(R.string.ribbon_group_color)) {
                                    ColorMenuButton(
                                        icon = Icons.Filled.FormatColorFill,
                                        label = stringResource(R.string.ribbon_fill),
                                        enabled = selectedCaps?.canFill == true,
                                        onPick = { viewModel.recolorSelected(context, fillArgb = it) },
                                    )
                                    ColorMenuButton(
                                        icon = Icons.Filled.BorderColor,
                                        label = stringResource(R.string.ribbon_outline),
                                        enabled = selectedCaps?.canStroke == true,
                                        onPick = { viewModel.recolorSelected(context, strokeArgb = it) },
                                    )
                                }
                                RibbonGroup(label = stringResource(R.string.ribbon_group_arrange)) {
                                    val canGeom = selectedCaps?.canGeom == true
                                    AlignMenuButton(
                                        enabled = canGeom,
                                        onAlign = { viewModel.alignSelected(it) },
                                    )
                                    RibbonToolButton(
                                        icon = Icons.Filled.RotateLeft,
                                        label = stringResource(R.string.ribbon_rotate_left),
                                        selected = false,
                                        enabled = canGeom,
                                        onClick = { viewModel.rotateSelected(clockwise = false) },
                                    )
                                    RibbonToolButton(
                                        icon = Icons.Filled.RotateRight,
                                        label = stringResource(R.string.ribbon_rotate_right),
                                        selected = false,
                                        enabled = canGeom,
                                        onClick = { viewModel.rotateSelected(clockwise = true) },
                                    )
                                }
                            }
                            else -> {
                                if (activeTab == RibbonTab.DRAW) {
                                    RibbonGroup(label = stringResource(R.string.ribbon_group_pens)) {
                                        PenPresets.forEach { p ->
                                            PenPresetButton(
                                                color = p.color,
                                                label = stringResource(p.labelRes),
                                                selected = tool == p.tool && viewModel.inkColor == p.color.toArgb(),
                                                onClick = {
                                                    viewModel.selectInkTool(p.tool)
                                                    viewModel.changeInkColor(p.color.toArgb())
                                                    p.widthPt?.let { viewModel.changeInkWidth(it) }
                                                },
                                            )
                                        }
                                    }
                                }
                                val groupedTools = activeTab.tools.groupBy { ToolGroup.getValue(it) }
                                groupedTools.entries.forEach { (groupLabel, tools) ->
                                    RibbonGroup(
                                        label = stringResource(groupLabel),
                                        trailing = if (activeTab == RibbonTab.INSERT) {
                                            {
                                                ImageInsertButton(
                                                    expanded = showImageMenu,
                                                    onExpandedChange = { showImageMenu = it },
                                                    onPickFromGallery = { pickImage.launch("image/*") },
                                                    onDrawSignature = { showSignature = true },
                                                )
                                            }
                                        } else null,
                                    ) {
                                        tools.forEach { t ->
                                            val def = toolDefByTool.getValue(t)
                                            RibbonToolButton(
                                                icon = def.icon,
                                                label = stringResource(def.label),
                                                selected = tool == t,
                                                onClick = { viewModel.selectInkTool(t) },
                                            )
                                        }
                                    }
                                }
                                if (activeTab == RibbonTab.HOME) {
                                    // Next to Redaction: it covers what redaction leaves in the file.
                                    RibbonGroup(label = stringResource(R.string.sanitize_group)) {
                                        RibbonToolButton(
                                            icon = Icons.Filled.CleaningServices,
                                            label = stringResource(R.string.sanitize_ribbon_button),
                                            selected = viewModel.sanitizeReport != null,
                                            enabled = state.hasDocument,
                                            onClick = { viewModel.scanForSanitize() },
                                        )
                                    }
                                    SelectionGroup(viewModel, selectedNode, selectedCaps)
                                    // Form fields are annotations, not page elements, so the selection
                                    // above cannot reach them; this lists them for deleting.
                                    RibbonGroup(label = stringResource(R.string.js_group_forms)) {
                                        RibbonToolButton(
                                            icon = Icons.Filled.CheckBox,
                                            label = stringResource(R.string.form_fields_btn),
                                            selected = false,
                                            enabled = state.formFields.isNotEmpty(),
                                            onClick = onShowFormFields,
                                        )
                                    }
                                    RibbonGroup(label = stringResource(R.string.ribbon_group_find)) {
                                        RibbonToolButton(
                                            icon = Icons.Filled.Search,
                                            label = stringResource(R.string.ribbon_find),
                                            selected = showFind,
                                            onClick = {
                                                showFind = !showFind
                                                if (!showFind) viewModel.clearSearch()
                                            },
                                        )
                                    }
                                }
                                if (activeTab == RibbonTab.INSERT) {
                                    StampsGroup(viewModel)
                                    PageMarksGroup(viewModel)
                                }
                            }
                        }
                    }
                    if (activeTab != RibbonTab.FILE && activeTab != RibbonTab.ELEMENT) {
                        // Pen colour / width. Checked while the options panel is open; the
                        // swatch itself is an official expressive shape.
                        val swatchShape = expressiveIconShape(2)
                        FilledTonalIconToggleButton(
                            checked = showOptions && hasOptions,
                            onCheckedChange = { showOptions = it },
                            enabled = hasOptions,
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .size(52.dp),
                            shapes = IconButtonDefaults.toggleableShapes(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(swatchShape)
                                    .background(
                                        Color(viewModel.inkColor)
                                            .copy(alpha = if (tool.usesColor) 1f else 0.38f),
                                    )
                                    .border(1.dp, MaterialTheme.colorScheme.outline, swatchShape),
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmRedact) {
        AlertDialog(
            onDismissRequest = { confirmRedact = false },
            title = { Text(stringResource(R.string.redact_confirm_title)) },
            text = { Text(stringResource(R.string.redact_confirm_text, viewModel.redactMarks.size)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRedact = false
                    viewModel.applyRedactions()
                }) { Text(stringResource(R.string.redact_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRedact = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    viewModel.sanitizeReport?.let { report ->
        sk.pdf.app.ui.components.SanitizeDialog(
            report = report,
            onDismiss = { viewModel.dismissSanitize() },
            onClean = { viewModel.applySanitize(it) },
        )
    }

    if (showSignature) {
        // Saved signatures (kept in the app) plus "new"; a new one is saved before it is placed.
        sk.pdf.app.ui.components.SignaturePickerDialog(
            onPick = { sig ->
                showSignature = false
                viewModel.insertBitmap(context, sk.pdf.app.domain.signature.SignatureStore.toBitmap(sig, 900))
            },
            onDismiss = { showSignature = false },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RibbonTabStrip(
    tabs: List<RibbonTab>,
    active: RibbonTab,
    onSelect: (RibbonTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        tabs.forEachIndexed { index, rt ->
            ToggleButton(
                checked = rt == active,
                onCheckedChange = { if (it) onSelect(rt) },
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.Tab },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    tabs.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(
                    text = stringResource(rt.labelRes),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A tonal "card" holding one captioned group of commands. */
@Composable
private fun RibbonGroup(
    label: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = ExpressiveShapes.Container,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                content()
                trailing?.invoke()
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/**
 * One tool: an official toggleable icon button. Unselected it is a pill, selected it
 * morphs to a rounded square in the primary colour (spring-driven by the motion scheme).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RibbonToolButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(horizontal = 2.dp),
    ) {
        FilledIconToggleButton(
            checked = selected,
            onCheckedChange = { onClick() },
            enabled = enabled,
            modifier = Modifier.size(width = 56.dp, height = 44.dp),
            shapes = IconButtonDefaults.toggleableShapes(),
            colors = IconButtonDefaults.filledIconToggleButtonColors(
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                checkedContainerColor = MaterialTheme.colorScheme.primary,
                checkedContentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            Icon(imageVector = icon, contentDescription = label)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            color = when {
                !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                selected -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun ImageInsertButton(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onPickFromGallery: () -> Unit,
    onDrawSignature: () -> Unit,
) {
    Box {
        RibbonToolButton(
            icon = Icons.Filled.AddPhotoAlternate,
            label = stringResource(R.string.element_editor_tool_image),
            selected = false,
            onClick = { onExpandedChange(true) },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            shape = ExpressiveShapes.Container,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.element_editor_image_gallery)) },
                onClick = { onExpandedChange(false); onPickFromGallery() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.element_editor_image_signature)) },
                onClick = { onExpandedChange(false); onDrawSignature() },
            )
        }
    }
}

/** A pen preset: a colour swatch with a caption, in the same slot as a tool button. */
@Composable
private fun PenPresetButton(
    color: Color,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(horizontal = 2.dp),
    ) {
        Box(
            modifier = Modifier.size(width = 56.dp, height = 44.dp),
            contentAlignment = Alignment.Center,
        ) {
            ColorSwatch(color = color, selected = selected, onClick = onClick, size = 32.dp)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Edit / duplicate / copy text / delete for the selected element. Shown on Home and again
 * on the Element tab; everything is greyed out while nothing is selected.
 */
@Composable
private fun SelectionGroup(
    viewModel: ElementEditorViewModel,
    node: DrawNode?,
    caps: EditCaps?,
) {
    val context = LocalContext.current
    RibbonGroup(label = stringResource(R.string.ribbon_group_selection)) {
        RibbonToolButton(
            icon = Icons.Filled.Edit,
            label = stringResource(R.string.action_edit),
            selected = false,
            enabled = node != null && node.kind != NodeKind.GROUP,
            onClick = { node?.let { viewModel.beginEdit(it.id) } },
        )
        RibbonToolButton(
            icon = Icons.Filled.ContentCopy,
            label = stringResource(R.string.element_editor_duplicate),
            selected = false,
            enabled = caps?.canGeom == true,
            onClick = { viewModel.duplicateSelected(DUPLICATE_OFFSET_PT, -DUPLICATE_OFFSET_PT) },
        )
        RibbonToolButton(
            icon = Icons.Filled.CopyAll,
            label = stringResource(R.string.ribbon_copy_text),
            selected = false,
            enabled = node?.text != null,
            onClick = { viewModel.copySelectedText(context) },
        )
        RibbonToolButton(
            icon = Icons.Filled.Delete,
            label = stringResource(R.string.action_delete),
            selected = false,
            enabled = node != null,
            onClick = { viewModel.deleteSelected() },
        )
    }
}

/** A tool-style button that opens a small palette; picking a swatch closes it. */
@Composable
private fun ColorMenuButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onPick: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        RibbonToolButton(
            icon = icon,
            label = label,
            selected = false,
            enabled = enabled,
            onClick = { expanded = true },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = ExpressiveShapes.Container,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                InkPalette.chunked(4).forEach { rowColors ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowColors.forEach { c ->
                            ColorSwatch(
                                color = c,
                                selected = false,
                                onClick = {
                                    expanded = false
                                    onPick(c.toArgb())
                                },
                                size = 36.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Align-to-page menu: left / centre / right and top / middle / bottom. */
@Composable
private fun AlignMenuButton(
    enabled: Boolean,
    onAlign: (ElementAlign) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        RibbonToolButton(
            icon = Icons.Filled.AlignHorizontalCenter,
            label = stringResource(R.string.ribbon_align),
            selected = false,
            enabled = enabled,
            onClick = { expanded = true },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = ExpressiveShapes.Container,
        ) {
            AlignOptions.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option.labelRes)) },
                    leadingIcon = { Icon(option.icon, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onAlign(option.align)
                    },
                )
            }
        }
    }
}

/** Shown while the Redact tool is armed: how many areas are marked and the apply button. */
@Composable
private fun RedactPanel(
    markCount: Int,
    hitCount: Int,
    onMarkHits: () -> Unit,
    onUndoMark: () -> Unit,
    onClear: () -> Unit,
    onApply: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (markCount == 0) stringResource(R.string.redact_hint)
                else stringResource(R.string.redact_marked, markCount),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (hitCount > 0) {
                    TextButton(onClick = onMarkHits) { Text(stringResource(R.string.redact_mark_matches, hitCount)) }
                }
                if (markCount > 0) {
                    TextButton(onClick = onUndoMark) { Text(stringResource(R.string.redact_undo_mark)) }
                    TextButton(onClick = onClear) { Text(stringResource(R.string.action_clear)) }
                }
                Spacer(Modifier.weight(1f))
                Button(enabled = markCount > 0, onClick = onApply) { Text(stringResource(R.string.redact_apply)) }
            }
        }
    }
}

/** Insert > Page marks: text added to every page (watermark, page numbers, header/footer). */
@Composable
private fun PageMarksGroup(viewModel: ElementEditorViewModel) {
    var open by remember { mutableStateOf<PageMarkKind?>(null) }
    RibbonGroup(label = stringResource(R.string.ribbon_group_pagemarks)) {
        RibbonToolButton(
            icon = Icons.Filled.BrandingWatermark,
            label = stringResource(R.string.ribbon_page_watermark),
            selected = false,
            onClick = { open = PageMarkKind.WATERMARK },
        )
        RibbonToolButton(
            icon = Icons.Filled.FormatListNumbered,
            label = stringResource(R.string.ribbon_page_numbers),
            selected = false,
            onClick = { open = PageMarkKind.NUMBERS },
        )
        RibbonToolButton(
            icon = Icons.Filled.VerticalAlignTop,
            label = stringResource(R.string.ribbon_page_header),
            selected = false,
            onClick = { open = PageMarkKind.HEADER },
        )
    }
    open?.let { kind ->
        PageMarkDialog(
            kind = kind,
            onDismiss = { open = null },
            onApply = { mark ->
                open = null
                viewModel.applyPageMark(mark)
            },
        )
    }
}

/** Insert > Stamps: today's date, a text stamp menu, and a tick / cross. */
@Composable
private fun StampsGroup(viewModel: ElementEditorViewModel) {
    var menuOpen by remember { mutableStateOf(false) }
    RibbonGroup(label = stringResource(R.string.ribbon_group_stamps)) {
        RibbonToolButton(
            icon = Icons.Filled.Event,
            label = stringResource(R.string.ribbon_stamp_date),
            selected = false,
            onClick = { viewModel.insertDateStamp() },
        )
        Box {
            RibbonToolButton(
                icon = Icons.Filled.Verified,
                label = stringResource(R.string.ribbon_stamp_menu),
                selected = false,
                onClick = { menuOpen = true },
            )
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                shape = ExpressiveShapes.Container,
            ) {
                StampOptions.forEach { (textRes, argb) ->
                    val text = stringResource(textRes)
                    DropdownMenuItem(
                        text = { Text(text) },
                        onClick = {
                            menuOpen = false
                            viewModel.insertStamp(text, argb)
                        },
                    )
                }
            }
        }
        RibbonToolButton(
            icon = Icons.Filled.Check,
            label = stringResource(R.string.ribbon_stamp_check),
            selected = false,
            onClick = { viewModel.insertSymbolStamp(check = true) },
        )
        RibbonToolButton(
            icon = Icons.Filled.Close,
            label = stringResource(R.string.ribbon_stamp_cross),
            selected = false,
            onClick = { viewModel.insertSymbolStamp(check = false) },
        )
    }
}

/**
 * Find-in-document bar that hangs under the app bar like the pen options panel. The search
 * finds every occurrence; each one is highlighted on the page and the arrows step through
 * them in document order, turning pages as needed.
 */
@Composable
private fun FindPanel(
    query: String,
    onQueryChange: (String) -> Unit,
    searchedQuery: String,
    hitCount: Int,
    hitCurrent: Int,
    pageCount: Int,
    searching: Boolean,
    onSearch: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val current = searchedQuery.isNotBlank() && searchedQuery == query.trim() && !searching
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = ExpressiveShapes.Container,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 4.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.ribbon_find_hint)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    shape = RoundedCornerShape(28.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        focus.clearFocus()
                        onSearch()
                    }),
                )
                Spacer(Modifier.size(4.dp))
                IconButton(onClick = onClose, shapes = IconButtonDefaults.shapes()) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.ribbon_find_close),
                    )
                }
            }
            if (current) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when {
                            hitCount == 0 -> stringResource(R.string.ribbon_find_no_matches)
                            hitCurrent >= 0 -> stringResource(
                                R.string.ribbon_find_match, hitCurrent + 1, hitCount, pageCount,
                            )
                            else -> stringResource(R.string.ribbon_find_pages, pageCount)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                    FilledTonalIconButton(
                        onClick = onPrev,
                        enabled = hitCount > 0,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            Icons.Filled.ChevronLeft,
                            contentDescription = stringResource(R.string.ribbon_find_prev),
                        )
                    }
                    FilledTonalIconButton(
                        onClick = onNext,
                        enabled = hitCount > 0,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            Icons.Filled.ChevronRight,
                            contentDescription = stringResource(R.string.ribbon_find_next),
                        )
                    }
                }
            }
        }
    }
}

// Writes the edited document to a cache file and hands it to the system share sheet.
private fun shareSnapshot(context: Context, viewModel: ElementEditorViewModel) {
    viewModel.exportSnapshot(
        context,
        onReady = { file ->
            try {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(
                    send, context.getString(R.string.element_editor_share_title),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(chooser)
            } catch (_: Exception) {
                Toast.makeText(context, R.string.element_editor_share_failed, Toast.LENGTH_SHORT).show()
            }
        },
        onError = {
            Toast.makeText(context, R.string.element_editor_share_failed, Toast.LENGTH_SHORT).show()
        },
    )
}
