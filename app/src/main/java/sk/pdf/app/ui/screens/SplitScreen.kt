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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import sk.pdf.app.ui.components.PdfThumbnailGrid
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.HistoryManager
import sk.pdf.app.data.OperationType
import sk.pdf.app.data.PdfFileInfo
import sk.pdf.app.domain.operations.PdfOrganizer
import sk.pdf.app.domain.operations.PdfSplitter
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.annotation.StringRes


/**
 * Split modes available in the UI.
 */
private enum class SplitMode(@StringRes val titleRes: Int, @StringRes val descRes: Int) {
    EXTRACT_RANGE(R.string.split_mode_extract_range, R.string.split_mode_extract_range_desc),
    ALL_PAGES(R.string.split_mode_all_pages, R.string.split_mode_all_pages_desc),
    SPECIFIC_PAGES(R.string.split_mode_specific_pages, R.string.split_mode_specific_pages_desc),
    VISUAL_SELECT(R.string.visual_selection, R.string.split_mode_visual_desc)
}

/**
 * Screen for splitting PDF files.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pdfSplitter = remember { PdfSplitter() }
    val organizer = remember { PdfOrganizer() }

    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(sk.pdf.app.util.PendingToolInput.takeFileInfo(context)) }
    var pageCount by remember { mutableStateOf(0) }
    var selectedMode by remember { mutableStateOf(SplitMode.EXTRACT_RANGE) }
    var startPage by remember { mutableStateOf("1") }
    var endPage by remember { mutableStateOf("1") }
    var specificPages by remember { mutableStateOf("") }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var showMultiOutputScreen by remember { mutableStateOf(false) }
    var useCustomLocation by remember { mutableStateOf(false) }

    // Visual Split Selection State
    var pages by remember { mutableStateOf<List<ReorderablePage>>(emptyList()) }
    var isLoadingThumbnails by remember { mutableStateOf(false) }
    var selectedVisualPages by remember { mutableStateOf<Set<Int>>(emptySet()) }

    // Sequential background-threaded thumbnail loading for Visual Split


    // File picker launcher - with PDF MIME type filter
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

            scope.launch {
                pageCount = pdfSplitter.getPageCount(context, uri)
                endPage = pageCount.toString()
            }
        }
    }

    // Save file launcher (for custom location - only for single output modes)
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { outputUri ->
            performSplit(
                context = context,
                scope = scope,
                pdfSplitter = pdfSplitter,
                file = selectedFile!!,
                selectedMode = selectedMode,
                startPage = startPage,
                endPage = endPage,
                specificPages = specificPages,
                selectedVisualPages = selectedVisualPages,
                pageCount = pageCount,
                outputUri = outputUri,
                onProgress = { progress = it },
                onProcessing = { isProcessing = it },
                onResult = { success, message, uris ->
                    resultSuccess = success
                    resultMessage = message
                    resultUris = uris
                    showResult = true
                }
            )
        }
    }

    // Function to split with default location
    fun splitWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f
            val originalFile = selectedFile!!

            // Handle ALL_PAGES mode separately to create multiple files
            if (selectedMode == SplitMode.ALL_PAGES) {
                val outputUris = mutableListOf<Uri>()
                var success = false
                var message = ""

                val result = withContext(Dispatchers.IO) {
                    try {
                        val splitResult = pdfSplitter.splitAllPages(
                            context = context,
                            inputUri = originalFile.uri,
                            outputCallback = { pageNumber, inputStream ->
                                // Save each page to a separate file
                                val fileName = "${originalFile.name.removeSuffix(".pdf")}_page_$pageNumber.pdf"
                                val outputFileResult = OutputFolderManager.createOutputStream(context, fileName)

                                if (outputFileResult != null) {
                                    inputStream.copyTo(outputFileResult.outputStream)
                                    outputFileResult.outputStream.close()
                                    outputUris.add(outputFileResult.outputFile.contentUri)
                                }
                                inputStream.close()
                            },
                            onProgress = { progress = it }
                        )

                        splitResult.fold(
                            onSuccess = { splitStats ->
                                success = true
                                message = context.getString(R.string.successfully_created_pdf_files, splitStats.totalFilesCreated)
                            },
                            onFailure = { error ->
                                success = false
                                message = error.message ?: context.getString(R.string.error_split_failed)
                            }
                        )
                    } catch (e: Exception) {
                        success = false
                        message = e.message ?: context.getString(R.string.error_split_failed)
                    }
                }

                resultSuccess = success
                resultMessage = message
                resultUris = outputUris

                // Record in history with multiple outputs
                if (success && outputUris.isNotEmpty()) {
                    HistoryManager.recordSuccess(
                        context = context,
                        operationType = OperationType.SPLIT,
                        inputFileName = originalFile.name,
                        outputFileUri = outputUris.firstOrNull(),
                        outputFileUris = outputUris,
                        outputFileName = "${originalFile.name.removeSuffix(".pdf")}_pages.pdf",
                        details = context.getString(R.string.split_into_individual_pages, outputUris.size)
                    )
                } else if (!success) {
                    HistoryManager.recordFailure(
                        context = context,
                        operationType = OperationType.SPLIT,
                        inputFileName = originalFile.name,
                        errorMessage = message
                    )
                }

                isProcessing = false
                if (success && outputUris.size > 1) {
                    showMultiOutputScreen = true
                } else {
                    showResult = true
                }
            } else {
                // Handle single output modes (EXTRACT_RANGE, SPECIFIC_PAGES)
                val result = withContext(Dispatchers.IO) {
                    try {
                        val fileName = FileManager.generateOutputFileName("split")
                        val outputResult = OutputFolderManager.createOutputStream(context, fileName)

                        if (outputResult != null) {
                            val file = selectedFile!!
                            val pages = when (selectedMode) {
                                SplitMode.EXTRACT_RANGE -> {
                                    val start = startPage.toIntOrNull() ?: 1
                                    val end = endPage.toIntOrNull() ?: pageCount
                                    (start..end).toList()
                                }
                                SplitMode.SPECIFIC_PAGES -> parsePageNumbers(specificPages, pageCount)
                                SplitMode.VISUAL_SELECT -> selectedVisualPages.toList().sorted()
                                SplitMode.ALL_PAGES -> (1..pageCount).toList() // Won't reach here
                            }

                            val splitResult = pdfSplitter.extractPages(
                                context = context,
                                inputUri = file.uri,
                                pageNumbers = pages,
                                outputStream = outputResult.outputStream,
                                onProgress = { progress = it }
                            )

                            outputResult.outputStream.close()

                            splitResult.fold(
                                onSuccess = { count ->
                                    Triple(true, context.getString(R.string.successfully_extracted_pages_saved_to, count, OutputFolderManager.getOutputFolderPath(context), outputResult.outputFile.fileName), listOf(outputResult.outputFile.contentUri))
                                },
                                onFailure = { error ->
                                    outputResult.outputFile.file.delete()
                                    Triple(false, error.message ?: context.getString(R.string.error_split_failed), emptyList())
                                }
                            )
                        } else {
                            Triple(false, context.getString(R.string.error_cannot_create_output), emptyList())
                        }
                    } catch (e: Exception) {
                        Triple(false, e.message ?: context.getString(R.string.error_split_failed), emptyList())
                    }
                }

                resultSuccess = result.first
                resultMessage = result.second
                resultUris = result.third

                // Record in history
                if (resultSuccess && result.third.isNotEmpty()) {
                    HistoryManager.recordSuccess(
                        context = context,
                        operationType = OperationType.SPLIT,
                        inputFileName = originalFile.name,
                        outputFileUri = result.third.firstOrNull(),
                        outputFileUris = result.third,
                        outputFileName = "split_${originalFile.name}",
                        details = context.getString(R.string.extracted_pages_from_pdf)
                    )
                } else if (!resultSuccess) {
                    HistoryManager.recordFailure(
                        context = context,
                        operationType = OperationType.SPLIT,
                        inputFileName = originalFile.name,
                        errorMessage = result.second
                    )
                }

                isProcessing = false
                showResult = true
            }
        }
    }

    Scaffold(
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.tool_split_pdf),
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
                        icon = Icons.Default.CallSplit,
                        title = stringResource(R.string.tool_split_pdf),
                        subtitle = stringResource(R.string.split_no_pdf_subtitle),
                        actionText = stringResource(R.string.action_open_pdf),
                        onAction = {
                            pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context)
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else if (selectedMode == SplitMode.VISUAL_SELECT) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Spacer(modifier = Modifier.height(8.dp))
                        SelectedFileHeader(
                            selectedFile = selectedFile!!,
                            pageCount = pageCount,
                            onRemove = { selectedFile = null }
                        )

                        // Compact mode switcher row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.visual_selection),
                                style = MaterialTheme.typography.titleSmallEmphasized,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            TextButton(
                                onClick = { selectedMode = SplitMode.EXTRACT_RANGE },
                                shapes = ButtonDefaults.shapes(),
                                contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.ExtraSmallContainerHeight)
                            ) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.ExtraSmallContainerHeight))
                                )
                                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.ExtraSmallContainerHeight)))
                                Text(
                                    stringResource(R.string.split_switch_mode),
                                    style = ButtonDefaults.textStyleFor(ButtonDefaults.ExtraSmallContainerHeight)
                                )
                            }
                        }

                        // Shortcuts Bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ShortcutChip(
                                text = stringResource(R.string.action_select_all),
                                onClick = { selectedVisualPages = (1..pageCount).toSet() },
                                modifier = Modifier.weight(1f)
                            )
                            ShortcutChip(
                                text = stringResource(R.string.even),
                                onClick = { selectedVisualPages = (1..pageCount).filter { it % 2 == 0 }.toSet() },
                                modifier = Modifier.weight(1f)
                            )
                            ShortcutChip(
                                text = stringResource(R.string.odd),
                                onClick = { selectedVisualPages = (1..pageCount).filter { it % 2 != 0 }.toSet() },
                                modifier = Modifier.weight(1f)
                            )
                            ShortcutChip(
                                text = stringResource(R.string.action_clear),
                                onClick = { selectedVisualPages = emptySet() },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Grid of page previews
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            PdfThumbnailGrid(
                                uri = selectedFile!!.uri,
                                pageCount = pageCount,
                                selectedPages = selectedVisualPages,
                                onPageSelected = { pageNum ->
                                    selectedVisualPages = if (selectedVisualPages.contains(pageNum)) {
                                        selectedVisualPages - pageNum
                                    } else {
                                        selectedVisualPages + pageNum
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        // Save location selector
                        SaveLocationToggle(
                            useCustomLocation = useCustomLocation,
                            onUseCustomLocationChange = { useCustomLocation = it }
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                    }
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
                            SelectedFileHeader(
                                selectedFile = selectedFile!!,
                                pageCount = pageCount,
                                onRemove = { selectedFile = null }
                            )
                        }

                        // Split mode selection
                        item {
                            Text(
                                text = stringResource(R.string.split_mode),
                                style = MaterialTheme.typography.titleSmallEmphasized,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        item {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
                            ) {
                                SplitMode.entries.forEachIndexed { index, mode ->
                                    SplitModeOption(
                                        mode = mode,
                                        isSelected = selectedMode == mode,
                                        index = index,
                                        count = SplitMode.entries.size,
                                        onClick = { selectedMode = mode }
                                    )
                                }
                            }
                        }

                        // Mode-specific options
                        item {
                            when (selectedMode) {
                                SplitMode.EXTRACT_RANGE -> {
                                    RangeInput(
                                        startPage = startPage,
                                        endPage = endPage,
                                        maxPages = pageCount,
                                        onStartChange = { startPage = it },
                                        onEndChange = { endPage = it }
                                    )
                                }
                                SplitMode.SPECIFIC_PAGES -> {
                                    SpecificPagesInput(
                                        value = specificPages,
                                        onChange = { specificPages = it },
                                        maxPages = pageCount
                                    )
                                }
                                SplitMode.ALL_PAGES -> {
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
                                                .padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Info,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Text(
                                                text = stringResource(R.string.this_will_create_separate_pdf, pageCount),
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                        }
                                    }
                                }
                                else -> {} // Should not be reached since VISUAL_SELECT is handled separately
                            }
                        }

                        // Save location option
                        item {
                            SaveLocationToggle(
                                useCustomLocation = useCustomLocation,
                                onUseCustomLocationChange = { useCustomLocation = it }
                            )
                        }
                    }
                }

                // Progress overlay
                if (isProcessing) {
                    val animatedProgress by animateFloatAsState(
                        targetValue = progress,
                        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                        label = "splitProgress"
                    )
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
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = stringResource(R.string.extracting_pages),
                                style = MaterialTheme.typography.titleMedium
                            )
                            LinearWavyProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "${(animatedProgress * 100).toInt()} %",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Bottom action area (only when a file is selected)
            if (selectedFile != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(16.dp)
                    ) {
                        val pageInfo = when (selectedMode) {
                            SplitMode.EXTRACT_RANGE -> {
                                val start = startPage.toIntOrNull() ?: 1
                                val end = endPage.toIntOrNull() ?: pageCount
                                "${(end - start + 1).coerceAtLeast(0)} pages"
                            }
                            SplitMode.SPECIFIC_PAGES -> {
                                "${parsePageNumbers(specificPages, pageCount).size} pages"
                            }
                            SplitMode.VISUAL_SELECT -> {
                                "${selectedVisualPages.size} pages"
                            }
                            SplitMode.ALL_PAGES -> "$pageCount files"
                        }

                        ExpressiveActionButton(
                            text = stringResource(R.string.split, pageInfo),
                            icon = Icons.Default.CallSplit,
                            enabled = isValidInput(selectedMode, startPage, endPage, specificPages, selectedVisualPages, pageCount),
                            isLoading = isProcessing,
                            onClick = {
                                if (useCustomLocation) {
                                    val fileName = FileManager.generateOutputFileName("split")
                                    savePdfLauncher.safeLaunch(fileName, context)
                                } else {
                                    splitWithDefaultLocation()
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    // Result dialog with View option (for single output)
    if (showResult) {
        ResultDialog(
            isSuccess = resultSuccess,
            title = if (resultSuccess) stringResource(R.string.split_complete) else stringResource(R.string.split_failed),
            message = resultMessage,
            onDismiss = {
                showResult = false
                resultUris = emptyList()
            },
            onAction = resultUris.firstOrNull()?.let { uri ->
                { scope.launch(Dispatchers.IO) { FileOpener.openPdf(context, uri) } }
            },
            actionText = stringResource(R.string.action_open_pdf)
        )
    }

    // Multi-output result screen (for ALL_PAGES mode)
    if (showMultiOutputScreen && resultUris.isNotEmpty()) {
        MultiOutputResultScreen(
            title = stringResource(R.string.split_all_pages_title),
            outputUris = resultUris,
            isImageOutput = false,
            onNavigateBack = {
                showMultiOutputScreen = false
                resultUris = emptyList()
                selectedFile = null
            }
        )
    }
}

private fun performSplit(
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    pdfSplitter: PdfSplitter,
    file: PdfFileInfo,
    selectedMode: SplitMode,
    startPage: String,
    endPage: String,
    specificPages: String,
    selectedVisualPages: Set<Int>,
    pageCount: Int,
    outputUri: Uri,
    onProgress: (Float) -> Unit,
    onProcessing: (Boolean) -> Unit,
    onResult: (Boolean, String, List<Uri>) -> Unit
) {
    scope.launch {
        onProcessing(true)
        onProgress(0f)

        val outputStream = context.contentResolver.openOutputStream(outputUri)
        if (outputStream != null) {
            val pages = when (selectedMode) {
                SplitMode.EXTRACT_RANGE -> {
                    val start = startPage.toIntOrNull() ?: 1
                    val end = endPage.toIntOrNull() ?: pageCount
                    (start..end).toList()
                }
                SplitMode.SPECIFIC_PAGES -> parsePageNumbers(specificPages, pageCount)
                SplitMode.VISUAL_SELECT -> selectedVisualPages.toList().sorted()
                SplitMode.ALL_PAGES -> (1..pageCount).toList()
            }

            val result = pdfSplitter.extractPages(
                context = context,
                inputUri = file.uri,
                pageNumbers = pages,
                outputStream = outputStream,
                onProgress = onProgress
            )

            outputStream.close()

            result.fold(
                onSuccess = { count ->
                    onResult(true, context.getString(R.string.successfully_extracted_pages, count), listOf(outputUri))
                },
                onFailure = { error ->
                    onResult(false, error.message ?: context.getString(R.string.error_split_failed), emptyList())
                }
            )
        } else {
            onResult(false, context.getString(R.string.error_cannot_create_output), emptyList())
        }

        onProcessing(false)
    }
}

@Composable
private fun SplitModeOption(
    mode: SplitMode,
    isSelected: Boolean,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    SegmentedListItem(
        selected = isSelected,
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        leadingContent = {
            RadioButton(selected = isSelected, onClick = null)
        },
        supportingContent = { Text(stringResource(mode.descRes)) }
    ) {
        Text(
            text = stringResource(mode.titleRes),
            style = MaterialTheme.typography.bodyLargeEmphasized
        )
    }
}

@Composable
private fun RangeInput(
    startPage: String,
    endPage: String,
    maxPages: Int,
    onStartChange: (String) -> Unit,
    onEndChange: (String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.page_range, maxPages),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = startPage,
                    onValueChange = onStartChange,
                    label = { Text(stringResource(R.string.split_from)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )

                Text(stringResource(R.string.range_to), style = MaterialTheme.typography.bodyMedium)

                OutlinedTextField(
                    value = endPage,
                    onValueChange = onEndChange,
                    label = { Text(stringResource(R.string.split_to)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
            }
        }
    }
}

@Composable
private fun SpecificPagesInput(
    value: String,
    onChange: (String) -> Unit,
    maxPages: Int
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                label = { Text(stringResource(R.string.split_page_numbers)) },
                placeholder = { Text(stringResource(R.string.split_placeholder)) },
                supportingText = { Text(stringResource(R.string.enter_page_numbers_or_ranges, maxPages)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
        }
    }
}

/**
 * Parse page numbers from input string.
 * Supports formats: "1, 3, 5-8, 10"
 */
