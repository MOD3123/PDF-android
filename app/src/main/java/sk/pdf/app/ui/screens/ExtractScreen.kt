// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens
import androidx.compose.ui.res.stringResource
import sk.pdf.app.R
import sk.pdf.app.util.safeLaunch

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import sk.pdf.app.ui.components.PdfThumbnailGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.HistoryManager
import sk.pdf.app.data.OperationType
import sk.pdf.app.data.PdfFileInfo
import sk.pdf.app.domain.operations.PdfSplitter
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screen for extracting specific pages from PDF.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtractScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pdfSplitter = remember { PdfSplitter() }

    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(sk.pdf.app.util.PendingToolInput.takeFileInfo(context)) }
    var pageCount by remember { mutableStateOf(0) }
    var selectedPages by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var useCustomLocation by remember { mutableStateOf(false) }

    // File picker launcher - with PDF MIME type filter and validation
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            // Validate PDF file
            val mimeType = context.contentResolver.getType(uri)
            if (mimeType != "application/pdf") {
                // Invalid file type - ignore or show error
                return@let
            }
            val fileInfo = FileManager.getFileInfo(context, uri)
            selectedFile = fileInfo
            selectedPages = emptySet()

            scope.launch {
                pageCount = pdfSplitter.getPageCount(context, uri)
            }
        }
    }

    // Save file launcher (for custom location)
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { outputUri ->
            val file = selectedFile ?: return@let
            if (selectedPages.isEmpty()) return@let

            scope.launch {
                isProcessing = true
                progress = 0f

                val outputStream = context.contentResolver.openOutputStream(outputUri)
                if (outputStream != null) {
                    val result = pdfSplitter.extractPages(
                        context = context,
                        inputUri = file.uri,
                        pageNumbers = selectedPages.sorted(),
                        outputStream = outputStream,
                        onProgress = { progress = it }
                    )

                    outputStream.close()

                    result.fold(
                        onSuccess = { count ->
                            resultSuccess = true
                            resultMessage = context.getString(R.string.successfully_extracted_pages, count)
                            resultUri = outputUri
                        },
                        onFailure = { error ->
                            resultSuccess = false
                            resultMessage = error.message ?: context.getString(R.string.extraction_failed_2)
                        }
                    )
                } else {
                    resultSuccess = false
                    resultMessage = context.getString(R.string.error_cannot_create_output)
                }

                isProcessing = false
                showResult = true
            }
        }
    }

    // Function to extract with default location
    fun extractWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f
            val originalFile = selectedFile!!
            val pagesList = selectedPages.sorted()

            val result = withContext(Dispatchers.IO) {
                try {
                    val fileName = FileManager.generateOutputFileName("extracted")
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)

                    if (outputResult != null) {
                        val file = selectedFile!!
                        val extractResult = pdfSplitter.extractPages(
                            context = context,
                            inputUri = file.uri,
                            pageNumbers = pagesList,
                            outputStream = outputResult.outputStream,
                            onProgress = { progress = it }
                        )

                        outputResult.outputStream.close()

                        extractResult.fold(
                            onSuccess = { count ->
                                Triple(true, context.getString(R.string.successfully_extracted_pages_saved_to, count, OutputFolderManager.getOutputFolderPath(context), outputResult.outputFile.fileName), outputResult.outputFile.contentUri)
                            },
                            onFailure = { error ->
                                outputResult.outputFile.file.delete()
                                Triple(false, error.message ?: context.getString(R.string.extraction_failed_2), null)
                            }
                        )
                    } else {
                        Triple(false, context.getString(R.string.error_cannot_create_output), null)
                    }
                } catch (e: Exception) {
                    Triple(false, e.message ?: context.getString(R.string.extraction_failed_2), null)
                }
            }

            resultSuccess = result.first
            resultMessage = result.second
            resultUri = result.third

            // Record in history
            if (resultSuccess && result.third != null) {
                HistoryManager.recordSuccess(
                    context = context,
                    operationType = OperationType.EXTRACT,
                    inputFileName = originalFile.name,
                    outputFileUri = result.third,
                    outputFileName = "extracted_${originalFile.name}",
                    details = context.getString(R.string.extracted_pages_2, pagesList.size)
                )
            } else if (!resultSuccess) {
                HistoryManager.recordFailure(
                    context = context,
                    operationType = OperationType.EXTRACT,
                    inputFileName = originalFile.name,
                    errorMessage = result.second
                )
            }

            isProcessing = false
            showResult = true
        }
    }

    Scaffold(
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.tool_extract_pages),
                onNavigateBack = onNavigateBack
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // Content area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (selectedFile == null) {
                    ExpressiveEmptyState(
                        icon = Icons.Default.ContentCopy,
                        title = stringResource(R.string.compress_empty_title),
                        subtitle = stringResource(R.string.select_a_pdf_file_to),
                        actionText = stringResource(R.string.action_open_pdf),
                        onAction = { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) },
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                    ) {
                        Spacer(modifier = Modifier.height(16.dp))

                        // Selected file info
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.largeIncreased,
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CookieBadge(icon = Icons.Default.PictureAsPdf)
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = selectedFile!!.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        text = stringResource(R.string.pages_count_size, pageCount, selectedFile!!.formattedSize),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                                    )
                                }
                                IconButton(onClick = {
                                    selectedFile = null
                                    selectedPages = emptySet()
                                }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.action_remove),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Selection controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.select_pages_of, selectedPages.size, pageCount),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row {
                                TextButton(
                                    onClick = { selectedPages = (1..pageCount).toSet() }
                                ) {
                                    Text(stringResource(R.string.select_all))
                                }
                                TextButton(
                                    onClick = { selectedPages = emptySet() }
                                ) {
                                    Text(stringResource(R.string.action_clear))
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Page grid
                        PdfThumbnailGrid(
                            uri = selectedFile!!.uri,
                            pageCount = pageCount,
                            selectedPages = selectedPages,
                            onPageSelected = { pageNum ->
                                selectedPages = if (pageNum in selectedPages) {
                                    selectedPages - pageNum
                                } else {
                                    selectedPages + pageNum
                                }
                            },
                            columns = 4,
                            modifier = Modifier.fillMaxWidth().weight(1f)
                        )
                        // Save location option
                        SaveLocationToggle(
                            useCustomLocation = useCustomLocation,
                            onUseCustomLocationChange = { useCustomLocation = it }
                        )
                    }
                }

                // Progress overlay
                if (isProcessing) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = true,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            shape = MaterialTheme.shapes.extraLargeIncreased,
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                ExpressiveOperationProgress(
                                    progress = progress,
                                    message = stringResource(R.string.extracting_pages)
                                )
                            }
                        }
                    }
                }
            }

            // Bottom action area
            if (selectedFile != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        ExpressiveActionButton(
                            text = stringResource(R.string.extract_pages, selectedPages.size),
                            onClick = {
                                if (useCustomLocation) {
                                    val fileName = FileManager.generateOutputFileName("extracted")
                                    savePdfLauncher.safeLaunch(fileName, context)
                                } else {
                                    extractWithDefaultLocation()
                                }
                            },
                            enabled = selectedPages.isNotEmpty(),
                            isLoading = isProcessing,
                            icon = Icons.Default.ContentCopy
                        )

                    }
                }
            }
        }
    }

    // Result dialog with View option
    if (showResult) {
        ResultDialog(
            isSuccess = resultSuccess,
            title = if (resultSuccess) stringResource(R.string.extraction_complete) else stringResource(R.string.extraction_failed),
            message = resultMessage,
            onDismiss = {
                showResult = false
                resultUri = null
            },
            onAction = resultUri?.let { uri ->
                { scope.launch(Dispatchers.IO) { FileOpener.openPdf(context, uri) } }
            },
            actionText = stringResource(R.string.action_open_pdf)
        )
    }
}