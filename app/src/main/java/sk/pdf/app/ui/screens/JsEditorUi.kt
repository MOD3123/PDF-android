// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package sk.pdf.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import sk.pdf.app.domain.operations.IssueCode
import sk.pdf.app.domain.operations.IssueLevel
import sk.pdf.app.domain.operations.JsKind
import sk.pdf.app.domain.operations.LintResult
import sk.pdf.app.domain.operations.ScriptEditor
import sk.pdf.app.domain.operations.ScriptEntry
import sk.pdf.app.domain.operations.ScriptIssue
import sk.pdf.app.domain.operations.ScriptLint
import sk.pdf.app.domain.operations.ScriptScan
import sk.pdf.app.domain.operations.ScriptTarget
import sk.pdf.app.elementeditor.engine.FormFieldItem
import sk.pdf.app.elementeditor.ui.formKindLabel

// The JavaScript section of the element editor: what scripts a PDF carries, and the means to
// change, add, remove and statically check them. Nothing here ever runs a script - a PDF script
// can reach the network, files and the viewer's menus, so this app does not execute them.

private sealed interface ScriptScreen {
    object Overview : ScriptScreen
    object Add : ScriptScreen
    class Edit(val key: String) : ScriptScreen
    class New(val target: ScriptTarget, val subtitle: String) : ScriptScreen
}

/** Which JavaScript tool is open; each has its own window in Tools. */
enum class JsMode(val titleRes: Int, val descRes: Int) {
    VIEW(R.string.tool_js_view, R.string.desc_js_view),
    EDIT(R.string.tool_js_edit, R.string.desc_js_edit),
    ADD(R.string.tool_js_add, R.string.desc_js_add),
    DEBUG(R.string.tool_js_debug, R.string.desc_js_debug);

    // Opened only to look at: nothing can be changed.
    val readOnly: Boolean get() = this == VIEW || this == DEBUG
}

/** What the script screens need from whoever holds the document. */
interface ScriptHost {
    val scan: ScriptScan?
    val fieldNames: Set<String>
    val busy: Boolean
    val pageCount: Int
    fun fieldsOnPage(page: Int): List<FormFieldItem>
    fun save(key: String, code: String, onResult: (Boolean) -> Unit)
    fun delete(key: String, onResult: (Boolean) -> Unit)
    fun add(target: ScriptTarget, code: String, onResult: (String?) -> Unit)
}

