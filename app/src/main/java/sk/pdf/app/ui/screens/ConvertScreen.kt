// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens
import sk.pdf.app.util.safeLaunch

import androidx.compose.ui.res.stringResource
import sk.pdf.app.R

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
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
import sk.pdf.app.data.HistoryManager
import sk.pdf.app.data.SafUriManager
import sk.pdf.app.data.OperationType
import sk.pdf.app.domain.operations.ImageConverter
import sk.pdf.app.domain.operations.PageSize
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.CropHelper
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Data class for selected image info.
 */
private data class ImageInfo(
    val uri: Uri,
    val name: String,
    val originalIndex: Int = 0
)

private fun imageKey(image: ImageInfo): String = "${image.uri}-${image.originalIndex}"

/**
 * Screen for converting images to PDF.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConvertScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imageConverter = remember { ImageConverter() }
    
    // State
    var selectedImages by remember { mutableStateOf<List<ImageInfo>>(emptyList()) }
    var pageSize by remember { mutableStateOf(PageSize.A4) }
    var quality by remember { mutableStateOf(85f) }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var useCustomLocation by remember { mutableStateOf(false) }
    
    // Crop state - track which image index is being cropped
    var cropImageIndex by remember { mutableStateOf(-1) }
    var selectedItemIndex by remember { mutableStateOf<Int?>(null) }

    val hasOrderChanged = remember(selectedImages) {
        selectedImages.zipWithNext { a, b -> a.originalIndex > b.originalIndex }.any { it }
    }

    // Drag-to-reorder (long press an image, then drag it to a new place)
    val gridState = rememberLazyGridState()
    val haptic = LocalHapticFeedback.current
    var draggingKey by remember { mutableStateOf<String?>(null) }
    // Layout position of the dragged item when it was picked up, and how far the finger moved since
    var dragStartOffset by remember { mutableStateOf(Offset.Zero) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    // Position of the dragged item right after a swap; no new swap until the grid has re-laid out
    var swapGuardOffset by remember { mutableStateOf<IntOffset?>(null) }

    fun moveImage(from: Int, to: Int) {
        selectedImages = selectedImages.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun imageItemAt(pos: Offset) = gridState.layoutInfo.visibleItemsInfo.firstOrNull {
        it.key is String &&
            pos.x >= it.offset.x && pos.x < it.offset.x + it.size.width &&
            pos.y >= it.offset.y && pos.y < it.offset.y + it.size.height
    }

    fun draggedCenter(): Offset? {
        val key = draggingKey ?: return null
        val cur = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return null
        return Offset(
            dragStartOffset.x + dragDelta.x + cur.size.width / 2f,
            dragStartOffset.y + dragDelta.y + cur.size.height / 2f
        )
    }

    // Scroll the grid while the dragged image is held near the top or bottom edge
    LaunchedEffect(draggingKey) {
        while (draggingKey != null) {
            val center = draggedCenter()
            if (center != null) {
                val height = gridState.layoutInfo.viewportSize.height
                val edge = 120f
                when {
                    center.y < edge -> gridState.scrollBy(-24f)
                    center.y > height - edge -> gridState.scrollBy(24f)
                }
            }
            withFrameNanos { }
        }
    }
    
    // Crop launcher - handles the result from uCrop activity
    val cropLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val croppedUri = CropHelper.getResultUri(result.resultCode, result.data)
            if (croppedUri != null && cropImageIndex >= 0 && cropImageIndex < selectedImages.size) {
                // Replace the original image with the cropped one
                val updatedImages = selectedImages.toMutableList()
                val originalName = updatedImages[cropImageIndex].name
                updatedImages[cropImageIndex] = ImageInfo(
                    uri = croppedUri,
                    name = "${originalName.substringBeforeLast(".")}_cropped.${originalName.substringAfterLast(".", "jpg")}"
                )
                selectedImages = updatedImages
            }
        }
        cropImageIndex = -1
    }
    
    // Image picker launcher
    val pickImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val currentSize = selectedImages.size
            val newImages = uris.mapIndexedNotNull { index, uri ->
                val info = FileManager.getFileInfo(context, uri)
                if (info != null) {
                    ImageInfo(
                        uri = uri,
                        name = info.name,
                        originalIndex = currentSize + index
                    )
                } else null
            }
            selectedImages = selectedImages + newImages
        }
    }
    
    // Save file launcher (for custom location)
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { outputUri ->
            if (selectedImages.isNotEmpty()) {
                scope.launch {
                    isProcessing = true
                    progress = 0f
                    
                    val outputStream = context.contentResolver.openOutputStream(outputUri)
                    if (outputStream != null) {
                        val result = imageConverter.imagesToPdf(
                            context = context,
                            imageUris = selectedImages.map { it.uri },
                            outputStream = outputStream,
                            pageSize = pageSize,
                            quality = quality.toInt(),
                            onProgress = { progress = it }
                        )
                        
                        outputStream.close()
                        
                        result.fold(
                            onSuccess = { count ->
                                resultSuccess = true
                                resultUri = outputUri
                                resultMessage = context.getString(R.string.successfully_converted_images_to_pdf, count)
                                selectedImages = emptyList()
                            },
                            onFailure = { error ->
                                resultSuccess = false
                                resultMessage = error.message ?: context.getString(R.string.conversion_failed_2)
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
    
    // Function to convert with default location
    fun convertWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f
            val imageCount = selectedImages.size
            
            val result = withContext(Dispatchers.IO) {
                try {
                    val fileName = FileManager.generateOutputFileName("images")
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)
                    
                    if (outputResult != null) {
                        val convertResult = imageConverter.imagesToPdf(
                            context = context,
                            imageUris = selectedImages.map { it.uri },
                            outputStream = outputResult.outputStream,
                            pageSize = pageSize,
                            quality = quality.toInt(),
                            onProgress = { progress = it }
                        )
                        
                        outputResult.outputStream.close()
                        
                        convertResult.fold(
                            onSuccess = { count ->
                                Triple(true, context.getString(R.string.successfully_converted_images_to_pdf_2, count, OutputFolderManager.getOutputFolderPath(context), outputResult.outputFile.fileName), outputResult.outputFile.contentUri)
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
                // Add to recent files
                SafUriManager.addRecentFile(context, result.third!!)

                HistoryManager.recordSuccess(
                    context = context,
                    operationType = OperationType.CONVERT,
                    inputFileName = "$imageCount images",
                    outputFileUri = result.third,
                    outputFileName = "images_to_pdf.pdf",
                    details = context.getString(R.string.converted_images_to_pdf, imageCount)
                )
            } else if (!resultSuccess) {
                HistoryManager.recordFailure(
                    context = context,
                    operationType = OperationType.CONVERT,
                    inputFileName = "$imageCount images",
                    errorMessage = result.second
                )
            }
            
            if (resultSuccess) {
                selectedImages = emptyList()
            }
            isProcessing = false
            showResult = true
        }
    }
    
    Scaffold(
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.convert_title),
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
                if (selectedImages.isEmpty()) {
                    ExpressiveEmptyState(
                        icon = Icons.Default.Image,
                        title = stringResource(R.string.convert_no_images_title),
                        subtitle = stringResource(R.string.convert_no_images_subtitle),
                        actionText = stringResource(R.string.file_picker_select_images),
                        onAction = { pickImagesLauncher.safeLaunch(arrayOf("image/*"), context) },
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        state = gridState,
                        userScrollEnabled = draggingKey == null,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                            .pointerInput(Unit) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { pos ->
                                        val item = imageItemAt(pos) ?: return@detectDragGesturesAfterLongPress
                                        draggingKey = item.key as String
                                        dragStartOffset = Offset(item.offset.x.toFloat(), item.offset.y.toFloat())
                                        dragDelta = Offset.Zero
                                        swapGuardOffset = null
                                        selectedItemIndex = null
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDrag = { change, amount ->
                                        val key = draggingKey ?: return@detectDragGesturesAfterLongPress
                                        change.consume()
                                        dragDelta += amount
                                        val cur = gridState.layoutInfo.visibleItemsInfo
                                            .firstOrNull { it.key == key }
                                            ?: return@detectDragGesturesAfterLongPress
                                        if (swapGuardOffset != null && cur.offset == swapGuardOffset) {
                                            return@detectDragGesturesAfterLongPress
                                        }
                                        swapGuardOffset = null
                                        val center = draggedCenter() ?: return@detectDragGesturesAfterLongPress
                                        val target = imageItemAt(center)
                                        if (target != null && target.key != key) {
                                            val from = selectedImages.indexOfFirst { imageKey(it) == key }
                                            val to = selectedImages.indexOfFirst { imageKey(it) == target.key }
                                            if (from >= 0 && to >= 0) {
                                                moveImage(from, to)
                                                swapGuardOffset = cur.offset
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        draggingKey = null
                                        dragDelta = Offset.Zero
                                        swapGuardOffset = null
                                    },
                                    onDragCancel = {
                                        draggingKey = null
                                        dragDelta = Offset.Zero
                                        swapGuardOffset = null
                                    }
                                )
                            },
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(vertical = 16.dp)
                    ) {
                        // Image list header
                        item(span = { GridItemSpan(3) }) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = stringResource(R.string.selected_images, selectedImages.size),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (selectedImages.size > 1 && !hasOrderChanged) {
                                        Text(
                                            text = stringResource(R.string.drag_to_reorder_hint),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (hasOrderChanged) {
                                        Text(
                                            text = stringResource(R.string.order_modified),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                
                                Row {
                                    if (hasOrderChanged) {
                                        TextButton(
                                            onClick = {
                                                selectedImages = selectedImages.sortedBy { it.originalIndex }
                                                selectedItemIndex = null
                                            }
                                        ) {
                                            Text(stringResource(R.string.action_reset))
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            selectedImages = emptyList()
                                            selectedItemIndex = null
                                        }
                                    ) {
                                        Text(stringResource(R.string.action_clear_all))
                                    }
                                }
                            }
                        }
                        
                        // Image list
                        itemsIndexed(
                            items = selectedImages,
                            key = { _, image -> imageKey(image) }
                        ) { index, image ->
                            val isDragging = draggingKey == imageKey(image)
                            ImagePreviewCard(
                                modifier = if (isDragging) {
                                    Modifier
                                        .zIndex(1f)
                                        .graphicsLayer {
                                            val cur = gridState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.key == draggingKey }
                                            if (cur != null) {
                                                translationX = dragStartOffset.x + dragDelta.x - cur.offset.x
                                                translationY = dragStartOffset.y + dragDelta.y - cur.offset.y
                                            }
                                            scaleX = 1.06f
                                            scaleY = 1.06f
                                            shadowElevation = 24f
                                        }
                                } else {
                                    Modifier.animateItem()
                                },
                                image = image,
                                currentPosition = index + 1,
                                isSelected = selectedItemIndex == index,
                                canMoveUp = index > 0,
                                canMoveDown = index < selectedImages.lastIndex,
                                onRemove = {
                                    selectedImages = selectedImages.toMutableList().apply {
                                        removeAt(index)
                                    }
                                    if (selectedItemIndex == index) {
                                        selectedItemIndex = null
                                    } else if (selectedItemIndex != null && selectedItemIndex!! > index) {
                                        selectedItemIndex = selectedItemIndex!! - 1
                                    }
                                },
                                onCrop = {
                                    // Launch crop for this image
                                    cropImageIndex = index
                                    val cropIntent = CropHelper.getCropIntent(
                                        context = context,
                                        sourceUri = image.uri,
                                        aspectRatio = null, // Free crop
                                        maxSize = 2048
                                    )
                                    cropLauncher.safeLaunch(cropIntent, context)
                                },
                                onSelect = {
                                    selectedItemIndex = if (selectedItemIndex == index) null else index
                                },
                                onMoveUp = {
                                    if (index > 0) {
                                        selectedImages = selectedImages.toMutableList().apply {
                                            val item = removeAt(index)
                                            add(index - 1, item)
                                        }
                                        selectedItemIndex = index - 1
                                    }
                                },
                                onMoveDown = {
                                    if (index < selectedImages.lastIndex) {
                                        selectedImages = selectedImages.toMutableList().apply {
                                            val item = removeAt(index)
                                            add(index + 1, item)
                                        }
                                        selectedItemIndex = index + 1
                                    }
                                },
                                onMoveToFirst = {
                                    if (index > 0) {
                                        selectedImages = selectedImages.toMutableList().apply {
                                            val item = removeAt(index)
                                            add(0, item)
                                        }
                                        selectedItemIndex = 0
                                    }
                                },
                                onMoveToLast = {
                                    if (index < selectedImages.lastIndex) {
                                        selectedImages = selectedImages.toMutableList().apply {
                                            val item = removeAt(index)
                                            add(this.size, item)
                                        }
                                        selectedItemIndex = selectedImages.lastIndex
                                    }
                                }
                            )
                        }
                        
                        // Add more button
                        item(span = { GridItemSpan(3) }) {
                            OutlinedButton(
                                onClick = {
                                    pickImagesLauncher.safeLaunch(arrayOf("image/*"), context)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.action_add_more_images))
                            }
                        }
                        
                        // Settings section
                        item(span = { GridItemSpan(3) }) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.action_settings),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        
                        // Page size selection
                        item(span = { GridItemSpan(3) }) {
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
                                        .padding(16.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.scan_page_size),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium
                                    )
                                    
                                    Spacer(modifier = Modifier.height(12.dp))
                                    
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        PageSize.entries.forEach { size ->
                                            FilterChip(
                                                selected = pageSize == size,
                                                onClick = { pageSize = size },
                                                label = { Text(size.name.replace("_", " ")) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        
                        // Quality slider
                        item(span = { GridItemSpan(3) }) {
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
                                        .padding(16.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(R.string.image_quality),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "${quality.toInt()}%",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    
                                    Spacer(modifier = Modifier.height(8.dp))
                                    
                                    Slider(
                                        value = quality,
                                        onValueChange = { quality = it },
                                        valueRange = 20f..100f,
                                        steps = 7
                                    )
                                    
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(R.string.compress_smaller_file),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = stringResource(R.string.compress_better_quality),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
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
                                    message = stringResource(R.string.converting_images)
                                )
                            }
                        }
                    }
                }
            }
            
            // Bottom action area
            if (selectedImages.isNotEmpty()) {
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
                                val fileName = FileManager.generateOutputFileName("images")
                                savePdfLauncher.safeLaunch(fileName, context)
                            } else {
                                convertWithDefaultLocation()
                            }
                        },
                        isLoading = isProcessing,
                        icon = Icons.Default.Transform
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



@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImagePreviewCard(
    image: ImageInfo,
    modifier: Modifier = Modifier,
    currentPosition: Int,
    isSelected: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onSelect: () -> Unit,
    onRemove: () -> Unit,
    onCrop: (() -> Unit)? = null,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMoveToFirst: () -> Unit,
    onMoveToLast: () -> Unit
) {
    val hasChanged = image.originalIndex + 1 != currentPosition

    Card(
        onClick = onSelect,
        modifier = modifier
            .aspectRatio(1f)
            .then(
                if (isSelected) {
                    Modifier.border(
                        width = 3.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(12.dp)
                    )
                } else Modifier
            ),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = image.uri,
                contentDescription = image.name,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Crop
            )
            
            // Position badge (top-left)
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
                shape = CircleShape,
                color = if (hasChanged) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)
                }
            ) {
                Text(
                    text = "$currentPosition",
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (hasChanged) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            
            // Original page number (if different)
            if (hasChanged) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.9f)
                ) {
                    Text(
                        text = stringResource(R.string.was_index, image.originalIndex + 1),
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
            }
            
            // Move controls (when selected)
            if (isSelected) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
                        )
                        .padding(2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Row 1: Actions
                    Row(
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (onCrop != null) {
                            IconButton(onClick = onCrop, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Crop, contentDescription = stringResource(R.string.action_crop), modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.action_remove), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        }
                    }
                    // Row 2: Navigation
                    Row(
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(onClick = onMoveToFirst, enabled = canMoveUp, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.KeyboardDoubleArrowUp, contentDescription = stringResource(R.string.action_move_first), modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = stringResource(R.string.action_move_up), modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = stringResource(R.string.action_move_down), modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onMoveToLast, enabled = canMoveDown, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.KeyboardDoubleArrowDown, contentDescription = stringResource(R.string.action_move_last), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}
