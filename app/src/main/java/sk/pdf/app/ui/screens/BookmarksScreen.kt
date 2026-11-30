// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FormatIndentDecrease
import androidx.compose.material.icons.filled.FormatIndentIncrease
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import sk.pdf.app.domain.operations.OutlineEntry
import sk.pdf.app.domain.operations.PdfOutline
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.safeLaunch

/** One editable bookmark row. [id] is stable so the list can animate and keep its keys. */
data class BookmarkRow(
    val id: Long,
    val title: String,
    val level: Int,
    /** Zero-based target page. */
    val pageIndex: Int
)

data class BookmarksUiState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val pageCount: Int = 0,
    val rows: List<BookmarkRow> = emptyList(),
    val isLoading: Boolean = false,
    val isProcessing: Boolean = false,
    val isComplete: Boolean = false,
    val error: String? = null,
    val resultUri: Uri? = null
)

class BookmarksViewModel : ViewModel() {
    private val _state = MutableStateFlow(BookmarksUiState())
    val state: StateFlow<BookmarksUiState> = _state.asStateFlow()

    private var nextId = 1L

    /** Loads the PDF and its existing bookmarks. */
    fun load(context: Context, uri: Uri, name: String) {
        _state.value = BookmarksUiState(sourceUri = uri, sourceName = name, isLoading = true)
        viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw java.io.FileNotFoundException(context.getString(R.string.err_file_not_found_it_may))
                    var doc: PDDocument? = null
                    try {
                        doc = PDDocument.load(input, MemoryUsageSetting.setupTempFileOnly())
                        Pair(doc.numberOfPages, PdfOutline.read(doc))
                    } finally {
                        try { doc?.close() } catch (_: Exception) {}
                        try { input.close() } catch (_: Exception) {}
                    }
                }
                val rows = loaded.second.map {
                    BookmarkRow(nextId++, it.title, it.level, it.pageIndex.coerceAtLeast(0))
                }
                _state.value = _state.value.copy(
                    pageCount = loaded.first,
                    rows = normalize(rows),
                    isLoading = false
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isLoading = false,
                    sourceUri = null,
                    sourceName = "",
                    error = e.message ?: context.getString(R.string.unknown_error)
                )
            }
        }
    }

    /** Keeps the tree valid: first level is 0 and a level is at most one deeper than the previous. */
    private fun normalize(rows: List<BookmarkRow>): List<BookmarkRow> {
        var prev = -1
        return rows.map { row ->
            val level = row.level.coerceIn(0, prev + 1)
            prev = level
            if (level == row.level) row else row.copy(level = level)
        }
    }

    private fun update(transform: (List<BookmarkRow>) -> List<BookmarkRow>) {
        _state.value = _state.value.copy(
            rows = normalize(transform(_state.value.rows)),
            isComplete = false,
            error = null
        )
    }

    fun add(title: String, pageIndex: Int) = update {
        it + BookmarkRow(nextId++, title, 0, pageIndex)
    }

    fun edit(id: Long, title: String, pageIndex: Int) = update { rows ->
        rows.map { if (it.id == id) it.copy(title = title, pageIndex = pageIndex) else it }
    }

    /** Removes the bookmark together with all of its children. */
    fun delete(id: Long) = update { rows ->
        val index = rows.indexOfFirst { it.id == id }
        if (index < 0) {
            rows
        } else {
            val level = rows[index].level
            var end = index + 1
            while (end < rows.size && rows[end].level > level) end++
            rows.subList(0, index) + rows.subList(end, rows.size)
        }
    }

    fun clearAll() = update { emptyList() }

    fun moveUp(id: Long) = update { rows ->
        val i = rows.indexOfFirst { it.id == id }
        if (i <= 0) rows else rows.toMutableList().also {
            val tmp = it[i]; it[i] = it[i - 1]; it[i - 1] = tmp
        }
    }

    fun moveDown(id: Long) = update { rows ->
        val i = rows.indexOfFirst { it.id == id }
        if (i < 0 || i >= rows.lastIndex) rows else rows.toMutableList().also {
            val tmp = it[i]; it[i] = it[i + 1]; it[i + 1] = tmp
        }
    }

    fun canIndent(id: Long): Boolean {
        val rows = _state.value.rows
        val i = rows.indexOfFirst { it.id == id }
        return i > 0 && rows[i].level <= rows[i - 1].level
    }

    fun canOutdent(id: Long): Boolean =
        _state.value.rows.firstOrNull { it.id == id }?.let { it.level > 0 } ?: false

    fun indent(id: Long) {
        if (!canIndent(id)) return
        update { rows -> rows.map { if (it.id == id) it.copy(level = it.level + 1) else it } }
    }

    fun outdent(id: Long) {
        if (!canOutdent(id)) return
        update { rows -> rows.map { if (it.id == id) it.copy(level = it.level - 1) else it } }
    }

    /** Writes the edited bookmarks into a copy of the PDF at [outputUri]. */
    fun save(context: Context, outputUri: Uri) {
        val current = _state.value
        val sourceUri = current.sourceUri ?: return
        if (current.isProcessing) return
        val entries = current.rows.map { OutlineEntry(it.title, it.level, it.pageIndex) }

        _state.value = current.copy(isProcessing = true, isComplete = false, error = null, resultUri = null)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(sourceUri)
                        ?: throw java.io.FileNotFoundException(context.getString(R.string.err_file_not_found_it_may))
                    var doc: PDDocument? = null
                    try {
                        doc = PDDocument.load(input, MemoryUsageSetting.setupTempFileOnly())
                        PdfOutline.write(doc, entries)
                        val output = context.contentResolver.openOutputStream(outputUri)
                            ?: throw java.io.IOException(context.getString(R.string.unknown_error))
                        output.use { doc.save(it) }
                    } finally {
                        try { doc?.close() } catch (_: Exception) {}
                        try { input.close() } catch (_: Exception) {}
                    }
                }
                _state.value = _state.value.copy(
                    isProcessing = false,
                    isComplete = true,
                    resultUri = outputUri
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isProcessing = false,
                    error = e.message ?: context.getString(R.string.unknown_error)
                )
            }
        }
    }

    fun reset() {
        _state.value = BookmarksUiState()
    }
}