@Composable
fun ScriptManagerContent(
    host: ScriptHost,
    mode: JsMode,
    canSaveCopy: Boolean,
    onSaveCopy: () -> Unit,
    onClose: () -> Unit,
) {
    val scan = host.scan
    var screen by remember { mutableStateOf<ScriptScreen>(if (mode == JsMode.ADD) ScriptScreen.Add else ScriptScreen.Overview) }
    var editorDirty by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val goBack: () -> Unit = {
        when {
            screen is ScriptScreen.Overview -> onClose()
            editorDirty -> confirmDiscard = true
            else -> screen = ScriptScreen.Overview
        }
    }
    BackHandler(onBack = goBack)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        when (val s = screen) {
            ScriptScreen.Overview -> OverviewScreen(
                entries = scan?.entries,
                hasXfa = scan?.hasXfa == true,
                fieldNames = host.fieldNames,
                canSaveCopy = canSaveCopy && !mode.readOnly,
                onSaveCopy = onSaveCopy,
                mode = mode,
                onOpen = { screen = ScriptScreen.Edit(it.key) },
                onAdd = { screen = ScriptScreen.Add },
                onClose = onClose,
            )
            ScriptScreen.Add -> AddScreen(
                host = host,
                onBack = { if (mode == JsMode.ADD) onClose() else screen = ScriptScreen.Overview },
                onContinue = { target, subtitle -> screen = ScriptScreen.New(target, subtitle) },
            )
            is ScriptScreen.Edit -> {
                val entry = scan?.entries?.firstOrNull { it.key == s.key }
                if (entry == null) {
                    if (scan != null && !host.busy) {
                        LaunchedEffect(s.key) { screen = ScriptScreen.Overview }
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                } else {
                    EditorScreen(
                        host = host,
                        mode = mode,
                        entry = entry,
                        target = null,
                        subtitle = describe(entry),
                        onBack = goBack,
                        onDirtyChange = { editorDirty = it },
                        onCreated = {},
                        onDeleted = { editorDirty = false; screen = ScriptScreen.Overview },
                    )
                }
            }
            is ScriptScreen.New -> EditorScreen(
                host = host,
                mode = mode,
                entry = null,
                target = s.target,
                subtitle = s.subtitle,
                onBack = goBack,
                onDirtyChange = { editorDirty = it },
                onCreated = { key -> editorDirty = false; screen = ScriptScreen.Edit(key) },
                onDeleted = {},
            )
        }
    }

    if (confirmDiscard) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.js_discard_title)) },
            text = { Text(stringResource(R.string.js_discard_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    editorDirty = false
                    screen = ScriptScreen.Overview
                }) { Text(stringResource(R.string.js_discard), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

// ---- Warning ------------------------------------------------------------------------------

/** The notice that scripts are never run here. Shown on every screen of the section. */
@Composable
fun JsWarningBanner(modifier: Modifier = Modifier, compact: Boolean = false) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Warning, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    stringResource(R.string.js_warning_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(if (compact) R.string.js_warning_short else R.string.js_warning_body),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

// ---- Overview -----------------------------------------------------------------------------

@Composable
private fun OverviewScreen(
    entries: List<ScriptEntry>?,
    hasXfa: Boolean,
    fieldNames: Set<String>,
    canSaveCopy: Boolean,
    onSaveCopy: () -> Unit,
    mode: JsMode,
    onOpen: (ScriptEntry) -> Unit,
    onAdd: () -> Unit,
    onClose: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(mode.titleRes)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                    }
                },
                actions = {
                    if (mode != JsMode.VIEW && mode != JsMode.DEBUG) IconButton(onClick = onSaveCopy, enabled = canSaveCopy) {
                        Icon(Icons.Filled.Save, contentDescription = stringResource(R.string.js_save_copy))
                    }
                },
            )
        },
        floatingActionButton = {
            if (mode == JsMode.ADD) ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.js_add_script)) },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            JsWarningBanner(Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            when {
                entries == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (hasXfa) {
                        item {
                            Text(
                                stringResource(R.string.js_xfa),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(4.dp),
                            )
                        }
                    }
                    if (entries.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.js_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    items(entries, key = { it.key }) { e -> ScriptRow(e, fieldNames, onClick = { onOpen(e) }) }
                }
            }
        }
    }
}

