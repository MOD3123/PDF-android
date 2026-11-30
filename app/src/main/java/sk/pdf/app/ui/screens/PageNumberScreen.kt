// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import sk.pdf.app.elementeditor.FontCatalog
import sk.pdf.app.elementeditor.FontLibrary
import sk.pdf.app.elementeditor.ui.FontPickerSheet
import sk.pdf.app.elementeditor.ui.rememberEntryFontFamily
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material3.MaterialTheme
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
import sk.pdf.app.domain.operations.PageNumberFormat
import sk.pdf.app.domain.operations.PageNumberOptions
import sk.pdf.app.domain.operations.PageNumberPosition
import sk.pdf.app.domain.operations.PdfPageNumberer
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import sk.pdf.app.util.safeLaunch

/**
 * Screen for adding page numbers to PDFs (Material 3 Expressive).
 * Requires androidx.compose.material3 1.4.0+.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PageNumberScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pageNumberer = remember { PdfPageNumberer() }

    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(sk.pdf.app.util.PendingToolInput.takeFileInfo(context)) }
    var position by remember { mutableStateOf(PageNumberPosition.BOTTOM_RIGHT) }
    var format by remember { mutableStateOf(PageNumberFormat.WITH_TOTAL) }
    var fontSize by remember { mutableStateOf(10f) }
    var startPage by remember { mutableStateOf(1) }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var useCustomLocation by remember { mutableStateOf(false) }
    var fontKey by remember { mutableStateOf("LiberationSans") }
    var showFontPicker by remember { mutableStateOf(false) }
    var libraryTick by remember { mutableStateOf(0) }
    val fontCatalog = remember { FontCatalog(context.applicationContext) }

    // File picker launcher
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            selectedFile = FileManager.getFileInfo(context, uri)
        }
    }

    // Save file launcher (for custom location)
    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { saveUri ->
            resultUri = saveUri
            val file = selectedFile ?: return@let

            scope.launch {
                isProcessing = true
                progress = 0f

                val options = PageNumberOptions(
                    position = position,
                    format = format,
                    fontSize = fontSize,
                    startPage = startPage,
                    fontKey = fontKey
                )

                context.contentResolver.openOutputStream(saveUri)?.use { outputStream ->
                    val result = pageNumberer.addPageNumbers(
                        context = context,
                        inputUri = file.uri,
                        outputStream = outputStream,
                        options = options,
                        onProgress = { progress = it }
                    )

                    result.fold(
                        onSuccess = { count ->
                            resultSuccess = true
                            resultMessage = context.getString(R.string.successfully_added_page_numbers_to, count)
                            selectedFile = null
                        },
                        onFailure = { error ->
                            resultSuccess = false
                            resultMessage = error.message ?: context.getString(R.string.failed_to_add_page_numbers)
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

    // Function to add page numbers with default location
    fun addNumbersWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f

            val result = withContext(Dispatchers.IO) {
                try {
                    val file = selectedFile!!
                    val baseName = file.name.removeSuffix(".pdf")
                    val fileName = "${baseName}_numbered.pdf"
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)

                    if (outputResult != null) {
                        val options = PageNumberOptions(
                            position = position,
                            format = format,
                            fontSize = fontSize,
                            startPage = startPage,
                    fontKey = fontKey
                        )

                        val pageResult = pageNumberer.addPageNumbers(
                            context = context,
                            inputUri = file.uri,
                            outputStream = outputResult.outputStream,
                            options = options,
                            onProgress = { progress = it }
                        )

                        outputResult.outputStream.close()

                        pageResult.fold(
                            onSuccess = { count ->
                                Triple(true, context.getString(R.string.successfully_added_page_numbers_to_2, count, OutputFolderManager.getOutputFolderPath(context), outputResult.outputFile.fileName), outputResult.outputFile.contentUri)
                            },
                            onFailure = { error ->
                                outputResult.outputFile.file.delete()
                                Triple(false, error.message ?: context.getString(R.string.failed_to_add_page_numbers), null)
                            }
                        )
                    } else {
                        Triple(false, context.getString(R.string.error_cannot_create_output), null)
                    }
                } catch (e: Exception) {
                    Triple(false, e.message ?: context.getString(R.string.failed_to_add_page_numbers), null)
                }
            }

            resultSuccess = result.first
            resultMessage = result.second
            resultUri = result.third
            if (resultSuccess) {
                selectedFile = null
            }
            isProcessing = false
            showResult = true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.pagenum_title),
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
                        icon = Icons.Default.FormatListNumbered,
                        title = stringResource(R.string.metadata_no_pdf_selected),
                        subtitle = stringResource(R.string.pagenum_no_pdf_subtitle),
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
                                onRemove = { selectedFile = null }
                            )
                        }

                        // Position selection
                        item {
                            Text(
                                text = stringResource(R.string.ribbon_page_position),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        item {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ConnectedChoiceRow(
                                    options = PageNumberPosition.entries.take(3),
                                    selected = position,
                                    onSelect = { position = it }
                                )
                                ConnectedChoiceRow(
                                    options = PageNumberPosition.entries.drop(3),
                                    selected = position,
                                    onSelect = { position = it }
                                )
                            }
                        }

                        // Live preview of the number on a miniature page
                        item {
                            PageNumberPreview(
                                text = pageNumberer.formatPageNumber(startPage, 5, format),
                                position = position,
                                fontSize = fontSize,
                                fontKey = fontKey
                            )
                        }

                        // Font selection
                        item {
                            val entry = remember(fontKey, libraryTick) { FontLibrary.find(context, fontKey) }
                            val family = rememberEntryFontFamily(entry)
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.extraLarge)
                                    .clickable { showFontPicker = true },
                                shape = MaterialTheme.shapes.extraLarge,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.pagenum_font),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.weight(1f, fill = false)
                                    ) {
                                        Text(
                                            text = entry?.label ?: "Helvetica",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontFamily = family,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(
                                            Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }

                        // Format selection
                        item {
                            Text(
                                text = stringResource(R.string.label_format),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        item {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                PageNumberFormat.entries.forEach { fmt ->
                                    val example = when (fmt) {
                                        PageNumberFormat.SIMPLE -> "1, 2, 3..."
                                        PageNumberFormat.WITH_TOTAL -> "1 of 5, 2 of 5..."
                                        PageNumberFormat.PREFIXED -> stringResource(R.string.page_page)
                                        PageNumberFormat.PREFIXED_WITH_TOTAL -> stringResource(R.string.page_of)
                                    }

                                    ToggleButton(
                                        checked = format == fmt,
                                        onCheckedChange = { format = fmt },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (format == fmt) {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(ToggleButtonDefaults.IconSize)
                                            )
                                            Spacer(Modifier.size(ToggleButtonDefaults.IconSpacing))
                                        }
                                        Text(example)
                                    }
                                }
                            }
                        }

                        // Font size slider
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                )
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(R.string.font_size),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = stringResource(R.string.font_size_pt, fontSize.toInt()),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    Slider(
                                        value = fontSize,
                                        onValueChange = { fontSize = it },
                                        valueRange = 8f..24f,
                                        steps = 7
                                    )
                                }
                            }
                        }

                        // Start page
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.start_numbering_from_page),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f)
                                    )

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        FilledTonalIconButton(
                                            onClick = { if (startPage > 1) startPage-- }
                                        ) {
                                            Icon(Icons.Default.Remove, stringResource(R.string.decrease))
                                        }
                                        Text(
                                            text = "$startPage",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        FilledTonalIconButton(
                                            onClick = { startPage++ }
                                        ) {
                                            Icon(Icons.Default.Add, stringResource(R.string.increase))
                                        }
                                    }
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
                                message = stringResource(R.string.adding_page_numbers)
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
                    // Save location option
                    SaveLocationToggle(
                        useCustomLocation = useCustomLocation,
                        onUseCustomLocationChange = { useCustomLocation = it }
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    ExpressiveActionButton(
                        text = stringResource(R.string.add_page_numbers),
                        onClick = {
                            if (useCustomLocation) {
                                val baseName = selectedFile!!.name.removeSuffix(".pdf")
                                saveFileLauncher.safeLaunch("${baseName}_numbered.pdf", context)
                            } else {
                                addNumbersWithDefaultLocation()
                            }
                        },
                        isLoading = isProcessing,
                        icon = Icons.Default.FormatListNumbered
                    )
                
                }
            }
            }
        }
    }

    if (showFontPicker) {
        FontPickerSheet(
            selectedKey = fontKey,
            libraryTick = libraryTick,
            onSelect = { entry ->
                showFontPicker = false
                FontLibrary.pushRecent(context, entry.key)
                fontKey = entry.key
            },
            onImport = { uri ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { fontCatalog.importFont(uri) }
                    if (ok) libraryTick++
                }
            },
            onDismiss = { showFontPicker = false }
        )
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

/** Single-choice connected button group for position options. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectedChoiceRow(
    options: List<PageNumberPosition>,
    selected: PageNumberPosition,
    onSelect: (PageNumberPosition) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
    ) {
        options.forEachIndexed { index, pos ->
            val shapes = when (index) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            ToggleButton(
                checked = selected == pos,
                onCheckedChange = { onSelect(pos) },
                modifier = Modifier.weight(1f),
                shapes = shapes,
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text(
                    text = pos.name.replace("_", " ").lowercase()
                        .replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Miniature A4 page showing where and how big the page number will be.
 * Scale is taken from the real PDF geometry (A4 = 595 pt wide, margins 50/30 pt as in
 * PageNumberOptions), so the font size slider visibly changes the result.
 */
