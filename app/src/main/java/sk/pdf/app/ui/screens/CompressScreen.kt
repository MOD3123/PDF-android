// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens
import sk.pdf.app.util.safeLaunch

import androidx.compose.ui.res.stringResource
import sk.pdf.app.R

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.HistoryManager
import sk.pdf.app.data.SafUriManager
import sk.pdf.app.data.OperationType
import sk.pdf.app.data.PdfFileInfo
import sk.pdf.app.domain.operations.CompressionLevel
import sk.pdf.app.domain.operations.CompressionMode
import sk.pdf.app.domain.operations.PdfCompressor
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screen for compressing PDF files.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CompressScreen(
    onNavigateBack: () -> Unit,
    initialUri: Uri? = null,
    initialName: String? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pdfCompressor = remember { PdfCompressor() }
    
    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(null) }
    // "Normal" is the user-facing name for our automatic hybrid strategy.
    var compressionMode by remember { mutableStateOf(CompressionMode.HYBRID) }
    var compressionSliderValue by remember { mutableStateOf(50f) }
    var targetSizeText by remember { mutableStateOf("") }
    
    // Derive CompressionLevel from slider position
    val compressionLevel = when {
        compressionSliderValue < 25f -> CompressionLevel.LOW
        compressionSliderValue < 50f -> CompressionLevel.MEDIUM
        compressionSliderValue < 75f -> CompressionLevel.HIGH
        else -> CompressionLevel.MAXIMUM
    }
    
    // Parse target size input to bytes (null when invalid/empty)
    val targetSizeBytes: Long? = targetSizeText.toDoubleOrNull()?.let { value ->
        (value * 1024L).toLong().takeIf { it > 0 }
    }
    val targetInputValid = compressionMode != CompressionMode.TARGET_SIZE || targetSizeBytes != null

    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var useCustomLocation by remember { mutableStateOf(false) }
    
    // Auto-load initial file if provided
    LaunchedEffect(initialUri) {
        if (initialUri != null && selectedFile == null) {
            selectedFile = FileManager.getFileInfo(context, initialUri)
        }
    }
    
    // File picker launcher
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let {
            selectedFile = FileManager.getFileInfo(context, uri)
        }
    }
    
    // Save file launcher (for custom location)
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { outputUri ->
            selectedFile?.let { file ->
                scope.launch {
                    isProcessing = true
                    progress = 0f
                    
                    val outputStream = context.contentResolver.openOutputStream(outputUri)
                    if (outputStream != null) {
                        val resolvedTargetBytes = if (compressionMode == CompressionMode.TARGET_SIZE) {
                            targetSizeBytes
                        } else null
                        
                        val result = if (resolvedTargetBytes != null) {
                            pdfCompressor.compressPdfToTargetSize(
                                context = context,
                                inputUri = file.uri,
                                outputStream = outputStream,
                                targetBytes = resolvedTargetBytes,
                                onProgress = { progress = it }
                            ).mapCatching { it.base }
                        } else {
                            pdfCompressor.compressPdf(
                                context = context,
                                inputUri = file.uri,
                                outputStream = outputStream,
                                level = compressionLevel,
                                qualityPercent = compressionSliderValue.toInt(),
                                onProgress = { progress = it }
                            )
                        }
                        
                        outputStream.close()
                        
                        // Get compressed file size
                        val compressedInfo = FileManager.getFileInfo(context, outputUri)
                        
                        result.fold(
                            onSuccess = { compressionResult ->
                                val actualCompressedSize = compressedInfo?.size ?: compressionResult.compressedSize
                                val originalBytes = file.size
                                val savedBytes = originalBytes - actualCompressedSize
                                val savedPercent = if (originalBytes > 0) {
                                    (savedBytes.toFloat() / originalBytes * 100).toInt()
                                } else 0
                                
                                // IMPORTANT: Copy the file to cache for "Open PDF" functionality
                                // CreateDocument URIs lose read permission after the operation
                                val cachedUri = copyToViewerCache(context, outputUri)
                                
                                if (resolvedTargetBytes != null) {
                                    val missedTarget = actualCompressedSize > resolvedTargetBytes
                                    resultSuccess = true
                                    resultUri = cachedUri ?: outputUri
                                    resultMessage = buildString {
                                        if (missedTarget) {
                                            append(context.getString(R.string.target_could_not_be_reached))
                                            append(context.getString(R.string.requested_size, FileManager.formatFileSize(resolvedTargetBytes)))
                                            append(context.getString(R.string.achieved_size, compressedInfo?.formattedSize ?: "Unknown"))
                                            append(context.getString(R.string.the_best_achievable_output_has))
                                        } else {
                                            append(context.getString(R.string.compression_successful))
                                            append(context.getString(R.string.requested_size, FileManager.formatFileSize(resolvedTargetBytes)))
                                            append(context.getString(R.string.achieved_size_2, compressedInfo?.formattedSize ?: "Unknown"))
                                            if (savedBytes > 0) {
                                                append("\nSaved: ${FileManager.formatFileSize(savedBytes)} ($savedPercent%)")
                                            }
                                        }
                                    }
                                } else if (savedBytes > 0) {
                                    resultSuccess = true
                                    resultUri = cachedUri ?: outputUri
                                    resultMessage = buildString {
                                        append(context.getString(R.string.compression_successful))
                                        append(context.getString(R.string.before, file.formattedSize))
                                        append(context.getString(R.string.after, compressedInfo?.formattedSize ?: "Unknown"))
                                        append(context.getString(R.string.saved, FileManager.formatFileSize(savedBytes), savedPercent))
                                    }
                                } else {
                                    resultSuccess = true
                                    resultUri = cachedUri ?: outputUri
                                    resultMessage = buildString {
                                        append(context.getString(R.string.compressed_pdf_saved))
                                        append(context.getString(R.string.before, file.formattedSize))
                                        append(context.getString(R.string.after_2, compressedInfo?.formattedSize ?: "Unknown"))
                                        append(context.getString(R.string.note_no_size_reduction_achieved))
                                    }
                                }
                                selectedFile = null
                            },
                            onFailure = { error ->
                                resultSuccess = false
                                resultMessage = error.message ?: context.getString(R.string.error_compress_failed)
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
    }
    
    // Function to compress with default location
    fun compressWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f
            val originalFile = selectedFile!!
            val isTargetMode = compressionMode == CompressionMode.TARGET_SIZE
            val resolvedTargetBytes = if (isTargetMode) targetSizeBytes else null
            
            val result = withContext(Dispatchers.IO) {
                try {
                    val fileName = FileManager.generateOutputFileName("compressed")
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)
                    
                    if (outputResult != null) {
                        val compressResult = if (resolvedTargetBytes != null) {
                            pdfCompressor.compressPdfToTargetSize(
                                context = context,
                                inputUri = originalFile.uri,
                                outputStream = outputResult.outputStream,
                                targetBytes = resolvedTargetBytes,
                                onProgress = { progress = it }
                            ).mapCatching { it.base }
                        } else {
                            pdfCompressor.compressPdf(
                                context = context,
                                inputUri = originalFile.uri,
                                outputStream = outputResult.outputStream,
                                level = compressionLevel,
                                qualityPercent = compressionSliderValue.toInt(),
                                onProgress = { progress = it }
                            )
                        }
                        
                        outputResult.outputStream.close()
                        
                        compressResult.fold(
                            onSuccess = { cResult ->
                                val compressedSize = FileManager.getFileInfo(context, outputResult.outputFile.contentUri)?.size ?: outputResult.outputFile.file.length()
                                val originalBytes = originalFile.size
                                val savedBytes = originalBytes - compressedSize
                                val savedPercent = if (originalBytes > 0) {
                                    (savedBytes.toFloat() / originalBytes * 100).toInt()
                                } else 0
                                
                                val message = buildString {
                                    if (resolvedTargetBytes != null && compressedSize > resolvedTargetBytes) {
                                        append(context.getString(R.string.target_could_not_be_reached))
                                        append(context.getString(R.string.requested_size, FileManager.formatFileSize(resolvedTargetBytes)))
                                        append(context.getString(R.string.achieved_size, FileManager.formatFileSize(compressedSize)))
                                        append(context.getString(R.string.the_best_achievable_output_has_2))
                                    } else if (resolvedTargetBytes != null) {
                                        append(context.getString(R.string.compression_successful))
                                        append(context.getString(R.string.requested_size, FileManager.formatFileSize(resolvedTargetBytes)))
                                        append(context.getString(R.string.achieved_size_2, FileManager.formatFileSize(compressedSize)))
                                        if (savedBytes > 0) {
                                            append(context.getString(R.string.saved_2, FileManager.formatFileSize(savedBytes), savedPercent))
                                        }
                                        append("\n")
                                    } else if (savedBytes > 0) {
                                        append(context.getString(R.string.compression_successful))
                                        append(context.getString(R.string.before, originalFile.formattedSize))
                                        append(context.getString(R.string.after, FileManager.formatFileSize(compressedSize)))
                                        append(context.getString(R.string.saved_3, FileManager.formatFileSize(savedBytes), savedPercent))
                                    } else {
                                        append(context.getString(R.string.compressed_pdf_saved))
                                        append(context.getString(R.string.before, originalFile.formattedSize))
                                        append(context.getString(R.string.after_2, FileManager.formatFileSize(compressedSize)))
                                        append(context.getString(R.string.note_no_size_reduction_achieved_2))
                                    }
                                    append(context.getString(R.string.saved_to, OutputFolderManager.getOutputFolderPath(context), outputResult.outputFile.fileName))
                                }
                                Triple(true, message, outputResult.outputFile.contentUri)
                            },
                            onFailure = { error ->
                                outputResult.outputFile.file.delete()
                                Triple(false, error.message ?: context.getString(R.string.error_compress_failed), null)
                            }
                        )
                    } else {
                        Triple(false, context.getString(R.string.error_cannot_create_output), null)
                    }
                } catch (e: Exception) {
                    Triple(false, e.message ?: context.getString(R.string.error_compress_failed), null)
                }
            }
            
            resultSuccess = result.first
            resultMessage = result.second
            resultUri = result.third
            
            // Record in history
            if (resultSuccess && result.third != null) {
                // Add to recent files
                SafUriManager.addRecentFile(context, result.third!!)

                HistoryManager.recordSuccess(
                    context = context,
                    operationType = OperationType.COMPRESS,
                    inputFileName = originalFile.name,
                    outputFileUri = result.third,
                    outputFileName = "compressed_${originalFile.name}",
                    details = if (isTargetMode) {
                        context.getString(R.string.compressed_from_target_size, originalFile.formattedSize)
                    } else {
                        context.getString(R.string.compressed_from, originalFile.formattedSize)
                    }
                )
            } else if (!resultSuccess) {
                HistoryManager.recordFailure(
                    context = context,
                    operationType = OperationType.COMPRESS,
                    inputFileName = originalFile.name,
                    errorMessage = result.second
                )
            }
            
            if (resultSuccess) {
                selectedFile = null
            }
            isProcessing = false
            showResult = true
        }
    }
    
    Scaffold(
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.tool_compress_pdf),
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
                        icon = Icons.Default.Compress,
                        title = stringResource(R.string.tool_compress_pdf),
                        subtitle = stringResource(R.string.compress_no_pdf_subtitle),
                        buttonText = stringResource(R.string.action_open_pdf),
                        buttonIcon = Icons.Outlined.FolderOpen,
                        onButtonClick = { pickPdfLauncher.safeLaunch("application/pdf", context) },
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(vertical = 16.dp)
                    ) {
                        // Selected file info
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CookieBadge(
                                        icon = Icons.Default.PictureAsPdf,
                                        badgeSize = 52.dp,
                                        iconSize = 26.dp,
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = selectedFile!!.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = stringResource(R.string.original_size, selectedFile!!.formattedSize),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                                        )
                                    }
                                    IconButton(onClick = { selectedFile = null }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.action_remove),
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                            }
                        }

                        // Mode selector (connected button group)
                        item {
                            SectionCard {
                                Text(
                                    text = stringResource(R.string.compression_mode),
                                    style = MaterialTheme.typography.titleMedium
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                                ) {
                                    ToggleButton(
                                        checked = compressionMode == CompressionMode.HYBRID,
                                        onCheckedChange = { compressionMode = CompressionMode.HYBRID },
                                        shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                                        modifier = Modifier
                                            .weight(1f)
                                            .semantics { role = Role.RadioButton }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            modifier = Modifier.size(ButtonDefaults.IconSize)
                                        )
                                        Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                                        Text(stringResource(R.string.signature_width_normal))
                                    }

                                    ToggleButton(
                                        checked = compressionMode == CompressionMode.TARGET_SIZE,
                                        onCheckedChange = { compressionMode = CompressionMode.TARGET_SIZE },
                                        shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                                        modifier = Modifier
                                            .weight(1f)
                                            .semantics { role = Role.RadioButton }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Straighten,
                                            contentDescription = null,
                                            modifier = Modifier.size(ButtonDefaults.IconSize)
                                        )
                                        Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                                        Text(stringResource(R.string.target_size))
                                    }
                                }

                                Spacer(modifier = Modifier.height(12.dp))

                                Text(
                                    text = if (compressionMode == CompressionMode.HYBRID) {
                                        stringResource(R.string.automatically_balances_quality_and_file)
                                    } else {
                                        stringResource(R.string.compress_as_much_as_needed)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Hybrid mode: compression level slider
                        if (compressionMode == CompressionMode.HYBRID) {
                            item {
                                SectionCard {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(R.string.compression_level),
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primary
                                        ) {
                                            Text(
                                                text = when (compressionLevel) {
                                                    CompressionLevel.LOW -> stringResource(R.string.low)
                                                    CompressionLevel.MEDIUM -> stringResource(R.string.medium)
                                                    CompressionLevel.HIGH -> stringResource(R.string.high)
                                                    CompressionLevel.MAXIMUM -> stringResource(R.string.maximum)
                                                },
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(4.dp))

                                    Text(
                                        text = when (compressionLevel) {
                                            CompressionLevel.LOW -> stringResource(R.string.best_quality_minor_size_reduction)
                                            CompressionLevel.MEDIUM -> stringResource(R.string.good_balance_of_quality_and)
                                            CompressionLevel.HIGH -> stringResource(R.string.smaller_file_reduced_quality)
                                            CompressionLevel.MAXIMUM -> stringResource(R.string.smallest_file_lowest_quality)
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    Spacer(modifier = Modifier.height(12.dp))

                                    Slider(
                                        value = compressionSliderValue,
                                        onValueChange = { compressionSliderValue = it },
                                        valueRange = 0f..100f,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(R.string.compress_better_quality),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = stringResource(R.string.compress_smaller_file),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        // Target size mode: numeric target input
                        if (compressionMode == CompressionMode.TARGET_SIZE) {
                            item {
                                SectionCard {
                                    Text(
                                        text = stringResource(R.string.target_file_size),
                                        style = MaterialTheme.typography.titleMedium
                                    )

                                    Spacer(modifier = Modifier.height(4.dp))

                                    Text(
                                        text = stringResource(R.string.enter_the_maximum_size_you),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    Spacer(modifier = Modifier.height(16.dp))

                                    OutlinedTextField(
                                        value = targetSizeText,
                                        onValueChange = { newValue ->
                                            if (newValue.length <= 7 && newValue.matches(Regex("^\\d*\\.?\\d*$"))) {
                                                targetSizeText = newValue
                                            }
                                        },
                                        label = { Text(stringResource(R.string.target_size_kb)) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        singleLine = true,
                                        shape = MaterialTheme.shapes.large,
                                        isError = targetSizeText.isNotEmpty() && targetSizeBytes == null,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    if (targetSizeText.isNotEmpty() && targetSizeBytes == null) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = stringResource(R.string.enter_a_valid_number_greater),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Progress overlay
                androidx.compose.animation.AnimatedVisibility(
                    visible = isProcessing,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                            .pointerInput(Unit) {}, // swallow touches while processing
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            shape = MaterialTheme.shapes.extraLarge,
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
                                val safeProgress = progress.coerceIn(0f, 1f)
                                Text(
                                    text = stringResource(R.string.compress_progress),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Spacer(modifier = Modifier.height(20.dp))
                                LinearWavyProgressIndicator(
                                    progress = { safeProgress },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "${(safeProgress * 100).toInt()} %",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Bottom action area (only when a file is selected;
            // the empty state has its own centered button)
            if (selectedFile != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        SaveLocationSelector(
                            useCustomLocation = useCustomLocation,
                            onUseCustomLocationChange = { useCustomLocation = it }
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        ExpressiveActionButton(
                            text = stringResource(R.string.tool_compress_pdf),
                            onClick = {
                                if (useCustomLocation) {
                                    val fileName = FileManager.generateOutputFileName("compressed")
                                    savePdfLauncher.safeLaunch(fileName, context)
                                } else {
                                    compressWithDefaultLocation()
                                }
                            },
                            enabled = targetInputValid,
                            isLoading = isProcessing,
                            icon = Icons.Default.Compress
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
            title = if (resultSuccess) stringResource(R.string.compress_complete) else stringResource(R.string.compress_failed),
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
 * Copy a URI to the viewer cache directory and return a FileProvider URI.
 * This is necessary for CreateDocument results where read permission is lost
 * after the save operation completes.
 */
private fun copyToViewerCache(context: android.content.Context, uri: Uri): Uri? {
    return try {
        val cacheDir = java.io.File(context.cacheDir, "viewer_cache")
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        
        // Clean old cached files (older than 24 hours)
        val oneDayAgo = System.currentTimeMillis() - (24 * 60 * 60 * 1000)
        cacheDir.listFiles()?.forEach { file ->
            if (file.lastModified() < oneDayAgo) {
                file.delete()
            }
        }
        
        val cachedFile = java.io.File(cacheDir, "view_${System.currentTimeMillis()}.pdf")
        
        context.contentResolver.openInputStream(uri)?.use { input ->
            cachedFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        
        if (cachedFile.exists() && cachedFile.length() > 0) {
            androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.provider",
                cachedFile
            )
        } else {
            null
        }
    } catch (e: Exception) {
        android.util.Log.e("CompressScreen", "Failed to copy to viewer cache", e)
        null
    }
}

// ─────────────────────────────────────────────────────────────
// Material 3 Expressive building blocks
// ─────────────────────────────────────────────────────────────

/** Scalloped "cookie" badge with an icon – the hero shape from the empty state. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CookieBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    badgeSize: Dp = 104.dp,
    iconSize: Dp = 40.dp,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer
) {
    val shape = MaterialShapes.Cookie6Sided.toShape()
    Box(
        modifier = modifier
            .size(badgeSize)
            .background(containerColor, shape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(iconSize)
        )
    }
}

/** Centered empty state: cookie badge, headline, description and a pill button. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpressiveEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    buttonText: String,
    buttonIcon: ImageVector,
    onButtonClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CookieBadge(icon = icon)

        Spacer(modifier = Modifier.height(28.dp))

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

        Spacer(modifier = Modifier.height(28.dp))

        Button(
            onClick = onButtonClick,
            shapes = ButtonDefaults.shapes()
        ) {
            Icon(
                imageVector = buttonIcon,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize)
            )
            Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
            Text(buttonText)
        }
    }
}

/** Rounded tonal section card used for the settings blocks. */
@Composable
private fun SectionCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            content = content
        )
    }
}

/** Full-width medium expressive button with press-morphing shape and loading state. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpressiveActionButton(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector,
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
        if (isLoading) {
            LoadingIndicator(
                modifier = Modifier.size(ButtonDefaults.iconSizeFor(height)),
                color = LocalContentColor.current
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.iconSizeFor(height))
            )
        }
        Spacer(modifier = Modifier.width(ButtonDefaults.iconSpacingFor(height)))
        Text(text = text, style = ButtonDefaults.textStyleFor(height))
    }
}
