// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens
import sk.pdf.app.util.safeLaunch

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.HistoryManager
import sk.pdf.app.data.OperationType
import sk.pdf.app.data.PdfFileInfo
import sk.pdf.app.domain.operations.PdfOrganizer
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import sk.pdf.app.R

/**
 * Data class representing a page that can be reordered.
 */
data class ReorderablePage(
    val originalIndex: Int,  // 1-based original page number
    val thumbnail: Bitmap?
)

/**
 * Screen for reordering PDF pages with visual previews.
 * Built with Material 3 Expressive (requires material3 1.4.0+ / 1.5.0-alpha).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ReorderScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val organizer = remember { PdfOrganizer() }

    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(sk.pdf.app.util.PendingToolInput.takeFileInfo(context)) }
    var pages by remember { mutableStateOf<List<ReorderablePage>>(emptyList()) }
    var isLoadingThumbnails by remember { mutableStateOf(false) }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var useCustomLocation by remember { mutableStateOf(false) }
    var selectedPageIndex by remember { mutableStateOf<Int?>(null) }

    // Check if order has changed
    val hasOrderChanged = remember(pages) {
        pages.mapIndexed { index, page -> page.originalIndex != index + 1 }.any { it }
    }

    // File picker launcher
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            selectedFile = FileManager.getFileInfo(context, uri)
            pages = emptyList()
            selectedPageIndex = null

            // Load page thumbnails
            scope.launch {
                isLoadingThumbnails = true
                val pageCount = organizer.getPageCount(context, uri)

                // Create placeholder pages first
                pages = (1..pageCount).map { ReorderablePage(it, null) }

                // Load thumbnails in background
                withContext(Dispatchers.IO) {
                    try {
                        organizer.getPageThumbnails(
                            context = context,
                            uri = uri,
                            width = 150,
                            height = 200
                        ) { pageNum, bitmap ->
                            // Update the specific page with its thumbnail
                            pages = pages.map { page ->
                                if (page.originalIndex == pageNum) {
                                    page.copy(thumbnail = bitmap)
                                } else {
                                    page
                                }
                            }
                        }
                    } catch (e: Exception) {
                        // Continue without thumbnails
                    }
                }
                isLoadingThumbnails = false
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
                    val newOrder = pages.map { it.originalIndex }

                    val result = organizer.reorderPages(
                        context = context,
                        inputUri = file.uri,
                        outputStream = outputStream,
                        newOrder = newOrder,
                        onProgress = { progress = it }
                    )

                    result.fold(
                        onSuccess = { organizeResult ->
                            resultSuccess = true
                            resultUri = saveUri
                            resultMessage = context.getString(R.string.successfully_reordered_pages, organizeResult.resultPageCount)

                            HistoryManager.recordSuccess(
                                context = context,
                                operationType = OperationType.REORDER,
                                inputFileName = file.name,
                                outputFileUri = saveUri,
                                outputFileName = "reordered_${file.name}",
                                details = context.getString(R.string.reordered_pages, organizeResult.resultPageCount)
                            )

                            selectedFile = null
                            pages = emptyList()
                        },
                        onFailure = { error ->
                            resultSuccess = false
                            resultMessage = error.message ?: context.getString(R.string.reorder_failed_2)

                            HistoryManager.recordFailure(
                                context = context,
                                operationType = OperationType.REORDER,
                                inputFileName = file.name,
                                errorMessage = error.message
                            )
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

    // Function to reorder with default location
    fun reorderWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f
            val file = selectedFile!!

            val result = withContext(Dispatchers.IO) {
                try {
                    val baseName = file.name.removeSuffix(".pdf")
                    val fileName = "${baseName}_reordered.pdf"
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)

                    if (outputResult != null) {
                        val newOrder = pages.map { it.originalIndex }

                        val organizeResult = organizer.reorderPages(
                            context = context,
                            inputUri = file.uri,
                            outputStream = outputResult.outputStream,
                            newOrder = newOrder,
                            onProgress = { progress = it }
                        )

                        outputResult.outputStream.close()

                        organizeResult.fold(
                            onSuccess = { oResult ->
                                Triple(
                                    true,
                                    context.getString(R.string.successfully_reordered_pages_saved_to, oResult.resultPageCount, OutputFolderManager.getOutputFolderPath(context), outputResult.outputFile.fileName),
                                    outputResult.outputFile.contentUri
                                )
                            },
                            onFailure = { error ->
                                outputResult.outputFile.file.delete()
                                Triple(false, error.message ?: context.getString(R.string.reorder_failed_2), null)
                            }
                        )
                    } else {
                        Triple(false, context.getString(R.string.error_cannot_create_output), null)
                    }
                } catch (e: Exception) {
                    Triple(false, e.message ?: context.getString(R.string.reorder_failed_2), null)
                }
            }

            resultSuccess = result.first
            resultMessage = result.second
            resultUri = result.third

            if (resultSuccess && result.third != null) {
                HistoryManager.recordSuccess(
                    context = context,
                    operationType = OperationType.REORDER,
                    inputFileName = file.name,
                    outputFileUri = result.third,
                    outputFileName = "reordered_${file.name}",
                    details = context.getString(R.string.reordered_pages, pages.size)
                )
                selectedFile = null
                pages = emptyList()
            } else if (!resultSuccess) {
                HistoryManager.recordFailure(
                    context = context,
                    operationType = OperationType.REORDER,
                    inputFileName = file.name,
                    errorMessage = result.second
                )
            }

            isProcessing = false
            showResult = true
        }
    }

    // Move page functions
    fun movePageUp(index: Int) {
        if (index > 0) {
            val mutableList = pages.toMutableList()
            val temp = mutableList[index]
            mutableList[index] = mutableList[index - 1]
            mutableList[index - 1] = temp
            pages = mutableList
            selectedPageIndex = index - 1
        }
    }

    fun movePageDown(index: Int) {
        if (index < pages.size - 1) {
            val mutableList = pages.toMutableList()
            val temp = mutableList[index]
            mutableList[index] = mutableList[index + 1]
            mutableList[index + 1] = temp
            pages = mutableList
            selectedPageIndex = index + 1
        }
    }

    fun moveToFirst(index: Int) {
        if (index > 0) {
            val mutableList = pages.toMutableList()
            val page = mutableList.removeAt(index)
            mutableList.add(0, page)
            pages = mutableList
            selectedPageIndex = 0
        }
    }

    fun moveToLast(index: Int) {
        if (index < pages.size - 1) {
            val mutableList = pages.toMutableList()
            val page = mutableList.removeAt(index)
            mutableList.add(page)
            pages = mutableList
            selectedPageIndex = pages.size - 1
        }
    }

    fun resetOrder() {
        pages = pages.sortedBy { it.originalIndex }
        selectedPageIndex = null
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tool_reorder_pages)) },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        shapes = IconButtonDefaults.shapes()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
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
                    PdfPickerEmptyState(
                        icon = Icons.Default.SwapVert,
                        title = stringResource(R.string.tool_reorder_pages),
                        subtitle = stringResource(R.string.open_a_pdf_to_rearrange),
                        buttonText = stringResource(R.string.action_open_pdf),
                        onClick = {
                            pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context)
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else if (isLoadingThumbnails && pages.all { it.thumbnail == null }) {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        LoadingIndicator(modifier = Modifier.size(64.dp))
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            stringResource(R.string.loading_page_previews),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                    ) {
                        Spacer(modifier = Modifier.height(8.dp))

                        // Selected file info
                        FileItemCard(
                            fileName = selectedFile!!.name,
                            fileSize = "${pages.size} pages • ${selectedFile!!.formattedSize}",
                            onRemove = {
                                selectedFile = null
                                pages = emptyList()
                                selectedPageIndex = null
                            }
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        // Instructions and reset
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.tap_a_page_to_select),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (hasOrderChanged) {
                                    Text(
                                        text = stringResource(R.string.pages_have_been_reordered),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            if (hasOrderChanged) {
                                Spacer(modifier = Modifier.width(12.dp))
                                FilledTonalButton(
                                    onClick = { resetOrder() },
                                    shapes = ButtonDefaults.shapes(),
                                    modifier = Modifier.heightIn(ButtonDefaults.ExtraSmallContainerHeight),
                                    contentPadding = ButtonDefaults.contentPaddingFor(
                                        ButtonDefaults.ExtraSmallContainerHeight
                                    )
                                ) {
                                    Icon(
                                        Icons.Default.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(
                                            ButtonDefaults.iconSizeFor(ButtonDefaults.ExtraSmallContainerHeight)
                                        )
                                    )
                                    Spacer(
                                        Modifier.size(
                                            ButtonDefaults.iconSpacingFor(ButtonDefaults.ExtraSmallContainerHeight)
                                        )
                                    )
                                    Text(
                                        stringResource(R.string.action_reset),
                                        style = ButtonDefaults.textStyleFor(ButtonDefaults.ExtraSmallContainerHeight)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Page grid with thumbnails
                        PdfThumbnailGrid(
                            uri = selectedFile!!.uri,
                            pageCount = pages.size,
                            displayPages = pages.map { it.originalIndex },
                            selectedPages = selectedPageIndex?.let { setOf(it) } ?: emptySet(),
                            onPageSelected = { index ->
                                selectedPageIndex = if (selectedPageIndex == index) null else index
                            },
                            multiSelect = false,
                            topLeftBadge = { pageNum, index ->
                                val hasChanged = pageNum != index + 1
                                Box(
                                    modifier = Modifier
                                        .padding(6.dp)
                                        .background(
                                            if (hasChanged) MaterialTheme.colorScheme.tertiaryContainer
                                            else Color.Black.copy(alpha = 0.6f),
                                            CircleShape
                                        )
                                        .padding(horizontal = 10.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = if (hasChanged) "${index + 1} (was $pageNum)" else "${index + 1}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (hasChanged) MaterialTheme.colorScheme.onTertiaryContainer else Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Floating toolbar with reorder controls
                ReorderToolbar(
                    visible = selectedFile != null && selectedPageIndex != null && !isProcessing,
                    selectedIndex = selectedPageIndex,
                    pageCount = pages.size,
                    onFirst = { moveToFirst(it) },
                    onPrevious = { movePageUp(it) },
                    onNext = { movePageDown(it) },
                    onLast = { moveToLast(it) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 16.dp)
                )

                // Progress overlay
                if (isProcessing) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                            .pointerInput(Unit) {} // block touches while processing
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp)
                                .align(Alignment.Center),
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 6.dp
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                ContainedLoadingIndicator(modifier = Modifier.size(64.dp))
                                Spacer(modifier = Modifier.height(20.dp))
                                Text(
                                    text = stringResource(R.string.reordering_pages),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                LinearWavyProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }

            // Bottom action area (only once a file is open)
            if (selectedFile != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(16.dp)
                    ) {
                        // Save location option
                        SaveLocationToggle(
                            useCustomLocation = useCustomLocation,
                            onUseCustomLocationChange = { useCustomLocation = it }
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        ExpressiveActionButton(
                            text = stringResource(R.string.save_reordered_pdf),
                            icon = Icons.Default.Save,
                            onClick = {
                                if (useCustomLocation) {
                                    val baseName = selectedFile!!.name.removeSuffix(".pdf")
                                    saveFileLauncher.safeLaunch("${baseName}_reordered.pdf", context)
                                } else {
                                    reorderWithDefaultLocation()
                                }
                            },
                            enabled = hasOrderChanged && !isProcessing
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
            title = if (resultSuccess) stringResource(R.string.reorder_complete) else stringResource(R.string.reorder_failed),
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

/**
 * Full-width Material 3 Expressive button (medium size, morphing shape on press).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpressiveActionButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shapes = ButtonDefaults.shapes(),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(ButtonDefaults.MediumContainerHeight),
        contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight)
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.MediumContainerHeight))
        )
        Spacer(Modifier.size(ButtonDefaults.iconSpacingFor(ButtonDefaults.MediumContainerHeight)))
        Text(
            text = text,
            style = ButtonDefaults.textStyleFor(ButtonDefaults.MediumContainerHeight)
        )
    }
}

/**
 * Floating toolbar with reorder controls. Kept as a separate function so that
 * AnimatedVisibility is not resolved against the outer ColumnScope receiver.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReorderToolbar(
    visible: Boolean,
    selectedIndex: Int?,
    pageCount: Int,
    onFirst: (Int) -> Unit,
    onPrevious: (Int) -> Unit,
    onNext: (Int) -> Unit,
    onLast: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    // Remember the last valid index so the exit animation keeps its enabled states
    var lastIndex by remember { mutableStateOf(0) }
    if (selectedIndex != null) lastIndex = selectedIndex
    val index = lastIndex

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
        ) { it } + fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
        exit = slideOutVertically(
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
        ) { it } + fadeOut(MaterialTheme.motionScheme.defaultEffectsSpec())
    ) {
        HorizontalFloatingToolbar(
            expanded = true,
            colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors()
        ) {
            IconButton(
                onClick = { onFirst(index) },
                enabled = index > 0,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(Icons.Default.KeyboardDoubleArrowLeft, stringResource(R.string.action_move_first))
            }
            IconButton(
                onClick = { onPrevious(index) },
                enabled = index > 0,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(Icons.Default.KeyboardArrowLeft, stringResource(R.string.action_previous))
            }
            IconButton(
                onClick = { onNext(index) },
                enabled = index < pageCount - 1,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(Icons.Default.KeyboardArrowRight, stringResource(R.string.action_next))
            }
            IconButton(
                onClick = { onLast(index) },
                enabled = index < pageCount - 1,
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(Icons.Default.KeyboardDoubleArrowRight, stringResource(R.string.action_move_last))
            }
        }
    }
}

/**
 * Empty state with a Material 3 Expressive cookie-shaped icon badge and a centered open button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PdfPickerEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    buttonText: String,
    onClick: () -> Unit,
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
                .size(96.dp)
                .background(
                    MaterialTheme.colorScheme.secondaryContainer,
                    MaterialShapes.Cookie6Sided.toShape()
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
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
            onClick = onClick,
            shapes = ButtonDefaults.shapes()
        ) {
            Icon(
                Icons.Outlined.FolderOpen,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize)
            )
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(buttonText)
        }
    }
}