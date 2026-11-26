// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.elementeditor.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import sk.pdf.app.util.NavigationGuard
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.HideSource
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.ArrowRightAlt
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.StrikethroughS
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import sk.pdf.app.ui.theme.ExpressiveMotion
import sk.pdf.app.ui.theme.ExpressiveScope
import sk.pdf.app.ui.theme.ExpressiveShapes
import sk.pdf.app.ui.theme.expressiveIconShape
import sk.pdf.app.ui.theme.expressiveTone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import android.widget.Toast
import sk.pdf.app.R
import sk.pdf.app.elementeditor.ElementEditorViewModel
import sk.pdf.app.elementeditor.FontCatalog
import sk.pdf.app.elementeditor.PdfUiState
import sk.pdf.app.elementeditor.engine.Bounds
import sk.pdf.app.elementeditor.engine.ElementEditor
import sk.pdf.app.elementeditor.engine.Handle
import sk.pdf.app.elementeditor.engine.InkBaker
import sk.pdf.app.elementeditor.engine.NodeKind
import sk.pdf.app.elementeditor.engine.NoteEditor
import sk.pdf.app.elementeditor.engine.OBox
import sk.pdf.app.elementeditor.engine.ParsedPage
import sk.pdf.app.elementeditor.engine.PxBox
import sk.pdf.app.elementeditor.engine.TextSnap
import sk.pdf.app.elementeditor.engine.Vec
import sk.pdf.app.elementeditor.engine.TextBoxBaker
import sk.pdf.app.elementeditor.engine.findNode
import sk.pdf.app.elementeditor.engine.findParent

/**
 * Self-contained "select, edit or delete a PDF's actual text/image/shape
 * objects" tool, plus highlighter and marker drawing in the same mode: with a
 * pen active, one finger draws while a tap still picks an element. Ported from
 * a companion project's content-stream inspector; everything else (merge,
 * split, OCR, etc.) stays in this app's existing tools.
 */
