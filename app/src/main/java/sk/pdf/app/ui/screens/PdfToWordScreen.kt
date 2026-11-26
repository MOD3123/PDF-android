// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.HistoryManager
import sk.pdf.app.data.OperationType
import sk.pdf.app.domain.operations.PdfToWordConverter
import sk.pdf.app.domain.operations.PdfToWordMode
import sk.pdf.app.domain.operations.PdfToWordSummary
import sk.pdf.app.ui.components.CookieBadge
import java.io.File

private const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

class PdfToWordViewModel : ViewModel() {
    private val converter = PdfToWordConverter()

    private val _isConverting = MutableStateFlow(false)
    val isConverting: StateFlow<Boolean> = _isConverting.asStateFlow()

    private val _progress = MutableStateFlow(0 to 0)
    val progress: StateFlow<Pair<Int, Int>> = _progress.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _result = MutableStateFlow<Pair<File, PdfToWordSummary>?>(null)
    val result: StateFlow<Pair<File, PdfToWordSummary>?> = _result.asStateFlow()

    fun convert(context: android.content.Context, source: File, displayName: String, mode: PdfToWordMode) {
        if (_isConverting.value) return
        viewModelScope.launch {
            _isConverting.value = true
            _error.value = null
            _result.value = null
            _progress.value = 0 to 0
            val base = displayName.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").ifBlank { "document" }
            val out = File(context.cacheDir, "${base}_${System.currentTimeMillis()}.docx")
            val appContext = context.applicationContext
            converter.convert(appContext, source, out, mode) { done, total -> _progress.value = done to total }
                .fold(
                    onSuccess = { summary ->
                        _result.value = out to summary
                        HistoryManager.recordSuccess(
                            context = appContext,
                            operationType = OperationType.PDF_TO_WORD,
                            inputFileName = displayName,
                            outputFileName = "$base.docx",
                            details = appContext.getString(R.string.pdf_to_word_done, summary.pageCount)
                        )
                    },
                    onFailure = { e ->
                        _error.value = e.localizedMessage ?: appContext.getString(R.string.conversion_failed_2)
                        HistoryManager.recordFailure(
                            context = appContext,
                            operationType = OperationType.PDF_TO_WORD,
                            inputFileName = displayName,
                            errorMessage = e.message
                        )
                    }
                )
            _isConverting.value = false
        }
    }

    fun reset() {
        _result.value = null
        _error.value = null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfToWordScreen(
    onNavigateBack: () -> Unit,
    viewModel: PdfToWordViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isConverting by viewModel.isConverting.collectAsState()
    val progress by viewModel.progress.collectAsState()
    val error by viewModel.error.collectAsState()
    val result by viewModel.result.collectAsState()

    var sourceFile by remember { mutableStateOf<File?>(null) }
    var sourceName by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(PdfToWordMode.EDITABLE) }

    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            try {
                val name = FileManager.getFileInfo(context, uri)?.name ?: "document.pdf"
                val dest = File(context.cacheDir, "pdf2word_${System.currentTimeMillis()}.pdf")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                }
                withContext(Dispatchers.Main) {
                    sourceFile = dest
                    sourceName = name
                    viewModel.reset()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    val saveCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(DOCX_MIME)) { uri ->
        val file = result?.first
        if (uri != null && file != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { it.copyTo(out) }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    fun shareUri(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.tool_pdf_to_word))
                        Spacer(Modifier.width(8.dp))
                        Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
                            Text(
                                stringResource(R.string.experimental),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(
                shape = MaterialTheme.shapes.largeIncreased,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CookieBadge(icon = Icons.Default.PictureAsPdf)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            sourceName.ifBlank { stringResource(R.string.pdf_to_word_pick) },
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            sourceFile?.let { FileManager.formatFileSize(it.length()) } ?: stringResource(R.string.doc_no_file),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (sourceFile != null && !isConverting) {
                        IconButton(onClick = { sourceFile = null; sourceName = ""; viewModel.reset() }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_remove))
                        }
                    }
                }
            }

            FilledTonalButton(
                onClick = { pickPdf.launch(arrayOf("application/pdf")) },
                enabled = !isConverting,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.pdf_to_word_pick))
            }

            Text(stringResource(R.string.pdf_to_word_mode), fontWeight = FontWeight.Bold)
            ModeOption(
                selected = mode == PdfToWordMode.EDITABLE,
                title = stringResource(R.string.pdf_to_word_mode_editable),
                description = stringResource(R.string.pdf_to_word_mode_editable_desc),
                enabled = !isConverting,
                onClick = { mode = PdfToWordMode.EDITABLE }
            )
            ModeOption(
                selected = mode == PdfToWordMode.PAGE_IMAGES,
                title = stringResource(R.string.pdf_to_word_mode_images),
                description = stringResource(R.string.pdf_to_word_mode_images_desc),
                enabled = !isConverting,
                onClick = { mode = PdfToWordMode.PAGE_IMAGES }
            )

            Button(
                onClick = { sourceFile?.let { viewModel.convert(context, it, sourceName, mode) } },
                enabled = sourceFile != null && !isConverting,
                shapes = ButtonDefaults.shapes(),
                contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight),
                modifier = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.MediumContainerHeight)
            ) {
                if (isConverting) {
                    LoadingIndicator(color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(8.dp))
                    val (done, total) = progress
                    Text(
                        if (total > 0) stringResource(R.string.pdf_to_word_progress, (done * 100 / total).coerceIn(0, 100))
                        else stringResource(R.string.doc_converting)
                    )
                } else {
                    Icon(Icons.Default.Description, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.pdf_to_word_convert))
                }
            }

            error?.let {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(it, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(16.dp))
                }
            }

            result?.let { (file, summary) ->
                Card(
                    shape = RoundedCornerShape(20.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            stringResource(R.string.pdf_to_word_done, summary.pageCount),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        if (summary.imagePageCount > 0 && mode == PdfToWordMode.EDITABLE) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stringResource(R.string.pdf_to_word_image_pages_note, summary.imagePageCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    try {
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(shareUri(file), DOCX_MIME)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(intent)
                                    } catch (e: ActivityNotFoundException) {
                                        android.widget.Toast.makeText(
                                            context, context.getString(R.string.pdf_to_word_no_app),
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.OpenInNew, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.pdf_to_word_open))
                            }
                            OutlinedButton(
                                onClick = {
                                    try {
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = DOCX_MIME
                                            putExtra(Intent.EXTRA_STREAM, shareUri(file))
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.doc_share)))
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.doc_share))
                            }
                        }
                        TextButton(onClick = { saveCopy.launch(sourceName.substringBeforeLast('.') + ".docx") }) {
                            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.doc_save_copy))
                        }
                    }
                }
            }

            if (result == null && !isConverting) {
                Text(
                    stringResource(R.string.pdf_to_word_limits),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ModeOption(
    selected: Boolean,
    title: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        enabled = enabled,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