/** Dialog state: null = closed, id = null -> adding, id != null -> editing that row. */
private data class BookmarkDialogState(val editId: Long?, val title: String, val page: Int)

/**
 * Bookmarks editor: view, add, rename, re-target, reorder, indent and delete the bookmarks
 * (table of contents) of a PDF and save the result as a new file.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksScreen(
    onNavigateBack: () -> Unit,
    viewModel: BookmarksViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()

    var dialog by remember { mutableStateOf<BookmarkDialogState?>(null) }
    var deleteConfirmId by remember { mutableStateOf<Long?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        sk.pdf.app.util.PendingToolInput.take()?.let { (pUri, pName) ->
            val name = pName ?: context.getString(R.string.selected_pdf)
            viewModel.load(context, pUri, name)
        }
    }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            val name = try {
                context.contentResolver.query(it, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
                }
            } catch (_: Exception) {
                null
            } ?: context.getString(R.string.selected_pdf)
            viewModel.load(context, it, name)
        }
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { viewModel.save(context, it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tool_edit_bookmarks)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Info
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.bookmarks_info),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Source PDF
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.source_pdf),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (state.sourceUri != null) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.PictureAsPdf,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = state.sourceName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (state.pageCount > 0) {
                                        Text(
                                            text = stringResource(R.string.bookmarks_page_count, state.pageCount),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(onClick = { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) }) {
                                    Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.action_change))
                                }
                            }
                        } else {
                            OutlinedButton(
                                onClick = { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.FileOpen, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.action_select_pdf))
                            }
                        }
                    }
                }
            }

            // Loading
            if (state.isLoading) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            // Bookmark list
            if (state.sourceUri != null && !state.isLoading) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.bookmarks_title, state.rows.size),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.rows.isNotEmpty()) {
                            TextButton(onClick = { showClearConfirm = true }) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.bookmarks_delete_all))
                            }
                        }
                        FilledTonalButton(
                            onClick = { dialog = BookmarkDialogState(editId = null, title = "", page = 1) },
                            enabled = state.pageCount > 0
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.bookmarks_add))
                        }
                    }
                }

                if (state.rows.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Bookmark,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = stringResource(R.string.bookmarks_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    itemsIndexed(state.rows, key = { _, row -> row.id }) { index, row ->
                        BookmarkRowCard(
                            row = row,
                            canMoveUp = index > 0,
                            canMoveDown = index < state.rows.lastIndex,
                            canIndent = viewModel.canIndent(row.id),
                            canOutdent = viewModel.canOutdent(row.id),
                            onEdit = {
                                dialog = BookmarkDialogState(row.id, row.title, row.pageIndex + 1)
                            },
                            onDelete = { deleteConfirmId = row.id },
                            onMoveUp = { viewModel.moveUp(row.id) },
                            onMoveDown = { viewModel.moveDown(row.id) },
                            onIndent = { viewModel.indent(row.id) },
                            onOutdent = { viewModel.outdent(row.id) }
                        )
                    }
                }
            }

            // Processing
            if (state.isProcessing) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.bookmarks_saving))
                        }
                    }
                }
            }

            // Success
            if (state.isComplete && !state.isProcessing) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
                    ) {
                        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.bookmarks_saved),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    stringResource(R.string.bookmarks_saved_count, state.rows.size),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            state.resultUri?.let { uri ->
                                FilledTonalButton(
                                    onClick = { scope.launch(Dispatchers.IO) { FileOpener.openPdf(context, uri) } }
                                ) {
                                    Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_open))
                                }
                            }
                        }
                    }
                }
            }

            // Error
            state.error?.let { error ->
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    ) {
                        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(error, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }

            // Save + reset
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = {
                        val base = state.sourceName.substringBeforeLast('.', state.sourceName).ifBlank { "document" }
                        saveDocumentLauncher.safeLaunch("${base}_bookmarks.pdf", context)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.sourceUri != null && !state.isProcessing && !state.isLoading
                ) {
                    Icon(Icons.Default.Save, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.bookmarks_save))
                }
            }

            if (state.sourceUri != null && !state.isProcessing) {
                item {
                    OutlinedButton(
                        onClick = { viewModel.reset() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.bookmarks_start_over))
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    // Add / edit dialog
    dialog?.let { d ->
        BookmarkEditDialog(
            isEdit = d.editId != null,
            initialTitle = d.title,
            initialPage = d.page,
            pageCount = state.pageCount,
            onConfirm = { title, pageIndex ->
                if (d.editId == null) viewModel.add(title, pageIndex) else viewModel.edit(d.editId, title, pageIndex)
                dialog = null
            },
            onDismiss = { dialog = null }
        )
    }

    // Delete confirmation
    deleteConfirmId?.let { id ->
        val hasChildren = state.rows.let { rows ->
            val i = rows.indexOfFirst { it.id == id }
            i >= 0 && i < rows.lastIndex && rows[i + 1].level > rows[i].level
        }
        AlertDialog(
            onDismissRequest = { deleteConfirmId = null },
            icon = { Icon(Icons.Default.Delete, contentDescription = null) },
            title = { Text(stringResource(R.string.bookmarks_delete_title)) },
            text = {
                Text(
                    stringResource(
                        if (hasChildren) R.string.bookmarks_delete_with_children_message
                        else R.string.bookmarks_delete_message
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(id)
                    deleteConfirmId = null
                }) { Text(stringResource(R.string.bookmarks_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmId = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    // Delete-all confirmation
    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            icon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
            title = { Text(stringResource(R.string.bookmarks_delete_all)) },
            text = { Text(stringResource(R.string.bookmarks_delete_all_message)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearAll()
                    showClearConfirm = false
                }) { Text(stringResource(R.string.bookmarks_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

@Composable
private fun BookmarkRowCard(
    row: BookmarkRow,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    canIndent: Boolean,
    canOutdent: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onIndent: () -> Unit,
    onOutdent: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (row.level.coerceAtMost(8) * 16).dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Bookmark,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.title.ifBlank { stringResource(R.string.bookmarks_untitled) },
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.bookmarks_page_number, row.pageIndex + 1),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                SmallAction(Icons.Default.ArrowUpward, stringResource(R.string.bookmarks_move_up), canMoveUp, onMoveUp)
                SmallAction(Icons.Default.ArrowDownward, stringResource(R.string.bookmarks_move_down), canMoveDown, onMoveDown)
                SmallAction(Icons.Default.FormatIndentDecrease, stringResource(R.string.bookmarks_outdent), canOutdent, onOutdent)
                SmallAction(Icons.Default.FormatIndentIncrease, stringResource(R.string.bookmarks_indent), canIndent, onIndent)
                SmallAction(Icons.Default.Edit, stringResource(R.string.bookmarks_edit), true, onEdit)
                SmallAction(Icons.Default.Delete, stringResource(R.string.bookmarks_delete), true, onDelete)
            }
        }
    }
}

@Composable
private fun SmallAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(40.dp)) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun BookmarkEditDialog(
    isEdit: Boolean,
    initialTitle: String,
    initialPage: Int,
    pageCount: Int,
    onConfirm: (title: String, pageIndex: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf(initialTitle) }
    var pageText by remember { mutableStateOf(initialPage.toString()) }

    val page = pageText.toIntOrNull()
    val pageValid = page != null && page in 1..pageCount
    val titleValid = title.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (isEdit) R.string.bookmarks_edit_title else R.string.bookmarks_add_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.bookmarks_field_title)) },
                    singleLine = true,
                    isError = !titleValid,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pageText,
                    onValueChange = { pageText = it.filter { c -> c.isDigit() }.take(6) },
                    label = { Text(stringResource(R.string.bookmarks_field_page)) },
                    supportingText = { Text(stringResource(R.string.bookmarks_field_page_range, pageCount)) },
                    singleLine = true,
                    isError = !pageValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(title.trim(), (page ?: 1) - 1) },
                enabled = titleValid && pageValid
            ) { Text(stringResource(R.string.bookmarks_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
