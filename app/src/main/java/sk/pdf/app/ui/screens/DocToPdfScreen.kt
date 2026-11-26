// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens

import sk.pdf.app.ui.components.CookieBadge
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import sk.pdf.app.R
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.HistoryManager
import sk.pdf.app.data.OperationType
import sk.pdf.app.data.SafUriManager
import sk.pdf.app.domain.operations.AnyToPdfConverter
import sk.pdf.app.domain.operations.OfficeConverter
import sk.pdf.app.domain.operations.PdfSourceKind
import sk.pdf.app.domain.operations.WebViewDocxToPdfConverter
import sk.pdf.app.util.FileOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class DocToPdfViewModel : ViewModel() {
    private val converter = OfficeConverter()
    private val anyConverter = AnyToPdfConverter()

    private val _isConverting = MutableStateFlow(false)
    val isConverting: StateFlow<Boolean> = _isConverting.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _resultFile = MutableStateFlow<File?>(null)
    val resultFile: StateFlow<File?> = _resultFile.asStateFlow()

    fun convert(
        context: android.content.Context,
        source: File,
        kind: PdfSourceKind,
        attachedWebView: android.webkit.WebView? = null
    ) {
        if (_isConverting.value) return
        viewModelScope.launch {
            _isConverting.value = true
            _error.value = null
            _resultFile.value = null
            try {
                val out = File(
                    context.cacheDir,
                    source.nameWithoutExtension + "_${System.currentTimeMillis()}.pdf"
                )
                val appContext = context.applicationContext
                if (kind == PdfSourceKind.WORD) {
                    val webViewConverter = WebViewDocxToPdfConverter()
                    val viewerResult = if (attachedWebView != null) {
                        withContext(Dispatchers.Main) {
                            webViewConverter.convertWithWebView(source, out, attachedWebView, context)
                        }
                    } else {
                        webViewConverter.convertDocxToPdf(source, out, appContext)
                    }
                    if (viewerResult.isFailure) {
                        withContext(Dispatchers.IO) {
                            converter.convertDocxToPdf(source, out, appContext)
                        }
                    }
                } else {
                    val result = anyConverter.convert(appContext, source, out, kind)
                    result.exceptionOrNull()?.let { throw it }
                }
                _resultFile.value = out
            } catch (e: Exception) {
                _error.value = e.localizedMessage ?: context.getString(R.string.conversion_failed_2)
            }
            _isConverting.value = false
        }
    }

    fun reset() {
        _resultFile.value = null
        _error.value = null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocToPdfScreen(
    onNavigateBack: () -> Unit,
    onOpenPdfViewer: (Uri, String) -> Unit,
    onCreateBlank: () -> Unit = {},
    viewModel: DocToPdfViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isConverting by viewModel.isConverting.collectAsState()
    val error by viewModel.error.collectAsState()
    val resultFile by viewModel.resultFile.collectAsState()

    var sourceUri by remember { mutableStateOf<Uri?>(null) }
    var sourceFile by remember { mutableStateOf<File?>(null) }
    var sourceName by remember { mutableStateOf("") }
    var sourceKind by remember { mutableStateOf<PdfSourceKind?>(null) }
    var converterWebView by remember { mutableStateOf<WebView?>(null) }

    val pickDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            scope.launch(Dispatchers.IO) {
                try {
                    val info = FileManager.getFileInfo(context, it)
                    val name = info?.name ?: "document.docx"
                    val kind = PdfSourceKind.detect(name, context.contentResolver.getType(it))
                    if (kind == null || kind.isUnsupportedLegacy) {
                        withContext(Dispatchers.Main) {
                            android.widget.Toast.makeText(
                                context,
                                context.getString(
                                    if (kind == null) R.string.create_pdf_unsupported
                                    else R.string.create_pdf_legacy_unsupported
                                ),
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                        return@launch
                    }
                    val dest = File(context.cacheDir, "doctopdf_${System.currentTimeMillis()}_$name")
                    context.contentResolver.openInputStream(it)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    withContext(Dispatchers.Main) {
                        sourceUri = it
                        sourceFile = dest
                        sourceName = name
                        sourceKind = kind
                        viewModel.reset()
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    val saveCopyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val out = resultFile
        if (uri != null && out != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        out.inputStream().use { input -> input.copyTo(output) }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    // First-page preview of the converted PDF
    var previewBitmap by remember(resultFile) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(resultFile) {
        val file = resultFile
        if (file != null) {
            withContext(Dispatchers.IO) {
                try {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)?.use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            if (renderer.pageCount > 0) {
                                renderer.openPage(0).use { page ->
                                    val bmp = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    previewBitmap = bmp
                                }
                            }
                        }
                    }
                    HistoryManager.recordSuccess(
                        context = context,
                        operationType = OperationType.DOC_TO_PDF,
                        inputFileName = sourceName,
                        outputFileName = file.name,
                        details = context.getString(R.string.converted_to_pdf_2, sourceName)
                    )
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        } else {
            previewBitmap = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.tool_create_pdf))
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.experimental),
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
    ) { paddingValues ->
        Column(
            modifier = Modifier.fillMaxSize().padding(paddingValues).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(
                shape = MaterialTheme.shapes.largeIncreased,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CookieBadge(icon = Icons.Default.Description)
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = sourceName.ifBlank { stringResource(R.string.create_pdf_pick_file) },
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (sourceFile != null) {
                                sourceName.substringAfterLast('.', "").uppercase() + " · " +
                                    FileManager.formatFileSize(sourceFile!!.length())
                            } else stringResource(R.string.doc_no_file),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (sourceFile != null) {
                        IconButton(onClick = {
                            sourceUri = null
                            sourceFile = null
                            sourceName = ""
                            sourceKind = null
                            viewModel.reset()
                        }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_remove))
                        }
                    }
                }
            }

            FilledTonalButton(
                onClick = {
                    // Many providers report wrong MIME types for .md/.eml/.mhtml, so
                    // everything is offered and validated by extension afterwards.
                    pickDocLauncher.launch(arrayOf("*/*"))
                },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.create_pdf_pick_file))
            }

            if (sourceKind == PdfSourceKind.WORD_LEGACY) {
                Text(
                    text = stringResource(R.string.create_pdf_doc_text_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            Button(
                onClick = {
                    val file = sourceFile
                    val kind = sourceKind
                    if (file != null && kind != null) viewModel.convert(context, file, kind, converterWebView)
                },
                enabled = sourceFile != null && !isConverting,
                shapes = ButtonDefaults.shapes(),
                contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight),
                modifier = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.MediumContainerHeight)
            ) {
                if (isConverting) {
                    LoadingIndicator(
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.doc_converting))
                } else {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.doc_convert))
                }
            }

            error?.let {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            val result = resultFile
            if (result != null) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        previewBitmap?.let { bmp ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)
                                    .clip(RoundedCornerShape(8.dp)).background(androidx.compose.ui.graphics.Color.White)
                            )
                        } ?: LoadingIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.doc_convert_done),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        // Persistent app-private dir: cacheDir *.pdf files
                                        // are wiped on app close, which broke history
                                        // re-open of converted PDFs (error screen).
                                        val convertedDir = File(context.filesDir, "converted").apply { mkdirs() }
                                        val cached = File(convertedDir, "doctopdf_view_${System.currentTimeMillis()}.pdf")
                                        result.inputStream().use { input ->
                                            cached.outputStream().use { output -> input.copyTo(output) }
                                        }
                                        SafUriManager.addRecentFile(context, Uri.fromFile(cached))
                                        withContext(Dispatchers.Main) {
                                            onOpenPdfViewer(Uri.fromFile(cached), result.name)
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.OpenInNew, contentDescription = null)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.doc_open_pdf))
                            }
                            OutlinedButton(
                                onClick = {
                                    try {
                                        val shareUri = FileProvider.getUriForFile(
                                            context, "${context.packageName}.provider", result
                                        )
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/pdf"
                                            putExtra(Intent.EXTRA_STREAM, shareUri)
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
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.doc_share))
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(
                            onClick = { saveCopyLauncher.launch(sourceName.substringBeforeLast(".") + ".pdf") }
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.doc_save_copy))
                        }
                    }
                }
            }

            if (resultFile == null && !isConverting) {
                OutlinedButton(
                    onClick = onCreateBlank,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.NoteAdd, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.tool_blank_pdf))
                }
                Text(
                    text = stringResource(R.string.create_pdf_supported_formats),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // Hint: open existing docs straight into the viewer
                Text(
                    text = stringResource(R.string.desc_view_doc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Hidden WebView attached to hierarchy for accurate Chromium print conversion
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(1080, 1920)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = true
                            allowContentAccess = true
                        }
                        converterWebView = this
                    }
                },
                modifier = Modifier
                    .size(1.dp)
                    .alpha(0.01f)
            )
        }
    }
}
