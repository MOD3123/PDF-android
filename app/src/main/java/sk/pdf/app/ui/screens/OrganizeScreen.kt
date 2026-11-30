// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.PdfFileInfo
import sk.pdf.app.domain.operations.PdfOrganizer
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import sk.pdf.app.util.safeLaunch

/**
 * Screen for organizing PDF pages (remove, reorder) - Material 3 Expressive.
 * Requires androidx.compose.material3 1.4.0+.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OrganizeScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val organizer = remember { PdfOrganizer() }

    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(sk.pdf.app.util.PendingToolInput.takeFileInfo(context)) }
    var pageCount by remember { mutableStateOf(0) }
    var selectedPages by remember { mutableStateOf(setOf<Int>()) }
    var isRemoveMode by remember { mutableStateOf(true) } // true = remove, false = keep/reorder
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var useCustomLocation by remember { mutableStateOf(false) }
    var resultUri by remember { mutableStateOf<Uri?>(null) }

    // File picker launcher
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            selectedFile = FileManager.getFileInfo(context, uri)
            selectedPages = setOf()

            scope.launch {
                pageCount = organizer.getPageCount(context, uri)
            }
        }
    }

    // Save file launcher (for custom location)
    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { saveUri ->
            val file = selectedFile ?: return@let

            scope.launch {
                isProcessing = true
                progress = 0f

                context.contentResolver.openOutputStream(saveUri)?.use { outputStream ->
                    val result = if (isRemoveMode) {
                        organizer.removePages(
                            context = context,
                            inputUri = file.uri,
                            outputStream = outputStream,
                            pagesToRemove = selectedPages,
                            onProgress = { progress = it }
                        )
                    } else {
                        organizer.reorderPages(
                            context = context,
                            inputUri = file.uri,
                            outputStream = outputStream,
                            newOrder = selectedPages.sorted(),
                            onProgress = { progress = it }
                        )
                    }

                    result.fold(
                        onSuccess = { organizeResult ->
                            resultSuccess = true
                            resultUri = saveUri
                            resultMessage = if (isRemoveMode) {
                                context.getString(R.string.removed_pages_result_has_pages, organizeResult.pagesRemoved, organizeResult.resultPageCount)
                            } else {
                                context.getString(R.string.extracted_pages, organizeResult.resultPageCount)
                            }
                            selectedFile = null
                            selectedPages = setOf()
                        },
                        onFailure = { error ->
                            resultSuccess = false
                            resultMessage = error.message ?: context.getString(R.string.operation_failed)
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

    // Function to organize with default location
    fun organizeWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f

            val result = withContext(Dispatchers.IO) {
                try {
                    val file = selectedFile!!
                    val baseName = file.name.removeSuffix(".pdf")
                    val suffix = if (isRemoveMode) "_edited" else "_extracted"
                    val fileName = "${baseName}${suffix}.pdf"
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)

                    if (outputResult != null) {
                        val organizeResult = if (isRemoveMode) {
                            organizer.removePages(
                                context = context,
                                inputUri = file.uri,
                                outputStream = outputResult.outputStream,
                                pagesToRemove = selectedPages,
                                onProgress = { progress = it }
                            )
                        } else {
                            organizer.reorderPages(
                                context = context,
                                inputUri = file.uri,
                                outputStream = outputResult.outputStream,
                                newOrder = selectedPages.sorted(),
                                onProgress = { progress = it }
                            )
                        }

                        outputResult.outputStream.close()

                        organizeResult.fold(
                            onSuccess = { oResult ->
                                val message = if (isRemoveMode) {
                                    context.getString(R.string.removed_pages_result_has_pages_2, oResult.pagesRemoved, oResult.resultPageCount, OutputFolderManager.getOutputFolderPath(context), outputResult.outputFile.fileName)
                                } else {
                                    context.getString(R.string.extracted_pages_saved_to, oResult.resultPageCount, OutputFolderManager.getOutputFolderPath(context), outputResult.outputFile.fileName)
                                }
                                Triple(true, message, outputResult.outputFile.contentUri)
                            },
                            onFailure = { error ->
                                outputResult.outputFile.file.delete()
                                Triple(false, error.message ?: context.getString(R.string.operation_failed), null)
                            }
                        )
                    } else {
                        Triple(false, context.getString(R.string.error_cannot_create_output), null)
                    }
                } catch (e: Exception) {
                    Triple(false, e.message ?: context.getString(R.string.operation_failed), null)
                }
            }

            resultSuccess = result.first
            resultMessage = result.second
            resultUri = result.third
            if (resultSuccess) {
                selectedFile = null
                selectedPages = setOf()
            }
            isProcessing = false
            showResult = true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.tool_organize_pages),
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
                        icon = Icons.Default.SwapVert,
                        title = stringResource(R.string.metadata_no_pdf_selected),
                        subtitle = stringResource(R.string.organize_no_pdf_subtitle),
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
                        FileItemCard(
                            fileName = selectedFile!!.name,
                            fileSize = "${pageCount} pages • ${selectedFile!!.formattedSize}",
                            onRemove = {
                                selectedFile = null
                                selectedPages = setOf()
                                pageCount = 0
                            }
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        // Mode toggle (connected button group)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                        ) {
                            ToggleButton(
                                checked = isRemoveMode,
                                onCheckedChange = {
                                    isRemoveMode = true
                                    selectedPages = setOf()
                                },
                                modifier = Modifier.weight(1f),
                                shapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = null,
                                    modifier = Modifier.size(ToggleButtonDefaults.IconSize)
                                )
                                Spacer(Modifier.size(ToggleButtonDefaults.IconSpacing))
                                Text(
                                    stringResource(R.string.organize_remove_pages),
                                    maxLines = 1
                                )
                            }
                            ToggleButton(
                                checked = !isRemoveMode,
                                onCheckedChange = {
                                    isRemoveMode = false
                                    selectedPages = setOf()
                                },
                                modifier = Modifier.weight(1f),
                                shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
                            ) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(ToggleButtonDefaults.IconSize)
                                )
                                Spacer(Modifier.size(ToggleButtonDefaults.IconSpacing))
                                Text(
                                    stringResource(R.string.organize_reorder_pages),
                                    maxLines = 1
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Selection info
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isRemoveMode) {
                                    stringResource(R.string.select_pages_to_remove)
                                } else {
                                    stringResource(R.string.select_pages_to_extract_in)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )

                            Row {
                                TextButton(onClick = {
                                    selectedPages = (1..pageCount).toSet()
                                }) {
                                    Text(stringResource(R.string.action_select_all))
                                }
                                TextButton(onClick = {
                                    selectedPages = setOf()
                                }) {
                                    Text(stringResource(R.string.action_select_none))
                                }
                            }
                        }

                        Text(
                            text = stringResource(R.string.selected_of_count, selectedPages.size, pageCount),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )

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
                            columns = 3,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Progress overlay
                if (isProcessing) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp)
                            .align(Alignment.Center),
                        shape = MaterialTheme.shapes.extraLarge,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            ExpressiveOperationProgress(
                                progress = progress,
                                message = if (isRemoveMode) stringResource(R.string.removing_pages) else stringResource(R.string.extracting_pages)
                            )
                        }
                    }
                }
            }

            // Bottom action area
            if (selectedFile != null) {
                Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(16.dp)
                ) {
                    val canProcess = selectedPages.isNotEmpty() &&
                            (isRemoveMode && selectedPages.size < pageCount) ||
                            (!isRemoveMode && selectedPages.isNotEmpty())

                    // Save location option
                    SaveLocationToggle(
                        useCustomLocation = useCustomLocation,
                        onUseCustomLocationChange = { useCustomLocation = it }
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    ExpressiveActionButton(
                        text = if (isRemoveMode) {
                            stringResource(R.string.remove_pages, selectedPages.size)
                        } else {
                            stringResource(R.string.extract_pages, selectedPages.size)
                        },
                        onClick = {
                            if (useCustomLocation) {
                                val baseName = selectedFile!!.name.removeSuffix(".pdf")
                                val suffix = if (isRemoveMode) "_edited" else "_extracted"
                                saveFileLauncher.safeLaunch("${baseName}${suffix}.pdf", context)
                            } else {
                                organizeWithDefaultLocation()
                            }
                        },
                        enabled = canProcess,
                        isLoading = isProcessing,
                        icon = if (isRemoveMode) Icons.Default.Delete else Icons.Default.ContentCopy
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
            title = if (resultSuccess) stringResource(R.string.result_success) else stringResource(R.string.result_error),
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