@Composable
fun ElementEditorScreen(
    onNavigateBack: () -> Unit,
    initialUri: Uri? = null,
    // A tool to arm as soon as a document is open (the Tools > Redact entry uses this).
    startTool: InkTool? = null,
    // Called after the original file was overwritten, so the caller can reload it.
    onSaved: () -> Unit = {},
    viewModel: ElementEditorViewModel = viewModel(),
) {
    // Material 3 Expressive for the whole editor: springy motion scheme for every official
    // expressive component (buttons, toggles, loading indicator, dialogs, sheets).
    ExpressiveScope {
        ElementEditorContent(
            onNavigateBack = onNavigateBack,
            initialUri = initialUri,
            startTool = startTool,
            onSaved = onSaved,
            viewModel = viewModel,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ElementEditorContent(
    onNavigateBack: () -> Unit,
    initialUri: Uri?,
    startTool: InkTool?,
    onSaved: () -> Unit,
    viewModel: ElementEditorViewModel,
) {
    val context = LocalContext.current
    val state = viewModel.state
    // Element source viewer (inspector): hidden until the user taps the { } button.
    var showInspector by rememberSaveable { mutableStateOf(false) }
    var pendingUri by remember { mutableStateOf<Uri?>(null) }

    fun openUri(uri: Uri, password: String? = null) {
        pendingUri = uri
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Some providers don't support this; the document still opens fine.
        }
        viewModel.open(context, uri, password)
    }

    LaunchedEffect(initialUri) {
        if (initialUri != null && !state.hasDocument && pendingUri == null) {
            openUri(initialUri)
        }
    }

    LaunchedEffect(state.hasDocument) {
        if (state.hasDocument && startTool != null) viewModel.selectInkTool(startTool)
    }

    // Set while "Save" from the unsaved-changes dialog is in flight: once the document is
    // written, the screen is left (or the pending navigation, e.g. a bottom-nav tap, runs).
    var leaveAfterSave by remember { mutableStateOf(false) }
    var saveStarted by remember { mutableStateOf(false) }
    var pendingNav by remember { mutableStateOf<(() -> Unit)?>(null) }

    val openLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let { openUri(it) } }
    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        if (uri != null) viewModel.saveCopy(context, uri) else { leaveAfterSave = false; saveStarted = false }
    }
    val originalUri = pendingUri ?: initialUri
    val copyName = state.fileName.removeSuffix(".pdf").ifBlank { "edited" } + "_edited.pdf"
    var showOverwriteConfirm by remember { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }

    val configuration = LocalConfiguration.current
    val landscape = configuration.screenWidthDp > configuration.screenHeightDp
    var dock by remember(landscape) { mutableStateOf(if (landscape) Dock.SIDE else Dock.BOTTOM) }
    var transparent by rememberSaveable { mutableStateOf(false) }
    var bottomHeight by remember { mutableStateOf(300.dp) }
    var sideWidth by remember { mutableStateOf(340.dp) }
    val density = LocalDensity.current
    val sizeDp = if (dock == Dock.BOTTOM) bottomHeight else sideWidth
    val onResize: (Float) -> Unit = { delta ->
        if (dock == Dock.BOTTOM) {
            bottomHeight = with(density) { (bottomHeight.toPx() - delta).toDp() }.coerceIn(140.dp, 600.dp)
        } else {
            sideWidth = with(density) { (sideWidth.toPx() - delta).toDp() }.coerceIn(240.dp, 600.dp)
        }
    }

    var fitMode by remember { mutableStateOf(FitMode.WIDTH) }
    LaunchedEffect(state.documentToken) { fitMode = FitMode.WIDTH }

    // Selecting a page from the grid opens it full-screen with its own ribbon; a fresh
    // document always starts on the grid rather than jumping straight into page 1.
    var pageGridMode by rememberSaveable(state.documentToken) { mutableStateOf(true) }

    // A box that is still being typed counts as unsaved work too.
    val hasWork = state.dirty || viewModel.textDraft?.text?.isNotBlank() == true

    fun leave() {
        if (initialUri != null) onNavigateBack() else viewModel.closeDocument()
    }

    // Unsaved edits are only ever in memory, so ask before throwing them away.
    fun requestLeave() {
        if (hasWork) showDiscardConfirm = true else leave()
    }

    // Bottom navigation (and any other navigation that bypasses the back handler) asks the
    // editor first, so unsaved edits are never dropped silently.
    val currentHasWork by rememberUpdatedState(hasWork)
    val currentBusy by rememberUpdatedState(state.busy != null)
    DisposableEffect(state.hasDocument) {
        val interceptor: (() -> Unit) -> Boolean = { proceed ->
            if (viewModel.state.hasDocument && currentHasWork && !currentBusy) {
                pendingNav = proceed
                showDiscardConfirm = true
                true
            } else {
                false
            }
        }
        NavigationGuard.register(interceptor)
        onDispose { NavigationGuard.unregister(interceptor) }
    }

    fun finishLeaving() {
        val nav = pendingNav
        pendingNav = null
        viewModel.closeDocument()
        if (nav != null) nav() else if (initialUri != null) onNavigateBack()
    }

    LaunchedEffect(leaveAfterSave, state.dirty, state.busy) {
        if (!leaveAfterSave) return@LaunchedEffect
        if (state.busy != null) {
            saveStarted = true
        } else if (saveStarted && !state.dirty) {
            leaveAfterSave = false
            saveStarted = false
            finishLeaving()
        }
    }

    BackHandler(enabled = state.hasDocument) {
        if (state.busy == null) {
            if (!pageGridMode && state.pageCount > 1) {
                // Leave the single-page editor back to the page grid first, rather than
                // exiting the whole tool on the first back press.
                pageGridMode = true
            } else {
                requestLeave()
            }
        }
    }

    if (state.passwordRequired) {
        ElementEditorPasswordDialog(
            onConfirm = { pw -> pendingUri?.let { openUri(it, pw) } },
            onDismiss = { viewModel.closeDocument() },
        )
    }

    if (!state.hasDocument) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            stringResource(R.string.tool_element_editor),
                            style = MaterialTheme.typography.titleLargeEmphasized,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack, shapes = IconButtonDefaults.shapes()) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    },
                )
            },
        ) { inner ->
            Box(Modifier.fillMaxSize().padding(inner), contentAlignment = androidx.compose.ui.Alignment.Center) {
                if (state.loading) {
                    LoadingIndicator(Modifier.size(64.dp))
                } else {
                    val tone = expressiveTone(0)
                    Column(
                        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                        modifier = Modifier.padding(32.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(132.dp)
                                .clip(expressiveIconShape(0))
                                .background(tone.container),
                            contentAlignment = androidx.compose.ui.Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.EditNote,
                                contentDescription = null,
                                modifier = Modifier.size(64.dp),
                                tint = tone.onContainer,
                            )
                        }
                        Spacer(Modifier.height(24.dp))
                        Text(
                            stringResource(R.string.tool_element_editor),
                            style = MaterialTheme.typography.headlineMediumEmphasized,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.element_editor_empty_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(28.dp))
                        Button(
                            onClick = { openLauncher.launch(arrayOf("application/pdf")) },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.action_open_pdf))
                        }
                        state.error?.let { err ->
                            Spacer(Modifier.height(16.dp))
                            Surface(
                                shape = ExpressiveShapes.Container,
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            ) {
                                Text(
                                    err,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    // The app draws edge to edge, so the keyboard would otherwise cover the bottom of the
    // page (and the text box being typed). imePadding() alone lifts the whole editor, tool
    // bar included, above it. Forcing SOFT_INPUT_ADJUST_RESIZE on the window on top of that
    // (as this used to do) fights the edge-to-edge decor: the window briefly resizes behind
    // the keyboard animation and its bare (black) background flashes full-screen until the
    // keyboard finishes closing. Edge-to-edge + imePadding() is the whole fix; the window
    // itself should be left in its default soft-input mode.

    Scaffold(
        modifier = Modifier.imePadding(),
        // This screen owns its status bar inset itself via its own topBar below
        // (AppNavigation's outer Scaffold never reserves top space for routes that
        // don't show its own top bar, so there's exactly one inset owner here).
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            state.fileName.ifBlank { stringResource(R.string.tool_element_editor) },
                            style = MaterialTheme.typography.titleLargeEmphasized,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (!pageGridMode && state.pageCount > 1) pageGridMode = true else requestLeave()
                            },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    },
                    actions = {
                        // Undo / redo as a tonal pair; the rest are plain icon buttons that
                        // still morph while pressed.
                        FilledTonalIconButton(
                            onClick = { viewModel.undo() },
                            enabled = state.canUndo,
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(Icons.Filled.Undo, contentDescription = stringResource(R.string.pdf_undo))
                        }
                        FilledTonalIconButton(
                            onClick = { viewModel.redo() },
                            enabled = state.canRedo,
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(Icons.Filled.Redo, contentDescription = stringResource(R.string.redo))
                        }
                        FitMenuButton(onFitWidth = { fitMode = FitMode.WIDTH }, onFitHeight = { fitMode = FitMode.HEIGHT })
                        ExpressiveIconToggle(
                            checked = showInspector,
                            onCheckedChange = { showInspector = it },
                            icon = Icons.Filled.Code,
                            contentDescription = stringResource(R.string.toggle_inspector),
                        )
                        Spacer(Modifier.width(4.dp))
                    },
                )
                // The ribbon lives here, pinned under the app bar, so it's always visible —
                // including while the keyboard is up for text editing, unlike a bottomBar.
                // It also carries page switching and saving (see EditorRibbon), so both stay
                // reachable without the keyboard covering a top-bar action.
                if (!pageGridMode) {
                    EditorRibbon(
                        viewModel = viewModel,
                        hasWork = hasWork,
                        canOverwrite = originalUri != null,
                        onOverwrite = { showOverwriteConfirm = true },
                        onSaveCopy = { saveLauncher.launch(copyName) },
                        onShowPages = { pageGridMode = true },
                        onShowFormFields = { viewModel.openFormFields() },
                        onClose = { requestLeave() },
                    )
                }
            }
        },
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner)) {
            if (pageGridMode) {
                PageGrid(
                    viewModel = viewModel,
                    state = state,
                    onOpenPage = { index ->
                        viewModel.showPage(index)
                        pageGridMode = false
                    },
                )
            } else {
                Workspace(
                    viewModel = viewModel,
                    state = state,
                    dock = dock,
                    showInspector = showInspector,
                    transparent = transparent,
                    sizeDp = sizeDp,
                    onResize = onResize,
                    fitMode = fitMode,
                    onUserTransform = { fitMode = FitMode.NONE },
                    onToggleDock = { dock = if (dock == Dock.BOTTOM) Dock.SIDE else Dock.BOTTOM },
                    onToggleTransparent = { transparent = !transparent; fitMode = FitMode.NONE },
                )
            }
        }
        state.busy?.let { ElementEditorBusyOverlay(it) }
        state.quietBusy?.let { QuietBusyIndicator(it) }

        // The Edit button on a selection opens this sheet (position, size, colors, text).
        val editTarget = remember(state.editingId, state.fontCatalogTick, state.page) {
            if (state.editingId != null) viewModel.editTarget() else null
        }
        if (editTarget != null) {
            ElementEditSheet(
                target = editTarget,
                onApply = { viewModel.applyEdit(context, it) },
                onImportFont = { viewModel.importFont(context, it) },
                onDismiss = { viewModel.cancelEdit() },
            )
        }

        if (showOverwriteConfirm && originalUri != null) {
            ConfirmDialog(
                icon = Icons.Filled.Save,
                title = stringResource(R.string.element_editor_save_overwrite),
                text = stringResource(R.string.element_editor_overwrite_confirm),
                confirmLabel = stringResource(R.string.action_save),
                onConfirm = {
                    showOverwriteConfirm = false
                    viewModel.overwriteOriginal(context, originalUri) { ok ->
                        if (ok) {
                            Toast.makeText(context, R.string.element_editor_saved, Toast.LENGTH_SHORT).show()
                            onSaved()
                        } else {
                            // Not every provider lets us write back; fall back to a copy.
                            Toast.makeText(context, R.string.element_editor_overwrite_failed, Toast.LENGTH_LONG).show()
                            saveLauncher.launch(copyName)
                        }
                    }
                },
                onDismiss = { showOverwriteConfirm = false },
            )
        }
        // Form fields are annotations, so they are listed (and deleted) here rather than picked
        // from the element tree.
        if (viewModel.formFieldsOpen) {
            FormFieldsDialog(
                fields = state.formFields,
                focusIndex = viewModel.formFieldFocus,
                onDelete = { viewModel.deleteFormFields(it) },
                onDismiss = { viewModel.closeFormFields() },
            )
        }
        if (showDiscardConfirm) {
            UnsavedChangesDialog(
                onSave = {
                    showDiscardConfirm = false
                    leaveAfterSave = true
                    if (originalUri != null) {
                        viewModel.overwriteOriginal(context, originalUri) { ok ->
                            if (ok) {
                                Toast.makeText(context, R.string.element_editor_saved, Toast.LENGTH_SHORT).show()
                            } else {
                                // Not every provider lets us write back; fall back to a copy.
                                Toast.makeText(context, R.string.element_editor_overwrite_failed, Toast.LENGTH_LONG).show()
                                saveLauncher.launch(copyName)
                            }
                        }
                    } else {
                        saveLauncher.launch(copyName)
                    }
                },
                onDiscard = {
                    showDiscardConfirm = false
                    finishLeaving()
                },
                onCancel = {
                    showDiscardConfirm = false
                    pendingNav = null
                    leaveAfterSave = false
                    saveStarted = false
                },
            )
        }
    }
}

