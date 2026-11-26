// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import sk.pdf.app.domain.operations.ScriptEditor
import sk.pdf.app.domain.operations.ScriptEntry
import sk.pdf.app.domain.operations.ScriptScan
import sk.pdf.app.domain.operations.ScriptTarget
import sk.pdf.app.elementeditor.engine.FormFieldEditor
import sk.pdf.app.elementeditor.engine.FormFieldItem
import sk.pdf.app.ui.components.ExpressiveEmptyState
import sk.pdf.app.ui.components.ToolTopBar
import sk.pdf.app.util.safeLaunch

/**
 * Holds the opened PDF for Tools > JavaScript. This tool never runs a script: it reads them,
 * rewrites, adds and removes them in the document, and checks them statically.
 */
class JsEditorViewModel : ViewModel(), ScriptHost {

    var sourceName by mutableStateOf("")
        private set
    var loading by mutableStateOf(false)
        private set
    var hasDocument by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    // Changes made since the file was opened or last saved as a copy.
    var dirty by mutableStateOf(false)
        private set

    override var scan by mutableStateOf<ScriptScan?>(null)
        private set
    override var fieldNames by mutableStateOf<Set<String>>(emptySet())
        private set
    override var busy by mutableStateOf(false)
        private set
    override var pageCount by mutableStateOf(0)
        private set

    @Volatile
    private var doc: PDDocument? = null
    private val mutex = Mutex()

    fun open(context: Context, uri: Uri, name: String) {
        val app = context.applicationContext
        loading = true
        error = null
        viewModelScope.launch {
            mutex.withLock {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("Cannot open the file")
                        PDDocument.load(bytes)
                    }
                }
                result.onSuccess { loaded ->
                    doc?.close()
                    doc = loaded
                    sourceName = name
                    hasDocument = true
                    dirty = false
                    pageCount = loaded.numberOfPages
                    rescan(loaded)
                }
                result.onFailure { t ->
                    error = if (t is InvalidPasswordException) {
                        app.getString(R.string.js_encrypted)
                    } else {
                        app.getString(R.string.js_error, t.message ?: t.javaClass.simpleName)
                    }
                }
                loading = false
            }
        }
    }

    fun close() {
        viewModelScope.launch {
            mutex.withLock {
                doc?.close()
                doc = null
                hasDocument = false
                scan = null
                fieldNames = emptySet()
                pageCount = 0
                dirty = false
                sourceName = ""
            }
        }
    }

    fun saveCopy(context: Context, output: Uri) {
        val app = context.applicationContext
        viewModelScope.launch {
            mutex.withLock {
                val d = doc ?: return@withLock
                busy = true
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val out = app.contentResolver.openOutputStream(output, "wt") ?: error("Cannot write the file")
                        out.use { d.save(it) }
                    }.isSuccess
                }
                busy = false
                if (ok) dirty = false
                Toast.makeText(app, app.getString(if (ok) R.string.js_saved_copy else R.string.js_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---- ScriptHost -------------------------------------------------------------------

    override fun fieldsOnPage(page: Int): List<FormFieldItem> {
        val d = doc ?: return emptyList()
        if (page !in 0 until d.numberOfPages) return emptyList()
        return try {
            FormFieldEditor.list(d.getPage(page))
        } catch (_: Exception) {
            emptyList()
        }
    }

    override fun save(key: String, code: String, onResult: (Boolean) -> Unit) =
        edit(onResult) { _, entries ->
            val entry = entries.firstOrNull { it.key == key } ?: return@edit false
            ScriptEditor.setCode(entry, code)
            true
        }

    override fun delete(key: String, onResult: (Boolean) -> Unit) =
        edit(onResult) { _, entries ->
            val entry = entries.firstOrNull { it.key == key } ?: return@edit false
            ScriptEditor.remove(entry)
            true
        }

    override fun add(target: ScriptTarget, code: String, onResult: (String?) -> Unit) {
        val before = scan?.entries?.map { it.key }?.toSet() ?: emptySet()
        edit({ ok -> onResult(if (ok) scan?.entries?.firstOrNull { it.key !in before }?.key else null) }) { d, _ ->
            ScriptEditor.add(d, target, code)
        }
    }

    private fun edit(onResult: (Boolean) -> Unit, change: (PDDocument, List<ScriptEntry>) -> Boolean) {
        viewModelScope.launch {
            var ok = false
            mutex.withLock {
                val d = doc
                if (d == null) return@withLock
                busy = true
                try {
                    val entries = scan?.entries ?: emptyList()
                    ok = withContext(Dispatchers.IO) { change(d, entries) }
                    if (ok) dirty = true
                    rescan(d)
                } catch (_: Throwable) {
                    ok = false
                } finally {
                    busy = false
                }
            }
            onResult(ok)
        }
    }

    private suspend fun rescan(d: PDDocument) {
        val (s, names) = withContext(Dispatchers.IO) { ScriptEditor.scan(d) to ScriptEditor.fieldNames(d) }
        scan = s
        fieldNames = names
    }

    override fun onCleared() {
        runCatching { doc?.close() }
        doc = null
    }
}

/** Tools > JavaScript: view, edit, add and statically check a PDF's scripts. Scripts are never run. */
@Composable
fun JsEditorScreen(
    mode: JsMode,
    onNavigateBack: () -> Unit,
    viewModel: JsEditorViewModel = viewModel(),
) {
    val context = LocalContext.current
    var confirmLeave by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            val name = runCatching {
                context.contentResolver.query(it, null, null, null, null)?.use { c ->
                    val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (c.moveToFirst() && i >= 0) c.getString(i) else null
                }
            }.getOrNull() ?: "PDF"
            viewModel.open(context, it, name)
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { viewModel.saveCopy(context, it) }
    }
    val leave = { if (viewModel.dirty) confirmLeave = true else onNavigateBack() }

    if (viewModel.hasDocument) {
        ScriptManagerContent(
            host = viewModel,
            mode = mode,
            canSaveCopy = viewModel.dirty && !viewModel.busy,
            onSaveCopy = {
                val base = viewModel.sourceName.removeSuffix(".pdf").ifBlank { "document" }
                saver.launch(base + "_js.pdf")
            },
            onClose = leave,
        )
    } else {
        Scaffold(
            topBar = { ToolTopBar(title = stringResource(mode.titleRes), onNavigateBack = onNavigateBack) },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                JsWarningBanner(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        viewModel.loading -> CircularProgressIndicator()
                        else -> ExpressiveEmptyState(
                            icon = Icons.Filled.Code,
                            title = stringResource(mode.titleRes),
                            subtitle = viewModel.error ?: stringResource(mode.descRes),
                            actionText = stringResource(R.string.action_open_pdf),
                            onAction = { picker.safeLaunch(arrayOf("application/pdf"), context) },
                        )
                    }
                }
            }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.js_leave_title)) },
            text = { Text(stringResource(R.string.js_leave_text)) },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; onNavigateBack() }) {
                    Text(stringResource(R.string.js_discard), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}