@Composable
private fun ScriptRow(entry: ScriptEntry, fieldNames: Set<String>, onClick: () -> Unit) {
    val lint = remember(entry.code, fieldNames) { ScriptLint.analyze(entry.code, fieldNames) }
    val preview = remember(entry.code) {
        entry.code.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
    }
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    describe(entry),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (lint.errors > 0) {
                    Icon(Icons.Filled.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                } else if (lint.warnings > 0) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
                }
            }
            if (preview.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    preview,
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// A one-line description of where a script sits: "Page event · Page opened · Page 3".
@Composable
private fun describe(entry: ScriptEntry): String {
    val parts = ArrayList<String>()
    parts.add(kindLabel(entry.kind))
    entry.owner?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
    triggerLabel(entry.kind, entry.trigger)?.let { parts.add(it) }
    entry.page?.let { parts.add(stringResource(R.string.js_page_n, it)) }
    return parts.joinToString(" · ")
}

@Composable
private fun kindLabel(kind: JsKind): String = stringResource(
    when (kind) {
        JsKind.NAMED -> R.string.js_kind_named
        JsKind.OPEN_ACTION -> R.string.js_kind_open
        JsKind.DOCUMENT_EVENT -> R.string.js_kind_document
        JsKind.PAGE_EVENT -> R.string.js_kind_page
        JsKind.ANNOTATION_ACTION -> R.string.js_kind_action
        JsKind.ANNOTATION_EVENT -> R.string.js_kind_field
        JsKind.BOOKMARK -> R.string.js_kind_bookmark
        JsKind.XFA -> R.string.js_kind_xfa
    },
)

private fun triggerRes(kind: JsKind, key: String?): Int? = when (kind) {
    JsKind.DOCUMENT_EVENT -> when (key) {
        "WC" -> R.string.js_trg_wc
        "WS" -> R.string.js_trg_ws
        "DS" -> R.string.js_trg_ds
        "WP" -> R.string.js_trg_wp
        "DP" -> R.string.js_trg_dp
        else -> null
    }
    JsKind.PAGE_EVENT -> when (key) {
        "O" -> R.string.js_trg_page_open
        "C" -> R.string.js_trg_page_close
        else -> null
    }
    JsKind.ANNOTATION_EVENT -> when (key) {
        "K" -> R.string.js_trg_keystroke
        "F" -> R.string.js_trg_format
        "V" -> R.string.js_trg_validate
        "C" -> R.string.js_trg_calculate
        "Fo" -> R.string.js_trg_focus
        "Bl" -> R.string.js_trg_blur
        "E" -> R.string.js_trg_enter
        "X" -> R.string.js_trg_exit
        "D" -> R.string.js_trg_down
        "U" -> R.string.js_trg_up
        "PO" -> R.string.js_trg_page_open
        "PC" -> R.string.js_trg_page_close
        "PV" -> R.string.js_trg_pv
        "PI" -> R.string.js_trg_pi
        else -> null
    }
    JsKind.ANNOTATION_ACTION, JsKind.BOOKMARK -> if (key == "A") R.string.js_trg_click else null
    else -> null
}

@Composable
private fun triggerLabel(kind: JsKind, key: String?): String? =
    if (key == null) null else triggerRes(kind, key)?.let { stringResource(it) } ?: key

// ---- Add ----------------------------------------------------------------------------------

private enum class AddScope { NAMED, OPEN, DOCUMENT, PAGE, FIELD }

@Composable
private fun AddScreen(
    host: ScriptHost,
    onBack: () -> Unit,
    onContinue: (ScriptTarget, String) -> Unit,
) {
    var scope by remember { mutableStateOf(AddScope.NAMED) }
    // A page or field event belongs to one page; there is no "current page" in a tool.
    var pageIndex by remember { mutableStateOf(0) }
    val formFields = remember(pageIndex, host.scan) { host.fieldsOnPage(pageIndex) }
    var name by remember { mutableStateOf("Script") }
    var docTrigger by remember { mutableStateOf(ScriptEditor.DOCUMENT_TRIGGERS.first()) }
    var pageTrigger by remember { mutableStateOf(ScriptEditor.PAGE_TRIGGERS.first()) }
    var fieldIndex by remember(pageIndex) { mutableStateOf(formFields.firstOrNull()?.index) }
    var fieldTrigger by remember { mutableStateOf(ScriptEditor.FIELD_TRIGGERS.first()) }

    val chosenField = formFields.firstOrNull { it.index == fieldIndex }
    val canContinue = when (scope) {
        AddScope.NAMED -> name.isNotBlank()
        AddScope.FIELD -> chosenField != null
        else -> true
    }
    val namedLabel = kindLabel(JsKind.NAMED)
    val openLabel = kindLabel(JsKind.OPEN_ACTION)
    val docLabel = kindLabel(JsKind.DOCUMENT_EVENT)
    val pageLabel = kindLabel(JsKind.PAGE_EVENT)
    val docTriggerLabel = triggerLabel(JsKind.DOCUMENT_EVENT, docTrigger).orEmpty()
    val pageTriggerLabel = triggerLabel(JsKind.PAGE_EVENT, pageTrigger).orEmpty()
    val fieldTriggerLabel = triggerLabel(JsKind.ANNOTATION_EVENT, fieldTrigger).orEmpty()
    val pageN = stringResource(R.string.js_page_n, pageIndex + 1)
    val unnamed = stringResource(R.string.form_field_unnamed)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.js_add_script)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.action_cancel))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            JsWarningBanner(compact = true)
            Text(stringResource(R.string.js_where), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))

            ScopeRow(scope == AddScope.NAMED, namedLabel) { scope = AddScope.NAMED }
            if (scope == AddScope.NAMED) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.js_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ScopeRow(scope == AddScope.OPEN, openLabel) { scope = AddScope.OPEN }
            ScopeRow(scope == AddScope.DOCUMENT, docLabel) { scope = AddScope.DOCUMENT }
            if (scope == AddScope.DOCUMENT) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScriptEditor.DOCUMENT_TRIGGERS.forEach { t ->
                        FilterChip(
                            selected = docTrigger == t,
                            onClick = { docTrigger = t },
                            label = { Text(triggerLabel(JsKind.DOCUMENT_EVENT, t).orEmpty()) },
                        )
                    }
                }
            }
            ScopeRow(scope == AddScope.PAGE, pageLabel) { scope = AddScope.PAGE }
            if (scope == AddScope.PAGE) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScriptEditor.PAGE_TRIGGERS.forEach { t ->
                        FilterChip(
                            selected = pageTrigger == t,
                            onClick = { pageTrigger = t },
                            label = { Text(triggerLabel(JsKind.PAGE_EVENT, t).orEmpty()) },
                        )
                    }
                }
            }
            ScopeRow(scope == AddScope.FIELD, kindLabel(JsKind.ANNOTATION_EVENT)) { scope = AddScope.FIELD }
            if (scope == AddScope.PAGE || scope == AddScope.FIELD) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { pageIndex = (pageIndex - 1).coerceAtLeast(0) }, enabled = pageIndex > 0) {
                        Icon(Icons.Filled.ChevronLeft, contentDescription = null)
                    }
                    Text("$pageN / ${host.pageCount}", style = MaterialTheme.typography.titleSmall)
                    IconButton(
                        onClick = { pageIndex = (pageIndex + 1).coerceAtMost(host.pageCount - 1) },
                        enabled = pageIndex < host.pageCount - 1,
                    ) { Icon(Icons.Filled.ChevronRight, contentDescription = null) }
                }
            }
            if (scope == AddScope.FIELD) {
                if (formFields.isEmpty()) {
                    Text(
                        stringResource(R.string.js_no_fields),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(stringResource(R.string.js_field), style = MaterialTheme.typography.labelLarge)
                    formFields.forEach { f ->
                        ScopeRow(
                            selected = f.index == fieldIndex,
                            label = "${f.name.ifEmpty { unnamed }} · ${formKindLabel(f.kind)}",
                        ) { fieldIndex = f.index }
                    }
                    Text(stringResource(R.string.js_trigger), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScriptEditor.FIELD_TRIGGERS.forEach { t ->
                            FilterChip(
                                selected = fieldTrigger == t,
                                onClick = { fieldTrigger = t },
                                label = { Text(triggerLabel(JsKind.ANNOTATION_EVENT, t).orEmpty()) },
                            )
                        }
                    }
                }
            }

            Button(
                onClick = {
                    when (scope) {
                        AddScope.NAMED -> onContinue(ScriptTarget.Named(name.trim()), "$namedLabel · ${name.trim()}")
                        AddScope.OPEN -> onContinue(ScriptTarget.Open, openLabel)
                        AddScope.DOCUMENT -> onContinue(ScriptTarget.DocumentEvent(docTrigger), "$docLabel · $docTriggerLabel")
                        AddScope.PAGE -> onContinue(
                            ScriptTarget.PageEvent(pageIndex, pageTrigger), "$pageLabel · $pageTriggerLabel · $pageN",
                        )
                        AddScope.FIELD -> chosenField?.let { f ->
                            onContinue(
                                ScriptTarget.FieldEvent(pageIndex, f.index, fieldTrigger),
                                "${f.name.ifEmpty { unnamed }} · $fieldTriggerLabel · $pageN",
                            )
                        }
                    }
                },
                enabled = canContinue,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) { Text(stringResource(R.string.js_continue)) }
        }
    }
}

