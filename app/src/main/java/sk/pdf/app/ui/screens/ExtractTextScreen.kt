// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens
import sk.pdf.app.util.safeLaunch

import androidx.compose.ui.res.stringResource
import sk.pdf.app.R

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.PdfFileInfo
import sk.pdf.app.domain.operations.TextExtractionOptions
import sk.pdf.app.domain.operations.TextExtractor
import sk.pdf.app.ui.components.*
import kotlinx.coroutines.launch

/**
 * Screen for extracting text from PDFs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtractTextScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val textExtractor = remember { TextExtractor() }
    
    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(sk.pdf.app.util.PendingToolInput.takeFileInfo(context)) }
    var hasExtractableText by remember { mutableStateOf<Boolean?>(null) }
    var previewText by remember { mutableStateOf("") }
    var addPageBreaks by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var isChecking by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    
    // File picker launcher
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            selectedFile = FileManager.getFileInfo(context, uri)
            hasExtractableText = null
            previewText = ""
            
            // Check if PDF has extractable text
            scope.launch {
                isChecking = true
                hasExtractableText = textExtractor.hasExtractableText(context, uri)
                
                if (hasExtractableText == true) {
                    // Get preview of first page
                    previewText = textExtractor.extractFromPage(context, uri, 1)
                        .take(500)
                        .let { if (it.length == 500) "$it..." else it }
                }
                isChecking = false
            }
        }
    }
    
    // Save file launcher
    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        uri?.let { saveUri ->
            val file = selectedFile ?: return@let
            
            scope.launch {
                isProcessing = true
                progress = 0f
                
                context.contentResolver.openOutputStream(saveUri)?.use { outputStream ->
                    val options = TextExtractionOptions(
                        addPageBreaks = addPageBreaks,
                        preserveLineBreaks = true
                    )
                    
                    val result = textExtractor.extractToTextFile(
                        context = context,
                        inputUri = file.uri,
                        outputStream = outputStream,
                        options = options,
                        onProgress = { progress = it }
                    )
                    
                    result.fold(
                        onSuccess = { extractResult ->
                            resultSuccess = true
                            resultMessage = buildString {
                                append(context.getString(R.string.text_extracted_successfully))
                                append(context.getString(R.string.characters, extractResult.characterCount))
                                append(context.getString(R.string.words, extractResult.wordCount))
                                append(context.getString(R.string.pages, extractResult.pageCount))
                            }
                            selectedFile = null
                        },
                        onFailure = { error ->
                            resultSuccess = false
                            resultMessage = error.message ?: context.getString(R.string.extraction_failed_2)
                        }
                    )
                } ?: run {
                    resultSuccess = false
                    resultMessage = context.getString(R.string.error_cannot_create_output)
                }
                
                isProcessing = false
                showResult = true
            }
        }
    }
    
    Scaffold(
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.tool_extract_text),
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
                        icon = Icons.Default.TextFields,
                        title = stringResource(R.string.metadata_no_pdf_selected),
                        subtitle = stringResource(R.string.extract_no_pdf_subtitle),
                        actionText = stringResource(R.string.action_open_pdf),
                        onAction = { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) },
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(vertical = 16.dp)
                    ) {
                        // Selected file info
                        item {
                            FileItemCard(
                                fileName = selectedFile!!.name,
                                fileSize = selectedFile!!.formattedSize,
                                onRemove = { 
                                    selectedFile = null
                                    hasExtractableText = null
                                    previewText = ""
                                }
                            )
                        }
                        
                        // Text availability status
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.largeIncreased,
                                colors = CardDefaults.cardColors(
                                    containerColor = when (hasExtractableText) {
                                        true -> MaterialTheme.colorScheme.primaryContainer
                                        false -> MaterialTheme.colorScheme.errorContainer
                                        null -> MaterialTheme.colorScheme.surfaceVariant
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isChecking) {
                                        LoadingIndicator(
                                            modifier = Modifier.size(24.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = when (hasExtractableText) {
                                                true -> Icons.Default.CheckCircle
                                                false -> Icons.Default.Warning
                                                null -> Icons.Default.HourglassEmpty
                                            },
                                            contentDescription = null
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = when {
                                                isChecking -> stringResource(R.string.analyzing_pdf)
                                                hasExtractableText == true -> stringResource(R.string.text_found)
                                                hasExtractableText == false -> stringResource(R.string.no_text_detected)
                                                else -> stringResource(R.string.checking)
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        if (hasExtractableText == false) {
                                            Text(
                                                text = stringResource(R.string.this_appears_to_be_a),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        
                        // Preview
                        if (previewText.isNotEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.preview),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.largeIncreased,
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                                ) {
                                    Text(
                                        text = previewText,
                                        modifier = Modifier.padding(12.dp),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                        
                        // Options
                        item {
                            Text(
                                text = stringResource(R.string.options),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.largeIncreased,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.add_page_breaks),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = stringResource(R.string.insert_markers_between_pages),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = addPageBreaks,
                                        onCheckedChange = { addPageBreaks = it }
                                    )
                                }
                            }
                        }
                    }
                }
                
                // Progress overlay
                if (isProcessing) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp)
                            .align(Alignment.Center),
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
                                message = stringResource(R.string.extracting_text)
                            )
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
                        text = stringResource(R.string.extract_to_text_file),
                        onClick = {
                            val baseName = selectedFile!!.name.removeSuffix(".pdf")
                            saveFileLauncher.safeLaunch("${baseName}.txt", context)
                        },
                        enabled = hasExtractableText == true,
                        isLoading = isProcessing,
                        icon = Icons.Default.TextFields
                    )
                
                }
            }
            }
        }
    }
    
    // Result dialog
    if (showResult) {
        ResultDialog(
            isSuccess = resultSuccess,
            title = if (resultSuccess) stringResource(R.string.extraction_complete) else stringResource(R.string.extraction_failed),
            message = resultMessage,
            onDismiss = { showResult = false }
        )
    }
}
