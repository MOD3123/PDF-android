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
import androidx.compose.material.icons.filled.CleaningServices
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
import sk.pdf.app.domain.operations.PdfSanitizer
import sk.pdf.app.domain.operations.SanitizeCategory
import sk.pdf.app.domain.operations.SanitizeReport
import sk.pdf.app.ui.components.SanitizeChecklist
import sk.pdf.app.ui.components.ToolTopBar
import sk.pdf.app.ui.components.defaultSelection
import sk.pdf.app.util.safeLaunch

data class SanitizeUiState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val scanning: Boolean = false,
    // null until the file has been scanned
    val report: SanitizeReport? = null,
    val selected: Set<SanitizeCategory> = emptySet(),
    val processing: Boolean = false,
    // how many things the last save removed
    val removedCount: Int? = null,
    val error: String? = null,
)

class SanitizeViewModel : ViewModel() {
    private val _state = MutableStateFlow(SanitizeUiState())
    val state: StateFlow<SanitizeUiState> = _state.asStateFlow()

    // Picks the file and scans it straight away, so the person sees what is inside first.
    fun setSource(context: Context, uri: Uri, name: String) {
        val app = context.applicationContext
        _state.value = SanitizeUiState(sourceUri = uri, sourceName = name, scanning = true)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val input = app.contentResolver.openInputStream(uri) ?: error("Cannot open the file")
                    input.use { stream -> PDDocument.load(stream).use { doc -> PdfSanitizer.scan(doc) } }
                }
            }
            val report = result.getOrNull()
            _state.value = _state.value.copy(
                scanning = false,
                report = report,
                selected = report?.defaultSelection() ?: emptySet(),
                error = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName },
            )
        }
    }

    fun clear() {
        _state.value = SanitizeUiState()
    }

    fun toggle(category: SanitizeCategory) {
        val s = _state.value
        _state.value = s.copy(selected = if (category in s.selected) s.selected - category else s.selected + category)
    }

    // Removes the ticked categories and writes the cleaned copy (a full rewrite, so the
    // removed objects are not left in the file).
    fun cleanAndSave(context: Context, output: Uri) {
        val app = context.applicationContext
        val s = _state.value
        val source = s.sourceUri ?: return
        if (s.processing || s.selected.isEmpty()) return
        val chosen = s.selected
        _state.value = s.copy(processing = true, error = null, removedCount = null)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val input = app.contentResolver.openInputStream(source) ?: error("Cannot open the file")
                    input.use { stream ->
                        PDDocument.load(stream).use { doc ->
                            val removed = PdfSanitizer.clean(doc, chosen)
                            val out = app.contentResolver.openOutputStream(output, "wt") ?: error("Cannot write the file")
                            out.use { doc.save(it) }
                            removed.total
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

/**
 * Tools > Clean before sharing: shows what a PDF still carries after redaction (metadata,
 * attachments, bookmarks, hidden layers, annotations, scripts) and saves a copy without it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SanitizeScreen(
    onNavigateBack: () -> Unit,
    viewModel: SanitizeViewModel = viewModel(),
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
        uri?.let { viewModel.cleanAndSave(context, it) }
    }
    val pickPdf = { pdfPicker.safeLaunch(arrayOf("application/pdf"), context) }

    Scaffold(
        topBar = { ToolTopBar(title = stringResource(R.string.tool_sanitize), onNavigateBack = onNavigateBack) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (state.sourceUri == null) {
                    ExpressiveEmptyState(
                        icon = Icons.Filled.CleaningServices,
                        title = stringResource(R.string.tool_sanitize),
                        subtitle = stringResource(R.string.sanitize_info),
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
                            item { ExpressiveStatusCard(StatusTone.Loading, stringResource(R.string.sanitize_scanning)) }
                        }
                        state.error?.let { err ->
                            item {
                                ExpressiveStatusCard(
                                    tone = StatusTone.Warning,
                                    title = stringResource(R.string.sanitize_error, err),
                                    icon = Icons.Filled.Error,
                                )
                            }
                        }
                        state.report?.let { report ->
                            if (report.isClean) {
                                item { ExpressiveStatusCard(StatusTone.Success, stringResource(R.string.sanitize_nothing)) }
                            } else {
                                item { ExpressiveStatusCard(StatusTone.Warning, stringResource(R.string.sanitize_found, report.total)) }
                                item {
                                    SanitizeChecklist(
                                        report = report,
                                        selected = state.selected,
                                        onToggle = { viewModel.toggle(it) },
                                    )
                                }
                            }
                        }
                        state.removedCount?.let {
                            item { ExpressiveStatusCard(StatusTone.Success, stringResource(R.string.sanitize_saved, it)) }
                        }
                    }
                }
            }

            if (state.sourceUri != null) {
                ExpressiveBottomBar {
                    ExpressiveActionButton(
                        text = stringResource(R.string.sanitize_clean_and_save),
                        icon = Icons.Filled.CleaningServices,
                        enabled = !state.scanning && state.report?.isClean == false && state.selected.isNotEmpty(),
                        isLoading = state.processing,
                        onClick = {
                            val base = state.sourceName.removeSuffix(".pdf").ifBlank { "document" }
                            saver.launch(base + "_clean.pdf")
                        },
                    )
                }
            }
        }
    }
}
