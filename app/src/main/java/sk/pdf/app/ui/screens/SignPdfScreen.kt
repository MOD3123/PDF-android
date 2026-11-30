// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens
import sk.pdf.app.util.safeLaunch

import androidx.compose.ui.res.stringResource
import sk.pdf.app.R
import sk.pdf.app.ui.components.ToolTopBar
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import sk.pdf.app.domain.operations.*
import sk.pdf.app.util.FileOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * ViewModel for Sign PDF Screen.
 */
class SignPdfViewModel : ViewModel() {
    private val _state = MutableStateFlow(SignPdfUiState())
    val state: StateFlow<SignPdfUiState> = _state.asStateFlow()

    fun setSourcePdf(uri: Uri, name: String) {
        _state.value = _state.value.copy(sourceUri = uri, sourceName = name)
    }

    /** Pick a signature from My signatures; the box keeps its width and takes the signature's shape. */
    fun selectSignature(sig: sk.pdf.app.domain.signature.StoredSignature?) {
        val cur = _state.value
        _state.value = cur.copy(
            signature = sig,
            signatureHeight = if (sig != null && sig.width > 0f) cur.signatureWidth * sig.height / sig.width
            else cur.signatureHeight
        )
    }

    fun setPageIndex(index: Int) {
        _state.value = _state.value.copy(pageIndex = index)
    }

    fun setSignaturePosition(x: Float, y: Float) {
        _state.value = _state.value.copy(signatureX = x, signatureY = y)
    }

    fun setSignatureSize(width: Float, height: Float) {
        _state.value = _state.value.copy(signatureWidth = width, signatureHeight = height)
    }

    fun setSignaturePlacement(x: Float, y: Float, width: Float, height: Float) {
        _state.value = _state.value.copy(
            signatureX = x,
            signatureY = y,
            signatureWidth = width,
            signatureHeight = height
        )
    }

    fun toggleAddDate() {
        _state.value = _state.value.copy(addDate = !_state.value.addDate)
    }

    fun toggleAddName() {
        _state.value = _state.value.copy(addName = !_state.value.addName)
    }

    fun setName(name: String) {
        _state.value = _state.value.copy(signerName = name)
    }

    fun signPdf(
        context: android.content.Context,
        outputUri: Uri
    ) {
        val currentState = _state.value
        val sourceUri = currentState.sourceUri ?: return

        val signature = currentState.signature ?: return

        if (_state.value.isProcessing) return
        viewModelScope.launch {
            _state.value = _state.value.copy(isProcessing = true, progress = 0, error = null)

            val signer = PdfSigner(context)

            val placement = SignaturePlacement(
                pageIndex = currentState.pageIndex,
                x = currentState.signatureX,
                y = currentState.signatureY,
                width = currentState.signatureWidth,
                height = currentState.signatureHeight
            )

            val extras = SignatureExtras(
                addDate = currentState.addDate,
                addName = currentState.addName,
                name = currentState.signerName
            )

            val result = signer.addStoredSignature(
                inputUri = sourceUri,
                outputUri = outputUri,
                signature = signature,
                placement = placement,
                extras = extras,
                progressCallback = { progress ->
                    _state.value = _state.value.copy(progress = progress)
                }
            )

            _state.value = _state.value.copy(
                isProcessing = false,
                isComplete = result.success,
                error = result.errorMessage,
                resultUri = if (result.success) outputUri else null
            )
        }
    }

    fun reset() {
        _state.value = SignPdfUiState()
    }
}

data class SignPdfUiState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val signature: sk.pdf.app.domain.signature.StoredSignature? = null,
    val pageIndex: Int = 0,
    val signatureX: Float = 50f,
    val signatureY: Float = 50f,
    val signatureWidth: Float = 200f,
    val signatureHeight: Float = 100f,
    val addDate: Boolean = true,
    val addName: Boolean = false,
    val signerName: String = "",
    val isProcessing: Boolean = false,
    val progress: Int = 0,
    val isComplete: Boolean = false,
    val error: String? = null,
    val resultUri: Uri? = null
)