private fun parsePageNumbers(input: String, maxPages: Int): List<Int> {
    if (input.isBlank()) return emptyList()

    val pages = mutableSetOf<Int>()

    input.split(",").forEach { part ->
        val trimmed = part.trim()
        if (trimmed.contains("-")) {
            val range = trimmed.split("-")
            if (range.size == 2) {
                val start = range[0].trim().toIntOrNull() ?: return@forEach
                val end = range[1].trim().toIntOrNull() ?: return@forEach
                if (start in 1..maxPages && end in 1..maxPages) {
                    pages.addAll(start..end)
                }
            }
        } else {
            val page = trimmed.toIntOrNull()
            if (page != null && page in 1..maxPages) {
                pages.add(page)
            }
        }
    }

    return pages.sorted()
}

private fun isValidInput(
    mode: SplitMode,
    startPage: String,
    endPage: String,
    specificPages: String,
    selectedVisualPages: Set<Int>,
    pageCount: Int
): Boolean {
    return when (mode) {
        SplitMode.EXTRACT_RANGE -> {
            val start = startPage.toIntOrNull() ?: return false
            val end = endPage.toIntOrNull() ?: return false
            start in 1..pageCount && end in 1..pageCount && start <= end
        }
        SplitMode.SPECIFIC_PAGES -> {
            parsePageNumbers(specificPages, pageCount).isNotEmpty()
        }
        SplitMode.VISUAL_SELECT -> {
            selectedVisualPages.isNotEmpty()
        }
        SplitMode.ALL_PAGES -> true
    }
}