/** "Save" as an expressive tonal button that drops down the overwrite / save-copy choices. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SaveMenuButton(
    enabled: Boolean,
    canOverwrite: Boolean,
    onOverwrite: () -> Unit,
    onSaveCopy: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Button(
            onClick = { expanded = true },
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
        ) {
            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.action_save))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = ExpressiveShapes.Container,
        ) {
            if (canOverwrite) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.element_editor_save_overwrite)) },
                    onClick = { expanded = false; onOverwrite() },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.element_editor_save_copy)) },
                onClick = { expanded = false; onSaveCopy() },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FitMenuButton(onFitWidth: () -> Unit, onFitHeight: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, shapes = IconButtonDefaults.shapes()) {
            Icon(Icons.Filled.FitScreen, contentDescription = stringResource(R.string.fit_page))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = ExpressiveShapes.Container,
        ) {
            DropdownMenuItem(text = { Text(stringResource(R.string.fit_width)) }, onClick = { expanded = false; onFitWidth() })
            DropdownMenuItem(text = { Text(stringResource(R.string.fit_height)) }, onClick = { expanded = false; onFitHeight() })
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ElementEditorPasswordDialog(onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    FixDialogSoftInput()
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = ExpressiveShapes.ContainerLarge,
        icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
        title = { Text(stringResource(R.string.pdf_password_required)) },
        text = {
            Column {
                Text(stringResource(R.string.pdf_password_protected_enter))
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    singleLine = true,
                    shape = ExpressiveShapes.rounded(16.dp),
                    label = { Text(stringResource(R.string.label_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(password) }, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.action_open))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun ElementEditorBusyOverlay(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f)),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Surface(
            shape = ExpressiveShapes.Container,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 3.dp,
            shadowElevation = 6.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                LoadingIndicator(Modifier.size(40.dp))
                Spacer(Modifier.width(16.dp))
                Text(message, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

// A small corner note for an edit that already shows its own result (a drag settling into
// place, an undo, a delete): it never dims the screen or blocks another gesture, since
// there is nothing stale underneath it worth hiding.
@Composable
private fun QuietBusyIndicator(message: String) {
    Box(modifier = Modifier.fillMaxSize().padding(12.dp), contentAlignment = androidx.compose.ui.Alignment.TopEnd) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shadowElevation = 3.dp,
        ) {
            Row(
                modifier = Modifier.padding(start = 6.dp, end = 14.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                LoadingIndicator(Modifier.size(28.dp))
                Spacer(Modifier.width(6.dp))
                Text(message, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

// The document as a set of page thumbnails to pick from. Tapping one opens that page
// full-screen in the interactive editor (selection, handles, ink, zoom, ribbon) instead
// of continuing to scroll through the whole document inline, since the app only ever
// keeps one page's worth of editable state loaded at a time anyway.
@Composable
private fun PageGrid(
    viewModel: ElementEditorViewModel,
    state: PdfUiState,
    onOpenPage: (Int) -> Unit,
) {
    if (state.pageCount <= 0) return
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 130.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(count = state.pageCount, key = { it }) { index ->
            val aspect = state.pageAspects.getOrNull(index)
            val ratio = if (aspect != null && aspect.heightPt > 0f) aspect.widthPt / aspect.heightPt else 0.77f
            PageTile(
                viewModel = viewModel,
                index = index,
                ratio = ratio,
                current = index == state.pageIndex,
                onOpen = { onOpenPage(index) },
            )
        }
    }
}

// One page thumbnail. Its corners spring wider while pressed (the expressive "morph on
// press"), the current page gets a primary ring and a filled number pill.
@Composable
private fun PageTile(
    viewModel: ElementEditorViewModel,
    index: Int,
    ratio: Float,
    current: Boolean,
    onOpen: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed) 28.dp else 16.dp,
        animationSpec = ExpressiveMotion.spatial(),
        label = "pageCorner",
    )
    // rounded() clamps the radius, so a spring undershoot can never go negative
    val shape = ExpressiveShapes.rounded(corner)
    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(ratio)
                .clip(shape)
                .border(
                    width = if (current) 3.dp else 1.dp,
                    color = if (current) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outlineVariant,
                    shape = shape,
                ),
        ) {
            PagePreviewItem(
                viewModel = viewModel,
                index = index,
                interactionSource = interaction,
                onActivate = onOpen,
            )
        }
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = CircleShape,
            color = if (current) MaterialTheme.colorScheme.primaryContainer
            else androidx.compose.ui.graphics.Color.Transparent,
            contentColor = if (current) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Text(
                "${index + 1}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp),
            )
        }
    }
}

// A page not currently being edited: just its rendered pixels, at whatever width the list
// gives it, refreshed after edits (the view model drops the cached copy once a page is
// re-rendered). Tapping it makes it the one you edit.
@Composable
private fun PagePreviewItem(
    viewModel: ElementEditorViewModel,
    index: Int,
    interactionSource: MutableInteractionSource,
    onActivate: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onActivate,
    )) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.toInt().coerceAtLeast(1)
        var bmp by remember(index) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(index, widthPx) {
            bmp = viewModel.previewBitmap(index, widthPx)?.asImageBitmap()
        }
        val shown = bmp
        if (shown != null) {
            androidx.compose.foundation.Image(
                bitmap = shown,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                LoadingIndicator(Modifier.size(36.dp))
            }
        }
    }
}

@Composable
private fun Workspace(
    viewModel: ElementEditorViewModel,
    state: PdfUiState,
    dock: Dock,
    showInspector: Boolean,
    transparent: Boolean,
    sizeDp: Dp,
    onResize: (Float) -> Unit,
    fitMode: FitMode,
    onUserTransform: () -> Unit,
    onToggleDock: () -> Unit,
    onToggleTransparent: () -> Unit,
) {
    val page = state.page ?: return
    val transform = state.pageTransform
    val context = LocalContext.current

    val leafRects = remember(page, transform) {
        if (transform != null) page.leaves.mapNotNull { n -> n.bounds?.let { LeafRect(n.id, transform.toRect(it)) } }
        else emptyList()
    }
    val runBoxes = remember(page, transform) {
        if (transform == null) emptyList()
        else page.leaves.asSequence()
            .filter { it.kind == NodeKind.TEXT }
            .flatMap { it.children.asSequence() }
            .filter { it.kind == NodeKind.TEXT && !it.text.isNullOrBlank() && it.bounds != null }
            .map { LeafRect(it.id, transform.toRect(it.bounds!!)) }
            .toList()
    }
    // One dotted frame per text block, computed off the main thread; empty until ready
    // (taps meanwhile fall back to the plain run boxes).
    val paragraphBoxes by produceState(emptyList<LeafRect>(), page, transform, runBoxes) {
        val t = transform
        value = if (t == null) emptyList()
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            paragraphFrames(page, t, runBoxes)
        }
    }
    // Redaction marks on the page being shown, mapped to bitmap pixels.
    val redactRects: List<Rect> = remember(viewModel.redactMarks.toList(), state.pageIndex, transform) {
        val t = transform
        if (t == null) emptyList()
        else viewModel.redactMarks.filter { it.page == state.pageIndex }.map { t.toRect(it.box) }
    }
    // Find matches on the page being shown, mapped to bitmap pixels.
    val searchRects: List<Pair<Rect, Boolean>> = remember(state.searchHits, state.searchCurrent, state.pageIndex, transform) {
        val t = transform
        if (t == null) emptyList()
        else buildList {
            state.searchHits.forEachIndexed { i, hit ->
                if (hit.page == state.pageIndex) {
                    for (b in hit.rects) add(t.toRect(b) to (i == state.searchCurrent))
                }
            }
        }
    }
    val selectedRect = remember(page, transform, state.selectedId) {
        val node = findNode(page.root, state.selectedId)
        val bounds = node?.bounds
        if (bounds != null && transform != null) transform.toRect(bounds) else null
    }

    val dupDensity = LocalDensity.current
    val runSnapBoxes = remember(runBoxes) {
        runBoxes.map { PxBox(it.rect.left, it.rect.top, it.rect.right, it.rect.bottom) }
    }

    val inkTool = viewModel.inkTool
    val pendingOnPage = viewModel.pendingInk.filter { it.pageIndex == state.pageIndex }
    val inkOverlay = remember(pendingOnPage, transform) {
        if (transform == null) {
            emptyList()
        } else {
            pendingOnPage.map { s ->
                InkOverlayStroke(
                    points = List(s.points.size / 2) { i -> transform.toPixel(s.points[2 * i], s.points[2 * i + 1]) },
                    color = Color(s.argb),
                    widthPx = s.widthPt * transform.pxPerPt,
                    highlighter = s.highlighter,
                )
            }
        }
    }
    val inkWidthPx = viewModel.currentInkWidth() * (transform?.pxPerPt ?: 0f)
    val inkLeafIds = remember(page) { InkBaker.inkLeafIds(page) }

    val notePins = remember(state.notes, transform) {
        if (transform == null) emptyList()
        else state.notes.map { NotePin(it.index, transform.toPixel(it.x, it.y)) }
    }
    // Only elements that can take a `cm` wrapper can be dragged.
    val movable = remember(page, state.selectedId) {
        val node = findNode(page.root, state.selectedId)
        node != null && ElementEditor.capabilities(page.tokens, node).canGeom
    }
    // Outline and grab points of the selected element (bitmap pixels); null = nothing to grab.
    val selection = remember(page, transform, state.selectedId) {
        if (movable) selectionFor(page, transform, state.selectedId) else null
    }
    val formBoxes = remember(state.formFields, transform) {
        if (transform == null) emptyList()
        else state.formFields.filter { !it.hidden }.map { FormFieldBox(it.index, transform.toRect(it.bounds)) }
    }
    var noteDraft by remember { mutableStateOf<NoteDraft?>(null) }
    val textDraft = viewModel.textDraft
    val textBoxIds = remember(page) { TextBoxBaker.boxLeafIds(page) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var textBoxHeightPx by remember(textDraft?.id) { mutableStateOf(0) }

    val highlight = MaterialTheme.colorScheme.primary
    val backdrop = MaterialTheme.colorScheme.surfaceVariant
    val runBoxColor = MaterialTheme.colorScheme.outline
    var editingRunId by remember(page) { mutableStateOf<Int?>(null) }
    val bmp = state.bitmap

    val scaleState = remember { mutableStateOf(1f) }
    val offsetState = remember { mutableStateOf(Offset.Zero) }

    var fontDebug by remember(page) { mutableStateOf<FontCatalog.MatchExplain?>(null) }
    LaunchedEffect(editingRunId, state.fontCatalogTick) {
        editingRunId?.let { fontDebug = viewModel.fontDecisionFor(it) }
    }
    val fontDebugRows: List<Pair<String, String>> = fontDebug?.let { e ->
        buildList {
            add(stringResource(R.string.font_picker_title) to e.original)
            add(stringResource(R.string.step) to e.step + if (e.confident) "" else " (soft)")
            add(stringResource(R.string.pick) to (e.match ?: "-"))
            e.detail?.let { add(stringResource(R.string.label_width) to it) }
        }
    } ?: emptyList()

    val canvas: @Composable (Modifier) -> Unit = { mod ->
        if (bmp != null) {
            Box(mod.onSizeChanged { canvasSize = it }) {
                PdfCanvas(
                    bitmap = bmp,
                    pageIndex = state.pageIndex,
                    scaleState = scaleState,
                    offsetState = offsetState,
                    leaves = leafRects,
                    selectedRect = selectedRect,
                    highlightColor = highlight,
                    backdropColor = backdrop,
                    runBoxes = runBoxes,
                    paragraphBoxes = paragraphBoxes,
                    editingRunId = editingRunId,
                    textBoxColor = runBoxColor,
                    // Tapping the PDF's own text opens its whole paragraph as a text box, with
                    // reflow. When no paragraph can be told apart, say why and fall back to
                    // editing just that line.
                    onEditRun = { id ->
                        // Auto-fit re-runs whenever the bitmap or viewport changes (the
                        // re-render after lifting the text, the keyboard resizing the
                        // canvas); freeze it before either happens so neither can re-zoom.
                        onUserTransform()
                        viewModel.beginParagraphEdit(id) { fallback, reason ->
                            editingRunId = fallback
                            Toast.makeText(
                                context,
                                context.getString(R.string.element_editor_fallback_line, reason),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    debugRows = fontDebugRows,
                    fitMode = fitMode,
                    onUserTransform = onUserTransform,
                    onSelect = { id -> viewModel.select(id, reveal = true) },
                    selectedId = state.selectedId,
                    searchRects = searchRects,
                    redactRects = redactRects,
                    inkTool = inkTool,
                    inkColor = Color(viewModel.inkColor),
                    inkWidthPx = inkWidthPx,
                    inkStrokes = inkOverlay,
                    inkLeafIds = inkLeafIds,
                    onInkStroke = { px ->
                        val t = transform
                        if (t != null) {
                            when {
                                inkTool == InkTool.ERASER ->
                                    viewModel.eraseAlong(pointsToPdf(px, t), viewModel.eraserWidthPt)
                                inkTool == InkTool.REDACT ->
                                    if (px.size >= 2) {
                                        val a = t.toPdf(px[0].x, px[0].y)
                                        val b = t.toPdf(px[1].x, px[1].y)
                                        viewModel.addRedactMark(
                                            Bounds(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y)),
                                        )
                                    }
                                inkTool.isShape ->
                                    if (px.size >= 2) {
                                        val shape = shapePolyline(inkTool, px[0], px[1], arrowHeadLength(inkWidthPx))
                                        viewModel.addInkStroke(pointsToPdf(shape, t))
                                    }
                                inkTool == InkTool.HIGHLIGHTER ->
                                    viewModel.addInkStrokes(highlighterStrokes(px, runSnapBoxes, t))
                                inkTool.isMarkup ->
                                    markupSegments(px, runBoxes, inkTool == InkTool.STRIKE, t)
                                        .forEach { (pts, width) -> viewModel.addInkStroke(pts, width) }
                                else -> viewModel.addInkStroke(inkPointsInPdfSpace(px, inkTool, t))
                            }
                        }
                        Unit
                    },
                    notes = notePins,
                    notePinMinRadiusPx = NoteEditor.SIZE_PT / 2f * 1.1f * (transform?.pxPerPt ?: 0f),
                    onNoteTap = { index ->
                        state.notes.firstOrNull { it.index == index }?.let { n ->
                            noteDraft = NoteDraft(n.index, n.x, n.y, n.text)
                        }
                    },
                    formFields = formBoxes,
                    focusedFormField = viewModel.formFieldFocus,
                    onFormFieldTap = { index -> viewModel.openFormFields(index) },
                    onPlace = { px ->
                        val t = transform
                        if (t != null) {
                            val p = t.toPdf(px.x, px.y)
                            if (inkTool == InkTool.NOTE) {
                                noteDraft = NoteDraft(null, p.x, p.y, "")
                            } else if (inkTool == InkTool.TEXT) {
                                onUserTransform()
                                viewModel.beginTextDraft(p.x, p.y)
                            }
                        }
                    },
                    textBoxLeafIds = textBoxIds.keys,
                    onEditTextBox = { leaf -> textBoxIds[leaf]?.let { viewModel.beginTextEdit(it) } },
                    textEditing = textDraft != null,
                    onTextOutsideTap = { viewModel.commitTextDraft() },
                    movable = movable,
                    selection = selection,
                    onTransformElement = { from, to ->
                        transform?.let { t ->
                            val toPdf: (Vec) -> Vec = { v -> t.toPdf(v.x, v.y).let { Vec(it.x, it.y) } }
                            viewModel.transformSelected(from.map(toPdf), to.map(toPdf))
                        }
                    },
                    onMoveElement = { d ->
                        transform?.let { t ->
                            val a = t.toPdf(0f, 0f)
                            val b = t.toPdf(d.x, d.y)
                            viewModel.moveSelected(b.x - a.x, b.y - a.y)
                        }
                    },
                    onViewportChange = { center, widthPx ->
                        transform?.let { t ->
                            val c = t.toPdf(center.x, center.y)
                            viewModel.viewHint = ElementEditorViewModel.ViewHint(c.x, c.y, widthPx / t.pxPerPt)
                        }
                    },
                    renderTile = { idx, src, outW, outH ->
                        viewModel.renderRegion(idx, src.left, src.top, src.right, src.bottom, outW, outH)?.asImageBitmap()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                if (textDraft != null && transform != null) {
                    // Both a brand-new box and text already on the page (paragraph or
                    // saved text box) are typed straight on the page, since where it
                    // ends up is the whole point (drag handles for position/width).
                    TextBoxOverlay(
                        draft = textDraft,
                        transform = transform,
                        scaleState = scaleState,
                        offsetState = offsetState,
                        onChange = { viewModel.updateTextDraft(it) },
                        onHeightChanged = { textBoxHeightPx = it },
                    )
                }
                val er = editingRunId
                val run = if (er != null && transform != null) findNode(page.root, er) else null
                val rect = run?.bounds?.let { transform?.toRect(it) }
                if (er != null && run != null && rect != null) {
                    val fontFamily = remember(er) {
                        when (val face = viewModel.inlineFontFace(er)) {
                            is FontCatalog.FaceSource.Asset -> FontFamily(Font(path = face.path, assetManager = context.assets))
                            is FontCatalog.FaceSource.FileFace -> FontFamily(Font(file = face.file))
                            null -> null
                        }
                    }
                    val fontScale = remember(er, state.fontCatalogTick) { viewModel.inlineFontScale(er) }
                    InlineTextEditor(
                        runId = er,
                        rect = rect,
                        scaleState = scaleState,
                        offsetState = offsetState,
                        initial = run.text ?: "",
                        textColor = run.colorArgb?.let { Color(it) } ?: Color.Black,
                        fontFamily = fontFamily,
                        fontScale = fontScale,
                        onCommit = { newText ->
                            editingRunId = null
                            viewModel.applyInlineText(context, er, newText)
                        },
                    )
                }

                val selectedNode = remember(page, state.selectedId) { findNode(page.root, state.selectedId) }
                if (selectedNode != null && er == null) {
                    SelectionActionBar(
                        kind = selectedNode.kind,
                        isInk = selectedNode.id in inkLeafIds,
                        canDuplicate = movable,
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 20.dp),
                        onEdit = { viewModel.beginEdit(selectedNode.id) },
                        onDuplicate = {
                            transform?.let { t ->
                                // a little down and to the right, the same on screen at any zoom
                                val px = with(dupDensity) { 14.dp.toPx() } / scaleState.value
                                val a = t.toPdf(0f, 0f)
                                val b = t.toPdf(px.coerceIn(6f, 60f), px.coerceIn(6f, 60f))
                                viewModel.duplicateSelected(b.x - a.x, b.y - a.y)
                            }
                        },
                        onDelete = { viewModel.deleteSelected() },
                        onDismiss = { viewModel.select(null) },
                    )
                }
            }
        } else {
            Box(mod, contentAlignment = androidx.compose.ui.Alignment.Center) { LoadingIndicator(Modifier.size(56.dp)) }
        }
    }
    val pane: @Composable () -> Unit = {
        InspectorPane(
            page = page,
            expanded = state.expanded,
            selectedId = state.selectedId,
            swatchColors = state.swatchColors,
            revealTick = state.revealTick,
            showRaw = state.showRaw,
            canDelete = state.selectedId != null,
            dock = dock,
            transparent = transparent,
            onSelect = { id -> viewModel.select(id) },
            onToggleExpand = { id -> viewModel.toggleExpand(id) },
            onToggleRaw = { viewModel.toggleRaw() },
            onToggleDock = onToggleDock,
            onToggleTransparent = onToggleTransparent,
            onDelete = { viewModel.deleteSelected() },
            onEdit = { id -> viewModel.beginEdit(id) },
        )
    }

    noteDraft?.let { d ->
        TextEntryDialog(
            title = stringResource(if (d.index == null) R.string.pdf_add_note else R.string.pdf_edit_note),
            hint = stringResource(R.string.pdf_note_hint),
            initial = d.text,
            confirmLabel = stringResource(R.string.action_save),
            onConfirm = { text ->
                if (d.index == null) viewModel.addNote(d.x, d.y, text) else viewModel.updateNote(d.index, text)
                noteDraft = null
            },
            onDelete = d.index?.let { index ->
                {
                    viewModel.deleteNote(index)
                    noteDraft = null
                }
            },
            onDismiss = { noteDraft = null },
        )
    }
    // Scroll so a box being typed is comfortably on screen: below the formatting bar and
    // above the keyboard. Runs again when the keyboard resizes the canvas, but only moves
    // the page if the box has ended up outside that band. Deliberately never changes zoom
    // here - forcing a minimum comfortable scale used to zoom the whole document in the
    // instant any text was tapped, which was jarring; whatever zoom the user had chosen
    // stays untouched, and only panning brings the box into view.
    val boxDensity = LocalDensity.current
    // The pan is the smallest one that brings the whole box into the free area (below the
    // ribbon, above the keyboard - imePadding already shrinks canvasSize by the keyboard),
    // and none at all when it is already there. It is animated, and re-checked when the
    // keyboard resizes the canvas, so opening text costs at most one short glide instead of
    // two jumps (one before the keyboard is up, one after).
    LaunchedEffect(textDraft?.id, canvasSize) {
        val d = viewModel.textDraft
        val t = transform
        if (d == null || t == null || canvasSize.width == 0 || canvasSize.height == 0) return@LaunchedEffect
        onUserTransform()
        val barPx = boxDensity.run { 72.dp.toPx() }
        val margin = boxDensity.run { 12.dp.toPx() }
        val scale = scaleState.value
        val p = t.toPixel(d.x, d.topY)
        val off = offsetState.value
        val left = p.x * scale + off.x
        val top = p.y * scale + off.y
        // until the box has been measured, assume one line of its own size
        // textBoxHeightPx is the field's height at zoom 1; the frame around it is constant size
        val h = if (textBoxHeightPx > 0) textBoxHeightPx * scale + boxDensity.run { 16.dp.toPx() } else d.sizePt * t.pxPerPt * scale * 1.4f
        val w = if (d.widthPt > 0f) d.widthPt * t.pxPerPt * scale else d.sizePt * t.pxPerPt * scale * 4f
        val freeTop = barPx + margin
        val freeBottom = canvasSize.height - margin
        var dy = 0f
        if (top < freeTop) dy = freeTop - top
        else if (top + h > freeBottom) dy = -minOf(top + h - freeBottom, top - freeTop)
        var dx = 0f
        if (left < margin) dx = margin - left
        else if (left + w > canvasSize.width - margin) dx = -minOf(left + w - (canvasSize.width - margin), left - margin)
        if (dx == 0f && dy == 0f) return@LaunchedEffect
        val from = offsetState.value
        animate(Offset.VectorConverter, from, from + Offset(dx, dy), animationSpec = tween(180)) { v, _ ->
            offsetState.value = v
        }
    }

    // Same idea, but running on every keystroke instead of just once on open: a long
    // paragraph grows downward as it wraps onto more lines, and without this the new
    // lines can end up below the keyboard where they're never seen until the box is
    // closed and the page re-renders. Only pans (like the run-edit nudge below), by the
    // exact delta needed to keep the box's current bottom edge clear of the keyboard,
    // and its top edge clear of the ribbon.
    LaunchedEffect(textDraft?.text, textDraft?.widthPt, textBoxHeightPx, canvasSize) {
        val d = viewModel.textDraft
        val t = transform
        if (d == null || t == null || textBoxHeightPx == 0 || canvasSize.width == 0 || canvasSize.height == 0) {
            return@LaunchedEffect
        }
        val barPx = boxDensity.run { 72.dp.toPx() }
        val topMarginPx = barPx
        val bottomLimitPx = barPx + (canvasSize.height - barPx) * 0.9f
        val p = t.toPixel(d.x, d.topY)
        val topPx = p.y * scaleState.value + offsetState.value.y
        // Zoom is deliberately not a key of this effect: pinching must not re-pan the page.
        val bottomPx = topPx + textBoxHeightPx * scaleState.value + boxDensity.run { 16.dp.toPx() }
        val dy = when {
            bottomPx > bottomLimitPx -> -minOf(bottomPx - bottomLimitPx, maxOf(0f, topPx - topMarginPx))
            topPx < topMarginPx -> topMarginPx - topPx
            else -> 0f
        }
        if (dy != 0f) {
            val from = offsetState.value
            animate(Offset.VectorConverter, from, from.copy(y = from.y + dy), animationSpec = tween(120)) { v, _ ->
                offsetState.value = v
            }
        }
    }

    // Same idea when tapping into existing PDF text: nudge the view so the line being
    // edited clears the keyboard. This only pans (never zooms) and only moves the offset
    // by the exact delta needed, so it can never throw the page off-screen the way a
    // from-scratch recompute could when combined with the resize+imePadding keyboard
    // handling above (which already shrinks canvasSize on its own).
    LaunchedEffect(editingRunId, canvasSize) {
        val er = editingRunId
        val t = transform
        val run = er?.let { findNode(page.root, it) }
        val rect = run?.bounds?.let { t?.toRect(it) }
        if (rect == null || t == null || canvasSize.width == 0 || canvasSize.height == 0) return@LaunchedEffect
        // Stops PdfCanvas's own auto-fit-on-resize from firing when the keyboard later
        // shrinks the viewport (it would otherwise snap the page back to fit-width/top,
        // scrolling the edited line away) — this must happen before that resize occurs.
        onUserTransform()
        val scale = scaleState.value
        val topMarginPx = boxDensity.run { 24.dp.toPx() }
        val bottomLimitPx = canvasSize.height * 0.42f
        val sy = rect.center.y * scale + offsetState.value.y
        if (sy < topMarginPx || sy > bottomLimitPx) {
            val targetY = topMarginPx + (bottomLimitPx - topMarginPx) * 0.3f
            offsetState.value = offsetState.value.copy(y = offsetState.value.y + (targetY - sy))
        }
    }

    if (!showInspector) {
        canvas(Modifier.fillMaxSize())
    } else if (transparent) {
        Box(Modifier.fillMaxSize()) {
            canvas(Modifier.fillMaxSize())
            InspectorDock(
                dock = dock,
                transparent = true,
                sizeDp = sizeDp,
                onResizePx = onResize,
                modifier = Modifier
                    .align(if (dock == Dock.SIDE) androidx.compose.ui.Alignment.CenterEnd else androidx.compose.ui.Alignment.BottomCenter)
                    .then(if (dock == Dock.SIDE) Modifier.fillMaxHeight() else Modifier.fillMaxWidth()),
            ) { pane() }
        }
    } else if (dock == Dock.SIDE) {
        Row(Modifier.fillMaxSize()) {
            canvas(Modifier.weight(1f).fillMaxHeight())
            InspectorDock(dock, false, sizeDp, onResize, Modifier.fillMaxHeight()) { pane() }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            canvas(Modifier.weight(1f).fillMaxWidth())
            InspectorDock(dock, false, sizeDp, onResize, Modifier.fillMaxWidth()) { pane() }
        }
    }
}

@Composable
private fun InlineTextEditor(
    runId: Int,
    rect: Rect,
    scaleState: State<Float>,
    offsetState: State<Offset>,
    initial: String,
    textColor: Color,
    fontFamily: FontFamily?,
    fontScale: Float,
    onCommit: (String) -> Unit,
) {
    val density = LocalDensity.current
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    var value by remember(runId) { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    // Laid out once at page-bitmap size (zoom 1) and only scaled visually, so the text keeps
    // its place and size relative to the page while zooming (a size recomputed from the live
    // zoom, and clamped to a minimum, made it drift).
    val fontPx = rect.height * fontScale
    val fontSp = with(density) { fontPx.toSp() }

    Box(
        Modifier.fillMaxSize().pointerInput(runId) { detectTapGestures { onCommit(value.text) } },
    ) {
        Box(
            modifier = Modifier
                .offset {
                    val s = scaleState.value.coerceAtLeast(0.01f)
                    val o = offsetState.value
                    IntOffset((rect.left * s + o.x).roundToInt(), (rect.top * s + o.y).roundToInt())
                }
                .border(1.dp, textColor.copy(alpha = 0.6f))
                .layout { measurable, _ ->
                    val s = scaleState.value.coerceAtLeast(0.01f)
                    val wBase = rect.width.roundToInt().coerceAtLeast(1)
                    val hBase = rect.height.roundToInt().coerceAtLeast(1)
                    val placeable = measurable.measure(
                        androidx.compose.ui.unit.Constraints(
                            minWidth = wBase, maxWidth = wBase, minHeight = hBase, maxHeight = hBase,
                        ),
                    )
                    layout((placeable.width * s).roundToInt(), (placeable.height * s).roundToInt()) {
                        placeable.placeWithLayer(0, 0) {
                            val live = scaleState.value.coerceAtLeast(0.01f)
                            scaleX = live
                            scaleY = live
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                        }
                    }
                },
        ) {
            BasicTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = textColor,
                    fontSize = fontSp,
                    fontFamily = fontFamily,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
                cursorBrush = SolidColor(textColor),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onCommit(value.text) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(align = androidx.compose.ui.Alignment.Bottom, unbounded = true)
                    .focusRequester(focusRequester),
            )
        }
    }
    LaunchedEffect(runId) { focusRequester.requestFocus() }
}

// The floating action bar for the selected element, as an expressive floating toolbar:
// a vibrant (primaryContainer) pill with the element kind, tonal action buttons and a
// filled "done" button. It springs in when a selection appears.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SelectionActionBar(
    kind: NodeKind,
    isInk: Boolean,
    canDuplicate: Boolean,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val pop by animateFloatAsState(
        targetValue = if (shown) 1f else 0.8f,
        animationSpec = ExpressiveMotion.spatial(),
        label = "actionBarPop",
    )
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.graphicsLayer {
            scaleX = pop
            scaleY = pop
            alpha = ((pop - 0.8f) / 0.2f).coerceIn(0f, 1f)
        },
        shape = CircleShape,
        color = scheme.primaryContainer,
        contentColor = scheme.onPrimaryContainer,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = when {
                    isInk -> stringResource(R.string.element_editor_drawing)
                    kind == NodeKind.TEXT -> stringResource(R.string.element_editor_kind_text)
                    kind == NodeKind.IMAGE -> stringResource(R.string.element_editor_kind_image)
                    kind == NodeKind.PATH -> stringResource(R.string.element_editor_kind_shape)
                    else -> stringResource(R.string.element_editor_kind_group)
                },
                style = MaterialTheme.typography.titleSmallEmphasized,
                modifier = Modifier.padding(start = 12.dp, end = 8.dp),
            )
            if (kind != NodeKind.GROUP) {
                IconButton(
                    onClick = onEdit,
                    shapes = IconButtonDefaults.shapes(),
                    colors = IconButtonDefaults.iconButtonColors(contentColor = scheme.onPrimaryContainer),
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.action_edit))
                }
            }
            if (canDuplicate) {
                IconButton(
                    onClick = onDuplicate,
                    shapes = IconButtonDefaults.shapes(),
                    colors = IconButtonDefaults.iconButtonColors(contentColor = scheme.onPrimaryContainer),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.element_editor_duplicate))
                }
            }
            FilledTonalIconButton(
                onClick = onDelete,
                shapes = IconButtonDefaults.shapes(),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = scheme.errorContainer,
                    contentColor = scheme.onErrorContainer,
                ),
            ) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete))
            }
            FilledIconButton(onClick = onDismiss, shapes = IconButtonDefaults.shapes()) {
                Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.action_done))
            }
        }
    }
}

// Canvas points (bitmap pixels) -> interleaved PDF user-space x,y.
private fun pointsToPdf(px: List<Offset>, t: PageTransform): FloatArray {
    val out = FloatArray(px.size * 2)
    for (i in px.indices) {
        val p = t.toPdf(px[i].x, px[i].y)
        out[2 * i] = p.x
        out[2 * i + 1] = p.y
    }
    return out
}

// The selected element's outline and grab points in bitmap pixels, or null when it cannot
// be transformed. Images, shapes and drawings get corner, edge and rotate handles on their
// own (rotated) outline; a text box only gets its two side handles, since resizing it
// re-wraps the text to the new width.
private fun selectionFor(page: ParsedPage, t: PageTransform?, id: Int?): SelectionUi? {
    if (t == null || id == null) return null
    val node = findNode(page.root, id) ?: return null
    if (node.kind == NodeKind.GROUP) return null
    if (!ElementEditor.capabilities(page.tokens, node).canGeom) return null

    val group = findParent(page.root, node.id)
    if (node.kind == NodeKind.TEXT && group != null && InkBaker.isInkGroup(page.tokens, group)) {
        val spec = TextBoxBaker.readSpec(page.tokens, group)
        if (spec != null) {
            val hull = node.bounds?.let { t.toRect(it) } ?: return null
            val topLeft = t.toPixel(spec.x, spec.topY)
            val width = if (spec.widthPt > 0f) spec.widthPt * t.pxPerPt else hull.width
            val height = max(hull.bottom - topLeft.y, spec.sizePt * t.pxPerPt)
            return SelectionUi(
                frame = OBox(Vec(topLeft.x, topLeft.y), Vec(width, 0f), Vec(0f, height)),
                handles = listOf(Handle.LEFT_MID, Handle.RIGHT_MID),
                rotatable = false,
                lockCorners = false,
            )
        }
    }

    val toPixel: (Vec) -> Vec = { v -> t.toPixel(v.x, v.y).let { Vec(it.x, it.y) } }
    val box = node.frame?.map(toPixel)
        ?: node.bounds?.let { b ->
            val r = t.toRect(b)
            OBox(Vec(r.left, r.top), Vec(r.width, 0f), Vec(0f, r.height))
        }
        ?: return null
    return SelectionUi(
        frame = box,
        handles = Handle.CORNERS + Handle.EDGES,
        rotatable = true,
        lockCorners = node.kind == NodeKind.IMAGE || node.kind == NodeKind.TEXT,
    )
}

// Highlighter: snaps to the lines of text the finger goes over (several bars for a drag
// down across lines, one undo step); over no text it leaves a plain bar. Same result the
// canvas previews while dragging.
private fun highlighterStrokes(
    px: List<Offset>,
    runs: List<PxBox>,
    t: PageTransform,
): List<Pair<FloatArray, Float?>> {
    val spans = TextSnap.spans(px.map { Vec(it.x, it.y) }, runs)
    if (spans.isEmpty()) return listOf(inkPointsInPdfSpace(px, InkTool.HIGHLIGHTER, t) to null)
    return spans.map { span ->
        val e = span.strokeEnds()
        val a = t.toPdf(e[0], e[1])
        val b = t.toPdf(e[2], e[3])
        floatArrayOf(a.x, a.y, b.x, b.y) to (span.height / t.pxPerPt)
    }
}

// Freehand strokes; the highlighter snaps to a clean horizontal bar, as it does in
// the viewer.
private fun inkPointsInPdfSpace(px: List<Offset>, tool: InkTool, t: PageTransform): FloatArray {
    val pts = if (tool == InkTool.HIGHLIGHTER && px.size >= 2) {
        val avgY = px.map { it.y }.average().toFloat()
        listOf(Offset(px.minOf { it.x }, avgY), Offset(px.maxOf { it.x }, avgY))
    } else {
        px
    }
    return pointsToPdf(pts, t)
}

// Underline / strike: a line under (or through) every text run the drag sweeps
// across, clipped to the dragged span and sized to the text. With no text under the
// finger it falls back to a plain line, so scans can be underlined too.
// Returns (points in PDF space, line width in pt).
private fun markupSegments(
    px: List<Offset>,
    runs: List<LeafRect>,
    strike: Boolean,
    t: PageTransform,
): List<Pair<FloatArray, Float>> {
    if (px.isEmpty()) return emptyList()
    val minX = px.minOf { it.x }
    val maxX = px.maxOf { it.x }
    val avgY = px.map { it.y }.average().toFloat()
    val pad = 4f
    val out = ArrayList<Pair<FloatArray, Float>>()
    fun segment(x0: Float, x1: Float, y: Float, thicknessPx: Float) {
        val a = t.toPdf(x0, y)
        val b = t.toPdf(x1, y)
        out.add(floatArrayOf(a.x, a.y, b.x, b.y) to max(0.7f, thicknessPx / t.pxPerPt))
    }
    val hits = runs.map { it.rect }.filter { r ->
        avgY >= r.top - pad && avgY <= r.bottom + pad && r.right >= minX && r.left <= maxX
    }
    if (hits.isEmpty()) {
        segment(minX, maxX, avgY, 1.5f * t.pxPerPt)
    } else {
        for (r in hits) {
            val y = if (strike) (r.top + r.bottom) / 2f else r.bottom - r.height * 0.12f
            segment(max(r.left, minX), min(r.right, maxX), y, r.height * 0.07f)
        }
    }
    return out
}

internal val InkPalette = listOf(
    Color.Yellow, Color.Green, Color.Cyan, Color.Magenta,
    Color.Red, Color.Blue, Color(0xFF614700), Color.Black,
)

internal class ToolDef(val tool: InkTool, val icon: androidx.compose.ui.graphics.vector.ImageVector, val label: Int)

internal val ToolDefs = listOf(
    ToolDef(InkTool.SELECT, Icons.Filled.TouchApp, R.string.action_select),
    ToolDef(InkTool.HIGHLIGHTER, Icons.Filled.Highlight, R.string.pdf_highlighter),
    ToolDef(InkTool.MARKER, Icons.Filled.Gesture, R.string.pdf_marker),
    ToolDef(InkTool.ERASER, Icons.Filled.AutoFixHigh, R.string.pdf_tool_eraser),
    ToolDef(InkTool.UNDERLINE, Icons.Filled.FormatUnderlined, R.string.element_editor_tool_underline),
    ToolDef(InkTool.STRIKE, Icons.Filled.StrikethroughS, R.string.element_editor_tool_strike),
    ToolDef(InkTool.RECT, Icons.Filled.CropSquare, R.string.element_editor_tool_rect),
    ToolDef(InkTool.ELLIPSE, Icons.Filled.RadioButtonUnchecked, R.string.element_editor_tool_ellipse),
    ToolDef(InkTool.LINE, Icons.Filled.HorizontalRule, R.string.element_editor_tool_line),
    ToolDef(InkTool.ARROW, Icons.Filled.ArrowRightAlt, R.string.element_editor_tool_arrow),
    ToolDef(InkTool.NOTE, Icons.Filled.PushPin, R.string.pdf_note),
    ToolDef(InkTool.TEXT, Icons.Filled.TextFields, R.string.element_editor_tool_text),
    ToolDef(InkTool.REDACT, Icons.Filled.HideSource, R.string.redact_tool),
)

@Composable
internal fun InkOptionsPanel(
    tool: InkTool,
    colorArgb: Int,
    widthPt: Float,
    onColor: (Int) -> Unit,
    onWidth: (Float) -> Unit,
) {
    var showCustom by remember { mutableStateOf(false) }
    if (showCustom) {
        CustomColorDialog(
            initialArgb = colorArgb,
            onDismiss = { showCustom = false },
            onPick = {
                onColor(it)
                showCustom = false
            },
        )
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = ExpressiveShapes.Container,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 4.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            if (tool.usesColor) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    InkPalette.forEach { c ->
                        ColorSwatch(
                            color = c,
                            selected = c.toArgb() == colorArgb,
                            onClick = { onColor(c.toArgb()) },
                            size = 32.dp,
                        )
                    }
                    // Any other colour: a swatch showing it when it is not one of the eight.
                    val custom = InkPalette.none { it.toArgb() == colorArgb }
                    Box(
                        modifier = androidx.compose.ui.Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(if (custom) Color(colorArgb) else MaterialTheme.colorScheme.surfaceVariant)
                            .border(
                                width = if (custom) 3.dp else 1.dp,
                                color = if (custom) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape,
                            )
                            .clickable { showCustom = true },
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        if (!custom) {
                            Icon(
                                Icons.Filled.Palette,
                                contentDescription = stringResource(R.string.ribbon_color_custom),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            if (tool.hasWidth) {
                if (tool.usesColor) Spacer(Modifier.height(14.dp))
                val (range, titleRes) = when (tool) {
                    InkTool.HIGHLIGHTER -> (3f..40f) to R.string.pdf_thickness_highlighter
                    InkTool.ERASER -> (2f..30f) to R.string.pdf_thickness_eraser
                    else -> (0.5f..16f) to R.string.pdf_thickness_marker
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text(stringResource(titleRes), style = MaterialTheme.typography.titleSmall)
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Text(
                            "${(widthPt * 10f).roundToInt() / 10f} pt",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                }
                Slider(value = widthPt.coerceIn(range.start, range.endInclusive), onValueChange = onWidth, valueRange = range)
            }
        }
    }
}

// A note being created (index == null) or edited; (x, y) is the pin center in PDF points.
private class NoteDraft(val index: Int?, val x: Float, val y: Float, val text: String)