private data class SignaturePagePreview(
    val bitmap: Bitmap,
    val pageWidth: Float,
    val pageHeight: Float
)

private data class SignaturePlacementRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

private suspend fun renderSignaturePagePreview(
    context: android.content.Context,
    uri: Uri,
    pageIndex: Int
): SignaturePagePreview? = withContext(Dispatchers.IO) {
    var tempFile: File? = null
    var pfd: ParcelFileDescriptor? = null
    var renderer: PdfRenderer? = null
    var page: PdfRenderer.Page? = null

    try {
        val temp = File.createTempFile("sign_preview_", ".pdf", context.cacheDir)
        tempFile = temp

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { output ->
                input.copyTo(output)
            }
        } ?: return@withContext null

        pfd = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
        renderer = PdfRenderer(pfd)

        if (renderer.pageCount == 0) return@withContext null

        val safePageIndex = pageIndex.coerceIn(0, renderer.pageCount - 1)
        page = renderer.openPage(safePageIndex)

        val pageWidth = page.width.toFloat()
        val pageHeight = page.height.toFloat()
        val maxPreviewWidth = 1600
        val scale = minOf(2f, maxPreviewWidth / pageWidth).coerceAtLeast(1f)
        val bitmapWidth = (page.width * scale).toInt().coerceAtLeast(1)
        val bitmapHeight = (page.height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)

        page.render(
            bitmap,
            null,
            null,
            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
        )

        SignaturePagePreview(
            bitmap = bitmap,
            pageWidth = pageWidth,
            pageHeight = pageHeight
        )
    } catch (e: Exception) {
        null
    } finally {
        try {
            page?.close()
        } catch (_: Exception) {
        }
        try {
            renderer?.close()
        } catch (_: Exception) {
        }
        try {
            pfd?.close()
        } catch (_: Exception) {
        }
        try {
            tempFile?.delete()
        } catch (_: Exception) {
        }
    }
}

private fun pdfRectToImageRect(
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    pageWidth: Float,
    pageHeight: Float,
    imageSize: Size
): SignaturePlacementRect {
    if (pageWidth <= 0f || pageHeight <= 0f || imageSize.width <= 0f || imageSize.height <= 0f) {
        return SignaturePlacementRect(0f, 0f, 0f, 0f)
    }

    val left = (x / pageWidth) * imageSize.width
    val rectWidth = (width / pageWidth) * imageSize.width
    val rectHeight = (height / pageHeight) * imageSize.height
    val top = imageSize.height - (((y + height) / pageHeight) * imageSize.height)

    return SignaturePlacementRect(left, top, rectWidth, rectHeight)
}

/**
 * Sign PDF Screen - Add handwritten signatures to PDF documents.
 */