@Composable
private fun SelectedFileHeader(
    selectedFile: PdfFileInfo,
    pageCount: Int,
    onRemove: () -> Unit
) {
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
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primary,
                        shape = MaterialShapes.Cookie6Sided.toShape()
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PictureAsPdf,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = selectedFile.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = stringResource(R.string.pages_count_size, pageCount, selectedFile.formattedSize),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                )
            }
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.action_remove),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

@Composable
private fun ShortcutChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val height = ButtonDefaults.ExtraSmallContainerHeight
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        contentPadding = ButtonDefaults.contentPaddingFor(height),
        modifier = modifier.heightIn(min = height)
    ) {
        Text(text = text, style = ButtonDefaults.textStyleFor(height))
    }
}

/**
 * Empty state in the same style as the Element Editor screen:
 * cookie-shaped badge, headline, description and a filled action button.
 */
@Composable
private fun ExpressiveEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionText: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(120.dp)
                .background(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialShapes.Cookie6Sided.toShape()
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }

        Spacer(modifier = Modifier.height(32.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.headlineMediumEmphasized,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = onAction,
            shapes = ButtonDefaults.shapes()
        ) {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize)
            )
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(actionText)
        }
    }
}

/**
 * Connected toggle buttons for choosing where the output is saved.
 */