@Composable
private fun PageNumberPreview(
    text: String,
    position: PageNumberPosition,
    fontSize: Float,
    fontKey: String
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val entry = remember(fontKey) { FontLibrary.find(context, fontKey) }
    val family: FontFamily? = rememberEntryFontFamily(entry)
    val defaults = remember { PageNumberOptions() }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.pagenum_preview),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.align(Alignment.Start)
            )
            Spacer(Modifier.height(12.dp))
            BoxWithConstraints(
                modifier = Modifier
                    .height(220.dp)
                    .aspectRatio(595f / 842f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White)
            ) {
                val scale = maxWidth.value / 595f   // dp per PDF point
                val mx = (defaults.marginX * scale).dp
                val my = (defaults.marginY * scale).dp
                val textSizeSp = with(density) { (fontSize * scale).dp.toSp() }

                // Faint "text lines" so the page reads as a page
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = mx, vertical = my * 2.2f),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    repeat(14) { i ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(if (i % 5 == 4) 0.55f else 1f)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color(0xFFE3E3E8))
                        )
                    }
                }

                val align = when (position) {
                    PageNumberPosition.BOTTOM_LEFT -> Alignment.BottomStart
                    PageNumberPosition.BOTTOM_CENTER -> Alignment.BottomCenter
                    PageNumberPosition.BOTTOM_RIGHT -> Alignment.BottomEnd
                    PageNumberPosition.TOP_LEFT -> Alignment.TopStart
                    PageNumberPosition.TOP_CENTER -> Alignment.TopCenter
                    PageNumberPosition.TOP_RIGHT -> Alignment.TopEnd
                }
                val top = position.name.startsWith("TOP")
                Text(
                    text = text,
                    color = Color.Black,
                    fontFamily = family,
                    fontSize = textSizeSp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .align(align)
                        .padding(
                            start = if (position.name.endsWith("LEFT")) mx else 0.dp,
                            end = if (position.name.endsWith("RIGHT")) mx else 0.dp,
                            top = if (top) (my - (fontSize * scale).dp).coerceAtLeast(0.dp) else 0.dp,
                            bottom = if (!top) (my - (fontSize * scale * 0.2f).dp).coerceAtLeast(0.dp) else 0.dp
                        )
                )
            }
        }
    }
}
