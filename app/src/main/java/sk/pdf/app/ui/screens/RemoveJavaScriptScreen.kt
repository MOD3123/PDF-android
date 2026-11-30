// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.remember
import sk.pdf.app.data.FileManager
import sk.pdf.app.ui.components.ExpressiveActionButton
import sk.pdf.app.ui.components.ExpressiveBottomBar
import sk.pdf.app.ui.components.ExpressiveEmptyState
import sk.pdf.app.ui.components.ExpressiveStatusCard
import sk.pdf.app.ui.components.FileItemCard
import sk.pdf.app.ui.components.StatusTone
import sk.pdf.app.domain.operations.JavaScriptRemover
import sk.pdf.app.domain.operations.JsFinding
import sk.pdf.app.domain.operations.JsKind
import sk.pdf.app.ui.components.ToolTopBar
import sk.pdf.app.util.safeLaunch

data class RemoveJsUiState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val scanning: Boolean = false,
    // null until the file has been scanned
    val findings: List<JsFinding>? = null,
    val processing: Boolean = false,
    val removedCount: Int? = null,
    val error: String? = null,
)

class RemoveJsViewModel : ViewModel() {
    private val _state = MutableStateFlow(RemoveJsUiState())
    val state: StateFlow<RemoveJsUiState> = _state.asStateFlow()

    // Picks the file and scans it straight away, so the person sees what is inside first.
    fun setSource(context: Context, uri: Uri, name: String) {
        val app = context.applicationContext
        _state.value = RemoveJsUiState(sourceUri = uri, sourceName = name, scanning = true)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val input = app.contentResolver.openInputStream(uri) ?: error("Cannot open the file")
                    input.use { stream -> PDDocument.load(stream).use { doc -> JavaScriptRemover.scan(doc) } }
                }
            }
            _state.value = _state.value.copy(
                scanning = false,
                findings = result.getOrNull(),
                error = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName },
            )
        }
    }

    fun clear() {
        _state.value = RemoveJsUiState()
    }

    // Removes every script and writes the cleaned copy (a full rewrite, so the removed
    // objects are not left in the file).
    fun removeAndSave(context: Context, output: Uri) {
        val app = context.applicationContext
        val source = _state.value.sourceUri ?: return
        if (_state.value.processing) return
        _state.value = _state.value.copy(processing = true, error = null, removedCount = null)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val input = app.contentResolver.openInputStream(source) ?: error("Cannot open the file")
                    input.use { stream ->
                        PDDocument.load(stream).use { doc ->
                            val removed = JavaScriptRemover.strip(doc)
                            val out = app.contentResolver.openOutputStream(output, "wt") ?: error("Cannot write the file")
                            out.use { doc.save(it) }
                            removed
                        }
                    }
                }
            }
            _state.value = _state.value.copy(
                processing = false,
                removedCount = result.getOrNull(),
                error = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName },
            )
        }
    }
}

@Composable
private fun kindLabel(f: JsFinding): String {
    val base = stringResource(
        when (f.kind) {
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
    val where = buildList {
        f.page?.let { add(stringResource(R.string.js_on_page, it)) }
        f.label?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    return if (where.isEmpty()) base else base + " · " + where.joinToString(" · ")
}

/** Tools > Remove JavaScript: shows the scripts a PDF contains and saves a copy without them. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RemoveJavaScriptScreen(
    onNavigateBack: () -> Unit,
    viewModel: RemoveJsViewModel = viewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()

    LaunchedEffect(Unit) {
        sk.pdf.app.util.PendingToolInput.take()?.let { (pUri, pName) ->
            val name = pName ?: context.getString(R.string.selected_pdf)
            viewModel.setSource(context, pUri, pName ?: "PDF")
        }
    }

    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val name = runCatching {
                context.contentResolver.query(it, null, null, null, null)?.use { c ->
                    val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (c.moveToFirst() && i >= 0) c.getString(i) else null
                }
            }.getOrNull() ?: "PDF"
            viewModel.setSource(context, it, name)
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { viewModel.removeAndSave(context, it) }
    }
    val pickPdf = { pdfPicker.safeLaunch(arrayOf("application/pdf"), context) }

    Scaffold(
        topBar = { ToolTopBar(title = stringResource(R.string.tool_remove_js), onNavigateBack = onNavigateBack) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (state.sourceUri == null) {
                    ExpressiveEmptyState(
                        icon = Icons.Filled.Code,
                        title = stringResource(R.string.tool_remove_js),
                        subtitle = stringResource(R.string.js_info),
                        actionText = stringResource(R.string.action_open_pdf),
                        onAction = { pickPdf() },
                        modifier = Modifier.align(Alignment.Center),
                    )
                } else {
                    val size = remember(state.sourceUri) {
                        state.sourceUri?.let { FileManager.getFileInfo(context, it)?.formattedSize }.orEmpty()
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(vertical = 16.dp),
                    ) {
                        item {
                            FileItemCard(
                                fileName = state.sourceName,
                                fileSize = size,
                                onRemove = { if (!state.processing) viewModel.clear() },
                            )
                        }
                        if (state.scanning) {
                            item { ExpressiveStatusCard(StatusTone.Loading, stringResource(R.string.js_scanning)) }
                        }
                        state.error?.let { err ->
                            item {
                                ExpressiveStatusCard(
                                    tone = StatusTone.Warning,
                                    title = stringResource(R.string.js_error, err),
                                    icon = Icons.Filled.Error,
                                )
                            }
                        }
                        state.findings?.let { findings ->
                            if (findings.isEmpty()) {
                                item { ExpressiveStatusCard(StatusTone.Success, stringResource(R.string.js_none)) }
                            } else {
                                item { ExpressiveStatusCard(StatusTone.Warning, stringResource(R.string.js_found, findings.size)) }
                                val shown = findings.take(MAX_LISTED)
                                items(shown.size) { index ->
                                    val f = shown[index]
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = MaterialTheme.shapes.largeIncreased,
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                                    ) {
                                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(kindLabel(f), style = MaterialTheme.typography.titleSmall)
                                            if (f.source.isNotBlank()) {
                                                Text(
                                                    f.source,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontFamily = FontFamily.Monospace,
                                                    maxLines = 6,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                                if (findings.size > shown.size) {
                                    item {
                                        Text(
                                            stringResource(R.string.js_more, findings.size - shown.size),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                        state.removedCount?.let {
                            item { ExpressiveStatusCard(StatusTone.Success, stringResource(R.string.js_saved, it)) }
                        }
                    }
                }
            }

            if (state.sourceUri != null) {
                ExpressiveBottomBar {
                    ExpressiveActionButton(
                        text = stringResource(R.string.js_remove_and_save),
                        icon = Icons.Filled.Code,
                        enabled = !state.scanning && !(state.findings.isNullOrEmpty()),
                        isLoading = state.processing,
                        onClick = {
                            val base = state.sourceName.removeSuffix(".pdf").ifBlank { "document" }
                            saver.launch(base + "_no_js.pdf")
                        },
                    )
                }
            }
        }
    }
}

private const val MAX_LISTED = 25