@Composable
private fun SaveLocationToggle(
    useCustomLocation: Boolean,
    onUseCustomLocationChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
    ) {
        ToggleButton(
            checked = !useCustomLocation,
            onCheckedChange = { onUseCustomLocationChange(false) },
            modifier = Modifier.weight(1f),
            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
        ) {
            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(ToggleButtonDefaults.IconSize))
            Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
            Text(stringResource(R.string.app_folder))
        }
        ToggleButton(
            checked = useCustomLocation,
            onCheckedChange = { onUseCustomLocationChange(true) },
            modifier = Modifier.weight(1f),
            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
        ) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(ToggleButtonDefaults.IconSize))
            Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
            Text(stringResource(R.string.choose_location))
        }
    }
}

/**
 * Medium-sized expressive [Button] (shape-morphing on press) with optional loading state.
 */
@Composable
private fun ExpressiveActionButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false
) {
    val height = ButtonDefaults.MediumContainerHeight
    Button(
        onClick = onClick,
        enabled = enabled && !isLoading,
        shapes = ButtonDefaults.shapes(),
        contentPadding = ButtonDefaults.contentPaddingFor(height),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = height)
    ) {
        val iconSize = ButtonDefaults.iconSizeFor(height)
        if (isLoading) {
            LoadingIndicator(
                modifier = Modifier.size(iconSize),
                color = LocalContentColor.current
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(iconSize)
            )
        }
        Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
        Text(text = text, style = ButtonDefaults.textStyleFor(height))
    }
}