@Composable
fun SignPdfScreen(
    onNavigateBack: () -> Unit,
    viewModel: SignPdfViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()
    var pagePreview by remember { mutableStateOf<SignaturePagePreview?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }
    val latestPagePreview by rememberUpdatedState(pagePreview)
    var signatures by remember { mutableStateOf<List<sk.pdf.app.domain.signature.StoredSignature>?>(null) }
    var sigRefresh by remember { mutableStateOf(0) }
    var showSignatures by remember { mutableStateOf(false) }
    val signatureImage = remember(state.signature?.id) {
        state.signature?.let {
            sk.pdf.app.domain.signature.SignatureStore.toBitmap(it, 600, null).asImageBitmap()
        }
    }

    LaunchedEffect(sigRefresh) {
        val list = withContext(Dispatchers.IO) { sk.pdf.app.domain.signature.SignatureStore.list(context) }
        signatures = list
        val cur = viewModel.state.value.signature
        if (cur == null || list.none { it.id == cur.id }) viewModel.selectSignature(list.firstOrNull())
    }
    if (showSignatures) {
        SignaturesOverlay(onClose = { showSignatures = false; sigRefresh++ })
    }

    LaunchedEffect(Unit) {
        sk.pdf.app.util.PendingToolInput.take()?.let { (pUri, pName) ->
            val name = pName ?: context.getString(R.string.selected_pdf)
            viewModel.setSourcePdf(pUri, name)
        }
    }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            val name = context.contentResolver.query(it, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                cursor.moveToFirst()
                cursor.getString(nameIndex)
            } ?: context.getString(R.string.selected_pdf)
            viewModel.setSourcePdf(it, name)
        }
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { viewModel.signPdf(context, it) }
    }

    LaunchedEffect(state.sourceUri, state.pageIndex) {
        pagePreview?.bitmap?.let { bitmap ->
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        pagePreview = null
        previewError = null
        dragStart = null
        dragEnd = null

        val sourceUri = state.sourceUri ?: return@LaunchedEffect
        val preview = renderSignaturePagePreview(context, sourceUri, state.pageIndex)
        if (preview != null) {
            pagePreview = preview
        } else {
            previewError = context.getString(R.string.unable_to_render_page_preview)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            latestPagePreview?.bitmap?.let { bitmap ->
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    Scaffold(
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.tool_sign_pdf),
                onNavigateBack = onNavigateBack
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Source PDF Selection
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.largeIncreased,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.source_pdf),
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )

                    if (state.sourceUri != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
                                    Icons.Default.PictureAsPdf,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = state.sourceName,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMediumEmphasized
                            )
                            FilledTonalIconButton(
                                onClick = { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) },
                                shapes = IconButtonDefaults.shapes()
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.action_change))
                            }
                        }
                    } else {
                        FilledTonalButton(
                            onClick = { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                            Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                            Text(stringResource(R.string.action_select_pdf))
                        }
                    }
                }
            }

            // Choose a signature from My signatures (drawing happens only there)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.largeIncreased,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.sig_choose_title),
                            style = MaterialTheme.typography.titleMediumEmphasized,
                        )
                        TextButton(
                            onClick = { showSignatures = true },
                            shapes = ButtonDefaults.shapes()
                        ) {
                            Icon(Icons.Default.Draw, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                            Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                            Text(stringResource(R.string.sig_manage))
                        }
                    }

                    val list = signatures
                    when {
                        list == null -> Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                            androidx.compose.material3.LoadingIndicator()
                        }
                        list.isEmpty() -> Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                stringResource(R.string.sig_pick_empty_text),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FilledTonalButton(
                                onClick = { showSignatures = true },
                                shapes = ButtonDefaults.shapes()
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                                Text(stringResource(R.string.signature_new))
                            }
                        }
                        else -> androidx.compose.foundation.lazy.LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(list.size) { i ->
                                val sig = list[i]
                                val selected = state.signature?.id == sig.id
                                androidx.compose.material3.Surface(
                                    onClick = { viewModel.selectSignature(sig) },
                                    shape = MaterialTheme.shapes.largeIncreased,
                                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
                                ) {
                                    Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box {
                                            sk.pdf.app.ui.components.SignatureThumbnail(sig, Modifier.width(150.dp).height(70.dp))
                                            if (selected) {
                                                Icon(
                                                    Icons.Default.CheckCircle, null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp)
                                                )
                                            }
                                        }
                                        Text(sig.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Signature Placement
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.largeIncreased,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.placement),
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )

                    // Page Selection
                    OutlinedTextField(
                        value = (state.pageIndex + 1).toString(),
                        onValueChange = { value ->
                            value.toIntOrNull()?.let { page ->
                                if (page > 0) viewModel.setPageIndex(page - 1)
                            }
                        },
                        label = { Text(stringResource(R.string.label_page_number)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) }
                    )

                    val preview = pagePreview
                    when {
                        state.sourceUri == null -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp)
                                    .clip(MaterialTheme.shapes.large)
                                    .background(MaterialTheme.colorScheme.surface),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.select_a_pdf_to_place),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        preview == null && previewError == null -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp)
                                    .clip(MaterialTheme.shapes.large)
                                    .background(MaterialTheme.colorScheme.surface),
                                contentAlignment = Alignment.Center
                            ) {
                                LoadingIndicator()
                            }
                        }
                        previewError != null -> {
                            Text(
                                text = previewError.orEmpty(),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        preview != null -> {
                            val selectionColor = MaterialTheme.colorScheme.primary
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.large)
                                    .background(MaterialTheme.colorScheme.surface)
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outline,
                                        MaterialTheme.shapes.large
                                    )
                            ) {
                                val aspectRatio = preview.bitmap.width.toFloat() / preview.bitmap.height.toFloat()

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(aspectRatio)
                                ) {
                                    Image(
                                        bitmap = preview.bitmap.asImageBitmap(),
                                        contentDescription = stringResource(R.string.page, state.pageIndex + 1),
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.FillBounds
                                    )

                                    Canvas(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .pointerInput(preview.pageWidth, preview.pageHeight) {
                                                detectDragGestures(
                                                    onDragStart = { offset ->
                                                        dragStart = offset
                                                        dragEnd = offset
                                                    },
                                                    onDrag = { change, _ ->
                                                        change.consume()
                                                        dragEnd = change.position
                                                    },
                                                    onDragEnd = {
                                                        val start = dragStart
                                                        val end = dragEnd
                                                        if (start != null && end != null && size.width > 0 && size.height > 0) {
                                                            val left = minOf(start.x, end.x).coerceIn(0f, size.width.toFloat())
                                                            val right = maxOf(start.x, end.x).coerceIn(0f, size.width.toFloat())
                                                            val top = minOf(start.y, end.y).coerceIn(0f, size.height.toFloat())
                                                            val bottom = maxOf(start.y, end.y).coerceIn(0f, size.height.toFloat())
                                                            val rectWidth = right - left
                                                            val rectHeight = bottom - top

                                                            if (rectWidth > 0f && rectHeight > 0f) {
                                                                val pdfX = (left / size.width.toFloat()) * preview.pageWidth
                                                                val pdfWidth = (rectWidth / size.width.toFloat()) * preview.pageWidth
                                                                val pdfHeight = state.signature
                                                                    ?.takeIf { it.width > 0f }
                                                                    ?.let { pdfWidth * it.height / it.width }
                                                                    ?: ((rectHeight / size.height.toFloat()) * preview.pageHeight)
                                                                val pdfY = preview.pageHeight - ((bottom / size.height.toFloat()) * preview.pageHeight)

                                                                viewModel.setSignaturePlacement(pdfX, pdfY, pdfWidth, pdfHeight)
                                                            }
                                                        }
                                                        dragStart = null
                                                        dragEnd = null
                                                    }
                                                )
                                            }
                                    ) {
                                        val activeStart = dragStart
                                        val activeEnd = dragEnd
                                        val rect = if (activeStart != null && activeEnd != null) {
                                            SignaturePlacementRect(
                                                left = minOf(activeStart.x, activeEnd.x),
                                                top = minOf(activeStart.y, activeEnd.y),
                                                width = kotlin.math.abs(activeEnd.x - activeStart.x),
                                                height = kotlin.math.abs(activeEnd.y - activeStart.y)
                                            )
                                        } else {
                                            pdfRectToImageRect(
                                                x = state.signatureX,
                                                y = state.signatureY,
                                                width = state.signatureWidth,
                                                height = state.signatureHeight,
                                                pageWidth = preview.pageWidth,
                                                pageHeight = preview.pageHeight,
                                                imageSize = size
                                            )
                                        }

                                        if (rect.width > 0f && rect.height > 0f) {
                                            drawRect(
                                                color = selectionColor.copy(alpha = 0.12f),
                                                topLeft = Offset(rect.left, rect.top),
                                                size = Size(rect.width, rect.height)
                                            )
                                            signatureImage?.let { img ->
                                                drawImage(
                                                    image = img,
                                                    dstOffset = androidx.compose.ui.unit.IntOffset(rect.left.toInt(), rect.top.toInt()),
                                                    dstSize = androidx.compose.ui.unit.IntSize(
                                                        rect.width.toInt().coerceAtLeast(1),
                                                        rect.height.toInt().coerceAtLeast(1)
                                                    )
                                                )
                                            }
                                            drawRect(
                                                color = selectionColor,
                                                topLeft = Offset(rect.left, rect.top),
                                                size = Size(rect.width, rect.height),
                                                style = Stroke(
                                                    width = 3f,
                                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 10f), 0f)
                                                )
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.TouchApp,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.page_tap_and_drag_to, state.pageIndex + 1),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Additional Options
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.largeIncreased,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.additional_info),
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.sign_add_date),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = state.addDate,
                            onCheckedChange = { viewModel.toggleAddDate() },
                            thumbContent = if (state.addDate) {
                                {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize)
                                    )
                                }
                            } else null
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.sign_add_name),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = state.addName,
                            onCheckedChange = { viewModel.toggleAddName() },
                            thumbContent = if (state.addName) {
                                {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize)
                                    )
                                }
                            } else null
                        )
                    }

                    AnimatedVisibility(visible = state.addName) {
                        OutlinedTextField(
                            value = state.signerName,
                            onValueChange = { viewModel.setName(it) },
                            label = { Text(stringResource(R.string.sign_your_name)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                }
            }

            // Processing State
            AnimatedVisibility(visible = state.isProcessing) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.largeIncreased,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LoadingIndicator()
                        Text(
                            stringResource(R.string.sign_progress, state.progress),
                            style = MaterialTheme.typography.bodyMediumEmphasized
                        )
                        LinearWavyProgressIndicator(
                            progress = { state.progress / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Success State
            AnimatedVisibility(visible = state.isComplete && !state.isProcessing) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.largeIncreased,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            stringResource(R.string.pdf_signed_successfully),
                            style = MaterialTheme.typography.titleMediumEmphasized,
                            modifier = Modifier.weight(1f)
                        )
                        state.resultUri?.let { uri ->
                            FilledTonalButton(
                                onClick = { scope.launch(Dispatchers.IO) { FileOpener.openPdf(context, uri) } },
                                shapes = ButtonDefaults.shapes()
                            ) {
                                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                                Text(stringResource(R.string.action_open))
                            }
                        }
                    }
                }
            }

            // Error State
            state.error?.let { error ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.largeIncreased,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Error,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(error, color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Sign Button
            val signHeight = ButtonDefaults.MediumContainerHeight
            Button(
                onClick = {
                    val fileName = "signed_${System.currentTimeMillis()}.pdf"
                    saveDocumentLauncher.safeLaunch(fileName, context)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = signHeight),
                enabled = state.sourceUri != null &&
                        state.signature != null &&
                        !state.isProcessing,
                shapes = ButtonDefaults.shapes(),
                contentPadding = ButtonDefaults.contentPaddingFor(signHeight)
            ) {
                Icon(
                    Icons.Default.Draw,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.iconSizeFor(signHeight))
                )
                Spacer(modifier = Modifier.width(ButtonDefaults.iconSpacingFor(signHeight)))
                Text(
                    stringResource(R.string.tool_sign_pdf),
                    style = ButtonDefaults.textStyleFor(signHeight)
                )
            }

            // Reset Button
            if (state.isComplete) {
                OutlinedButton(
                    onClick = { viewModel.reset() },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(modifier = Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.sign_another_pdf))
                }
            }
        }
    }
}