@Composable
private fun ScopeRow(selected: Boolean, label: String, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---- Editor + debugger --------------------------------------------------------------------

@Composable
private fun EditorScreen(
    host: ScriptHost,
    mode: JsMode,
    entry: ScriptEntry?,
    target: ScriptTarget?,
    subtitle: String,
    onBack: () -> Unit,
    onDirtyChange: (Boolean) -> Unit,
    onCreated: (String) -> Unit,
    onDeleted: () -> Unit,
) {
    val initial = entry?.code ?: ""
    var tfv by remember(entry?.key) { mutableStateOf(TextFieldValue(initial)) }
    // What the document holds; changes when Save succeeds.
    var savedCode by remember(entry?.key) { mutableStateOf(initial) }
    var saving by remember { mutableStateOf(false) }
    // Existing scripts open for viewing; Edit unlocks them. A new script is typed straight away.
    var editing by remember(entry?.key) { mutableStateOf(entry == null || mode == JsMode.EDIT || mode == JsMode.ADD) }
    var tab by remember { mutableStateOf(if (mode == JsMode.DEBUG) 1 else 0) }
    var confirmDelete by remember { mutableStateOf(false) }
    var focusTick by remember { mutableStateOf(0) }
    val focus = remember { FocusRequester() }

    val changed = tfv.text != savedCode
    LaunchedEffect(changed) { onDirtyChange(changed) }

    // The check runs a moment after typing stops, off the main thread.
    val fieldNames = host.fieldNames
    var lint by remember(entry?.key) { mutableStateOf<LintResult?>(null) }
    LaunchedEffect(tfv.text, fieldNames) {
        if (lint != null) delay(350)
        lint = withContext(Dispatchers.Default) { ScriptLint.analyze(tfv.text, fieldNames) }
    }
    val issueCount = lint?.issues?.count { it.level != IssueLevel.INFO } ?: 0

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            stringResource(if (entry == null) R.string.js_editor_new else R.string.js_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.action_cancel))
                    }
                },
                actions = {
                    if (entry != null && !editing && !mode.readOnly) {
                        IconButton(onClick = { editing = true }) {
                            Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.js_edit))
                        }
                    }
                    if (entry != null && !mode.readOnly) {
                        IconButton(onClick = { confirmDelete = true }, enabled = !saving) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    if (editing) IconButton(
                        onClick = {
                            saving = true
                            val code = tfv.text
                            if (entry != null) {
                                host.save(entry.key, code) { ok ->
                                    saving = false
                                    if (ok) savedCode = code
                                }
                            } else if (target != null) {
                                host.add(target, code) { key ->
                                    saving = false
                                    if (key != null) onCreated(key)
                                }
                            }
                        },
                        enabled = changed && !saving && (entry != null || tfv.text.isNotBlank()),
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = stringResource(R.string.action_save))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            JsWarningBanner(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), compact = true)
            TabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    text = { Text(stringResource(R.string.js_tab_code)) },
                    icon = { Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(18.dp)) },
                )
                if (mode != JsMode.VIEW) Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = {
                        Text(
                            stringResource(R.string.js_tab_debug) + if (issueCount > 0) " ($issueCount)" else "",
                        )
                    },
                    icon = { Icon(Icons.Filled.BugReport, contentDescription = null, modifier = Modifier.size(18.dp)) },
                )
            }
            if (tab == 0) {
                CodeTab(
                    value = tfv,
                    readOnly = !editing,
                    onValueChange = { tfv = it },
                    focus = focus,
                    focusTick = focusTick,
                )
            } else {
                DebugTab(
                    lint = lint,
                    fieldNames = fieldNames,
                    onJump = { offset ->
                        tfv = tfv.copy(selection = TextRange(offset.coerceIn(0, tfv.text.length)))
                        tab = 0
                        focusTick++
                    },
                )
            }
        }
    }

    if (confirmDelete && entry != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.js_delete_title)) },
            text = { Text(stringResource(R.string.js_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    saving = true
                    host.delete(entry.key) { ok ->
                        saving = false
                        if (ok) onDeleted()
                    }
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun CodeTab(
    value: TextFieldValue,
    readOnly: Boolean,
    onValueChange: (TextFieldValue) -> Unit,
    focus: FocusRequester,
    focusTick: Int,
) {
    LaunchedEffect(focusTick) { if (focusTick > 0) runCatching { focus.requestFocus() } }
    val cursor = value.selection.start.coerceIn(0, value.text.length)
    val before = value.text.substring(0, cursor)
    val line = before.count { it == '\n' } + 1
    val col = cursor - (before.lastIndexOf('\n') + 1) + 1
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            readOnly = readOnly,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .focusRequester(focus),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
            placeholder = { Text(stringResource(R.string.js_editor_hint), fontFamily = FontFamily.Monospace) },
            shape = RoundedCornerShape(14.dp),
        )
        Text(
            stringResource(R.string.js_cursor, line, col) + " · " + stringResource(R.string.js_chars, value.text.length),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun DebugTab(
    lint: LintResult?,
    fieldNames: Set<String>,
    onJump: (Int) -> Unit,
) {
    if (lint == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (lint.issues.none { it.level != IssueLevel.INFO }) stringResource(R.string.js_dbg_ok)
                        else stringResource(R.string.js_dbg_summary, lint.errors, lint.warnings),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        stringResource(R.string.js_dbg_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        items(lint.issues) { issue -> IssueRow(issue, onClick = { onJump(issue.offset) }) }

        if (lint.functions.isNotEmpty() || lint.fieldRefs.isNotEmpty() || lint.eventUses.isNotEmpty() || lint.alerts > 0) {
            item {
                Text(
                    stringResource(R.string.js_dbg_outline),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 10.dp),
                )
                HorizontalDivider(Modifier.padding(top = 4.dp))
            }
        }
        if (lint.functions.isNotEmpty()) {
            item { OutlineHeader(stringResource(R.string.js_dbg_functions)) }
            items(lint.functions) { f -> OutlineRow("${f.name}()", ":${f.line}") { onJump(f.offset) } }
        }
        if (lint.fieldRefs.isNotEmpty()) {
            item { OutlineHeader(stringResource(R.string.js_dbg_fields)) }
            items(lint.fieldRefs) { f ->
                val missing = f.name !in fieldNames
                OutlineRow(
                    f.name,
                    if (missing) stringResource(R.string.js_dbg_field_missing) else ":${f.line}",
                    missing,
                ) { onJump(f.offset) }
            }
        }
        if (lint.eventUses.isNotEmpty()) {
            item { OutlineHeader(stringResource(R.string.js_dbg_events)) }
            items(lint.eventUses.distinctBy { it.name }) { e -> OutlineRow(e.name, ":${e.line}") { onJump(e.offset) } }
        }
        if (lint.alerts > 0) {
            item {
                Text(
                    stringResource(R.string.js_dbg_alerts, lint.alerts),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        item {
            Text(
                stringResource(R.string.js_dbg_howto),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 14.dp),
            )
        }
    }
}

@Composable
private fun OutlineHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun OutlineRow(name: String, trailing: String, warn: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name,
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            trailing,
            style = MaterialTheme.typography.labelSmall,
            color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun IssueRow(issue: ScriptIssue, onClick: () -> Unit) {
    val (icon, tint) = when (issue.level) {
        IssueLevel.ERROR -> Icons.Filled.Error to MaterialTheme.colorScheme.error
        IssueLevel.WARNING -> Icons.Filled.Warning to MaterialTheme.colorScheme.tertiary
        IssueLevel.INFO -> Icons.Filled.Info to MaterialTheme.colorScheme.primary
    }
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(issueText(issue), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(R.string.js_cursor, issue.line, issue.col),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun issueText(i: ScriptIssue): String {
    val arg = i.arg.orEmpty()
    return when (i.code) {
        IssueCode.UNTERMINATED_STRING -> stringResource(R.string.issue_unterminated_string)
        IssueCode.UNTERMINATED_COMMENT -> stringResource(R.string.issue_unterminated_comment)
        IssueCode.UNTERMINATED_TEMPLATE -> stringResource(R.string.issue_unterminated_template)
        IssueCode.UNEXPECTED_CLOSE -> stringResource(R.string.issue_unexpected_close, arg)
        IssueCode.MISMATCHED_CLOSE -> stringResource(R.string.issue_mismatched_close, arg)
        IssueCode.UNCLOSED_OPEN -> stringResource(R.string.issue_unclosed_open, arg)
        IssueCode.ASSIGN_IN_CONDITION -> stringResource(R.string.issue_assign_in_condition)
        IssueCode.ES6_SYNTAX -> stringResource(
            R.string.issue_es6,
            when (arg) { "arrow" -> "=>"; "template" -> "`…`"; else -> arg },
        )
        IssueCode.RISKY_API -> stringResource(R.string.issue_risky_api, arg)
        IssueCode.UNKNOWN_FIELD -> stringResource(R.string.issue_unknown_field, arg)
        IssueCode.DUPLICATE_FUNCTION -> stringResource(R.string.issue_duplicate_function, arg)
        IssueCode.EMPTY_SCRIPT -> stringResource(R.string.issue_empty)
    }
}
