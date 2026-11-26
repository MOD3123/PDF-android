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
import sk.pdf.app.domain.operations.HtmlToPdfConverter
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screen for converting HTML/URLs to PDF.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HtmlToPdfScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val converter = remember { HtmlToPdfConverter() }
    
    // State
    var htmlInput by remember { mutableStateOf("") }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var useCustomLocation by remember { mutableStateOf(false) }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    
    val isInputValid = htmlInput.isNotBlank()
    
    // Save file launcher (for custom location)
    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { saveUri ->
            scope.launch {
                isProcessing = true
                progress = 0f
                
                context.contentResolver.openOutputStream(saveUri)?.use { outputStream ->
                    val result = converter.convertHtmlToPdf(
                        context = context,
                        htmlContent = htmlInput,
                        outputStream = outputStream,
                        onProgress = { progress = it }
                    )
                    
                    result.fold(
                        onSuccess = { conversionResult ->
                            resultSuccess = true
                            resultUri = saveUri
                            resultMessage = context.getString(R.string.pdf_created_successfully_pages, conversionResult.pageCount)
                            
                            // Add to recent files
                            sk.pdf.app.data.SafUriManager.addRecentFile(context, saveUri)
                            
                            // Record in history
                            scope.launch {
                                sk.pdf.app.data.HistoryManager.recordSuccess(
                                    context = context,
                                    operationType = sk.pdf.app.data.OperationType.HTML_TO_PDF,
                                    inputFileName = context.getString(R.string.html_content),
                                    outputFileUri = saveUri,
                                    outputFileName = "html_to_pdf.pdf",
                                    details = context.getString(R.string.converted_to_pdf_with_pages, conversionResult.pageCount)
                                )
                            }
                            
                            htmlInput = ""
                        },
                        onFailure = { error ->
                            resultSuccess = false
                            resultMessage = error.message ?: context.getString(R.string.conversion_failed_2)
                            
                            // Record failure in history
                            scope.launch {
                                sk.pdf.app.data.HistoryManager.recordFailure(
                                    context = context,
                                    operationType = sk.pdf.app.data.OperationType.HTML_TO_PDF,
                                    inputFileName = context.getString(R.string.html_content),
                                    errorMessage = error.message
                                )
                            }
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
    
    // Function to convert with default location
    fun convertWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f
            
            val result = withContext(Dispatchers.IO) {
                try {
                    val fileName = "html_document_${System.currentTimeMillis()}.pdf"
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)
                    
                    if (outputResult != null) {
                        val convResult = converter.convertHtmlToPdf(
                            context = context,
                            htmlContent = htmlInput,
                            outputStream = outputResult.outputStream,
                            onProgress = { progress = it }
                        )
                        
                        outputResult.outputStream.close()
                        
                        convResult.fold(
                            onSuccess = { cResult ->
                                Triple(true, context.getString(R.string.pdf_created_successfully_pages_saved, cResult.pageCount, OutputFolderManager.getOutputFolderPath(context), outputResult.outputFile.fileName), outputResult.outputFile.contentUri)
                            },
                            onFailure = { error ->
                                outputResult.outputFile.file.delete()
                                Triple(false, error.message ?: context.getString(R.string.conversion_failed_2), null)
                            }
                        )
                    } else {
                        Triple(false, context.getString(R.string.error_cannot_create_output), null)
                    }
                } catch (e: Exception) {
                    Triple(false, e.message ?: context.getString(R.string.conversion_failed_2), null)
                }
            }
            
            resultSuccess = result.first
            resultMessage = result.second
            resultUri = result.third
            
            // Record in history
            if (resultSuccess && result.third != null) {
                sk.pdf.app.data.SafUriManager.addRecentFile(context, result.third!!)
                
                sk.pdf.app.data.HistoryManager.recordSuccess(
                    context = context,
                    operationType = sk.pdf.app.data.OperationType.HTML_TO_PDF,
                    inputFileName = context.getString(R.string.html_content),
                    outputFileUri = result.third,
                    outputFileName = "html_to_pdf.pdf",
                    details = resultMessage.substringBefore("\n\nSaved to:")
                )
            } else if (!resultSuccess) {
                sk.pdf.app.data.HistoryManager.recordFailure(
                    context = context,
                    operationType = sk.pdf.app.data.OperationType.HTML_TO_PDF,
                    inputFileName = context.getString(R.string.html_content),
                    errorMessage = resultMessage
                )
            }
            
            if (resultSuccess) {
                htmlInput = ""
            }
            isProcessing = false
            showResult = true
        }
    }
    
    Scaffold(
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.tool_html_to_pdf),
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
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(vertical = 16.dp)
                ) {
                    // Input field
                    item {
                        OutlinedTextField(
                            value = htmlInput,
                            onValueChange = { htmlInput = it },
                            label = { Text(stringResource(R.string.html_content_label)) },
                            placeholder = { Text("<html>\n  <body>\n    <h1>Hello</h1>\n  </body>\n</html>") },
                            minLines = 8,
                            maxLines = 15,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    
                    // Quick templates
                    run {
                        item {
                            Text(
                                text = stringResource(R.string.quick_templates),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        
                        item {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AssistChip(
                                    onClick = {
                                        htmlInput = """
<!DOCTYPE html>
<html>
<head>
    <title>My Document</title>
    <style>
        body { font-family: Arial, sans-serif; padding: 20px; }
        h1 { color: #333; }
    </style>
</head>
<body>
    <h1>Document Title</h1>
    <p>Your content here...</p>
</body>
</html>
                                        """.trimIndent()
                                    },
                                    label = { Text(stringResource(R.string.html_basic_template)) }
                                )
                                AssistChip(
                                    onClick = {
                                        htmlInput = """
<!DOCTYPE html>
<html>
<head>
    <title>Invoice</title>
    <style>
        body { font-family: Arial; padding: 20px; }
        .header { text-align: center; margin-bottom: 30px; }
        table { width: 100%; border-collapse: collapse; }
        th, td { border: 1px solid #ddd; padding: 8px; text-align: left; }
        th { background: #f4f4f4; }
        .total { font-weight: bold; text-align: right; margin-top: 20px; }
    </style>
</head>
<body>
    <div class="header">
        <h1>INVOICE</h1>
        <p>Invoice #: 001</p>
        <p>Date: ${java.time.LocalDate.now()}</p>
    </div>
    <table>
        <tr><th>Item</th><th>Qty</th><th>Price</th></tr>
        <tr><td>Service</td><td>1</td><td>₹100.00</td></tr>
    </table>
    <p class="total">Total: ₹100.00</p>
</body>
</html>
                                        """.trimIndent()
                                    },
                                    label = { Text(stringResource(R.string.html_invoice_template)) }
                                )
                            }
                        }
                    }
                    
                    // Info card
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.largeIncreased,
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = stringResource(R.string.enter_html_code_to_convert),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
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
                                message = stringResource(R.string.converting_html)
                            )
                        }
                    }
                }
            }
            
            // Bottom action area
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    // Save location option
                    SaveLocationToggle(
                        useCustomLocation = useCustomLocation,
                        onUseCustomLocationChange = { useCustomLocation = it }
                    )
                    
                    Spacer(modifier = Modifier.height(12.dp))
                    
                    ExpressiveActionButton(
                        text = stringResource(R.string.doc_convert),
                        onClick = {
                            if (useCustomLocation) {
                                val fileName = "html_document_${System.currentTimeMillis()}.pdf"
                                saveFileLauncher.safeLaunch(fileName, context)
                            } else {
                                convertWithDefaultLocation()
                            }
                        },
                        enabled = isInputValid,
                        isLoading = isProcessing,
                        icon = Icons.Default.PictureAsPdf
                    )
                }
            }
        }
    }
    
    // Result dialog with View option
    if (showResult) {
        ResultDialog(
            isSuccess = resultSuccess,
            title = if (resultSuccess) stringResource(R.string.conversion_complete) else stringResource(R.string.conversion_failed),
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

