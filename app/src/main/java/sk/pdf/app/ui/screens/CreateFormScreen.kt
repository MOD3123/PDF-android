// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.PdfFileInfo
import sk.pdf.app.domain.operations.FormFieldSpec
import sk.pdf.app.domain.operations.FormFieldType
import sk.pdf.app.domain.operations.PdfFormCreator
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import sk.pdf.app.util.safeLaunch
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/** A field the user has placed; the rectangle is in fractions of the displayed page (top-left origin). */
private data class FieldDraft(
    val id: Long,
    val type: FormFieldType,
    val page: Int,
    val name: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val options: String = "",
    val required: Boolean = false,
    val readOnly: Boolean = false,
    val fontSize: Float = 0f,
    val radioValue: String = ""
)

private fun FormFieldType.isSquare() = this == FormFieldType.CHECKBOX || this == FormFieldType.RADIO
private fun FormFieldType.hasFont() =
    this == FormFieldType.TEXT || this == FormFieldType.MULTILINE || this == FormFieldType.COMBO

private class FormPagePreview(val bitmap: Bitmap, val pageCount: Int)

private const val MIN_FIELD_FRACTION = 0.02f

/**
 * Screen for adding fillable form fields to a PDF. Pick a field type, tap the page to place it,
 * drag to move, drag the corner handle to resize, then save.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CreateFormScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val creator = remember { PdfFormCreator() }

    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(null) }
    val fields = remember { mutableStateListOf<FieldDraft>() }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var activeType by remember { mutableStateOf(FormFieldType.TEXT) }
    var pageIndex by remember { mutableStateOf(0) }
    var preview by remember { mutableStateOf<FormPagePreview?>(null) }
    var nextId by remember { mutableStateOf(1L) }

    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var useCustomLocation by remember { mutableStateOf(false) }

    val pageCount = preview?.pageCount ?: 1

    fun update(id: Long, change: (FieldDraft) -> FieldDraft) {
        val i = fields.indexOfFirst { it.id == id }
        if (i >= 0) fields[i] = change(fields[i])
    }

    fun autoName(type: FormFieldType): String {
        val base = when (type) {
            FormFieldType.TEXT -> "Text"
            FormFieldType.MULTILINE -> "Notes"
            FormFieldType.CHECKBOX -> "Check"
            // consecutive radio taps join the most recent group; rename to start a new one
            FormFieldType.RADIO -> return fields.lastOrNull { it.type == FormFieldType.RADIO }?.name ?: "Radio1"
            FormFieldType.COMBO -> "Choice"
            FormFieldType.SIGNATURE -> "Signature"
        }
        var n = 1
        while (fields.any { it.name == "$base$n" }) n++
        return "$base$n"
    }

    fun buildSpecs(): List<FormFieldSpec> = fields.map { f ->
        FormFieldSpec(
            type = f.type,
            name = f.name,
            pageIndex = f.page,
            left = f.left,
            top = f.top,
            right = f.right,
            bottom = f.bottom,
            options = f.options.split(',').map { it.trim() }.filter { it.isNotEmpty() },
            required = f.required,
            readOnly = f.readOnly,
            fontSize = f.fontSize,
            radioValue = f.radioValue
        )
    }

    // Render the current page whenever the file or page changes
    LaunchedEffect(selectedFile?.uri, pageIndex) {
        val file = selectedFile
        preview = if (file == null) null else renderFormPage(context, file.uri, pageIndex)
    }

    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            selectedFile = FileManager.getFileInfo(context, uri)
            fields.clear()
            selectedId = null
            pageIndex = 0
            preview = null
        }
    }

    fun finish(success: Boolean, message: String, uri: Uri?) {
        resultSuccess = success
        resultMessage = message
        resultUri = uri
        if (success) {
            selectedFile = null
            fields.clear()
            selectedId = null
        }
        isProcessing = false
        showResult = true
    }

    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { saveUri ->
            val file = selectedFile ?: return@let
            val specs = buildSpecs()
            scope.launch {
                isProcessing = true
                progress = 0f
                val failMsg = context.getString(R.string.form_create_failed)
                val outcome = withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(saveUri)?.use { out ->
                        creator.createForm(context, file.uri, out, specs) { progress = it }
                    }
                }
                if (outcome == null) {
                    finish(false, context.getString(R.string.error_cannot_create_output), null)
                } else {
                    outcome.fold(
                        onSuccess = { count ->
                            finish(true, context.getString(R.string.form_create_done, count), saveUri)
                        },
                        onFailure = { finish(false, it.message ?: failMsg, null) }
                    )
                }
            }
        }
    }

    fun createWithDefaultLocation() {
        val file = selectedFile ?: return
        val specs = buildSpecs()
        scope.launch {
            isProcessing = true
            progress = 0f
            val failMsg = context.getString(R.string.form_create_failed)
            val result = withContext(Dispatchers.IO) {
                try {
                    val fileName = "${file.name.removeSuffix(".pdf")}_form.pdf"
                    val output = OutputFolderManager.createOutputStream(context, fileName)
                    if (output == null) {
                        Triple(false, context.getString(R.string.error_cannot_create_output), null)
                    } else {
                        val r = creator.createForm(context, file.uri, output.outputStream, specs) { progress = it }
                        output.outputStream.close()
                        r.fold(
                            onSuccess = { count ->
                                Triple<Boolean, String, Uri?>(
                                    true,
                                    context.getString(R.string.form_create_done, count) + "\n" +
                                        OutputFolderManager.getOutputFolderPath(context) + "/" +
                                        output.outputFile.fileName,
                                    output.outputFile.contentUri
                                )
                            },
                            onFailure = {
                                output.outputFile.file.delete()
                                Triple<Boolean, String, Uri?>(false, it.message ?: failMsg, null)
                            }
                        )
                    }
                } catch (e: Exception) {
                    Triple<Boolean, String, Uri?>(false, e.message ?: failMsg, null)
                }
            }
            finish(result.first, result.second, result.third)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.form_create_title),
                onNavigateBack = onNavigateBack
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (selectedFile == null) {
                    ExpressiveEmptyState(
                        icon = Icons.Default.DynamicForm,
                        title = stringResource(R.string.metadata_no_pdf_selected),
                        subtitle = stringResource(R.string.form_create_no_pdf_subtitle),
                        actionText = stringResource(R.string.action_open_pdf),
                        onAction = { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) },
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        FileItemCard(
                            fileName = selectedFile!!.name,
                            fileSize = selectedFile!!.formattedSize,
                            onRemove = {
                                selectedFile = null
                                fields.clear()
                                selectedId = null
                            }
                        )

                        // Field type chooser
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FormFieldType.entries.forEach { type ->
                                FilterChip(
                                    selected = activeType == type,
                                    onClick = { activeType = type },
                                    label = { Text(stringResource(typeLabel(type))) },
                                    leadingIcon = {
                                        Icon(typeIcon(type), contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.form_tap_to_place),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // Page navigation
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            IconButton(
                                onClick = { if (pageIndex > 0) { pageIndex--; selectedId = null } },
                                enabled = pageIndex > 0
                            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null) }
                            Text(
                                text = stringResource(R.string.form_page_of, pageIndex + 1, pageCount),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium
                            )
                            IconButton(
                                onClick = { if (pageIndex < pageCount - 1) { pageIndex++; selectedId = null } },
                                enabled = pageIndex < pageCount - 1
                            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) }
                        }

                        // Page canvas
                        val pv = preview
                        if (pv == null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(240.dp),
                                contentAlignment = Alignment.Center
                            ) { CircularProgressIndicator() }
                        } else {
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val density = LocalDensity.current
                                val wPx = constraints.maxWidth.toFloat()
                                val hPx = wPx * pv.bitmap.height / pv.bitmap.width
                                val pageHeightDp = with(density) { hPx.toDp() }

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(pageHeightDp)
                                        .background(Color.White)
                                        .pointerInput(pageIndex, activeType, wPx, hPx) {
                                            detectTapGestures { off ->
                                                val (dw, dh) = when (activeType) {
                                                    FormFieldType.TEXT, FormFieldType.COMBO -> 0.40f to 0.035f
                                                    FormFieldType.MULTILINE -> 0.50f to 0.10f
                                                    FormFieldType.CHECKBOX, FormFieldType.RADIO -> 0.04f to 0.04f * wPx / hPx
                                                    FormFieldType.SIGNATURE -> 0.35f to 0.07f
                                                }
                                                val l = (off.x / wPx - dw / 2).coerceIn(0f, 1f - dw)
                                                val t = (off.y / hPx - dh / 2).coerceIn(0f, 1f - dh)
                                                val id = nextId++
                                                fields.add(
                                                    FieldDraft(
                                                        id = id,
                                                        type = activeType,
                                                        page = pageIndex,
                                                        name = autoName(activeType),
                                                        left = l, top = t, right = l + dw, bottom = t + dh,
                                                        options = if (activeType == FormFieldType.COMBO) "Option 1, Option 2" else "",
                                                        radioValue = if (activeType == FormFieldType.RADIO) {
                                                            val group = autoName(FormFieldType.RADIO)
                                                            "Option ${fields.count { it.type == FormFieldType.RADIO && it.name == group } + 1}"
                                                        } else ""
                                                    )
                                                )
                                                selectedId = id
                                            }
                                        }
                                ) {
                                    Image(
                                        bitmap = pv.bitmap.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.FillBounds,
                                        modifier = Modifier.fillMaxSize()
                                    )

                                    fields.filter { it.page == pageIndex }.forEach { f ->
                                        FieldOverlay(
                                            field = f,
                                            selected = f.id == selectedId,
                                            wPx = wPx,
                                            hPx = hPx,
                                            onSelect = { selectedId = f.id },
                                            onMove = { dx, dy ->
                                                update(f.id) {
                                                    val w = it.right - it.left
                                                    val h = it.bottom - it.top
                                                    val l = (it.left + dx / wPx).coerceIn(0f, 1f - w)
                                                    val t = (it.top + dy / hPx).coerceIn(0f, 1f - h)
                                                    it.copy(left = l, top = t, right = l + w, bottom = t + h)
                                                }
                                            },
                                            onResize = { dx, dy ->
                                                update(f.id) {
                                                    val square = it.type.isSquare()
                                                    val nr = (it.right + dx / wPx).coerceIn(it.left + MIN_FIELD_FRACTION, 1f)
                                                    var nb = (it.bottom + dy / hPx).coerceIn(it.top + MIN_FIELD_FRACTION, 1f)
                                                    if (square) {
                                                        // keep checkboxes square in page space
                                                        nb = (it.top + (nr - it.left) * wPx / hPx).coerceIn(it.top + MIN_FIELD_FRACTION, 1f)
                                                    }
                                                    it.copy(right = nr, bottom = nb)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = stringResource(R.string.form_fields_count, fields.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // Properties of the selected field
                        val sel = fields.firstOrNull { it.id == selectedId }
                        if (sel != null) {
                            FieldProperties(
                                field = sel,
                                onChange = { change -> update(sel.id, change) },
                                onDelete = {
                                    fields.removeAll { it.id == sel.id }
                                    selectedId = null
                                }
                            )
                        }
                    }
                }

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
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            ExpressiveOperationProgress(
                                progress = progress,
                                message = stringResource(R.string.form_creating)
                            )
                        }
                    }
                }
            }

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
                        SaveLocationToggle(
                            useCustomLocation = useCustomLocation,
                            onUseCustomLocationChange = { useCustomLocation = it }
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        ExpressiveActionButton(
                            text = stringResource(R.string.form_create_action),
                            onClick = {
                                if (useCustomLocation) {
                                    val base = selectedFile!!.name.removeSuffix(".pdf")
                                    saveFileLauncher.safeLaunch("${base}_form.pdf", context)
                                } else {
                                    createWithDefaultLocation()
                                }
                            },
                            enabled = fields.isNotEmpty() && !isProcessing,
                            isLoading = isProcessing,
                            icon = Icons.Default.DynamicForm
                        )
                    }
                }
            }
        }
    }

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

private fun typeLabel(type: FormFieldType): Int = when (type) {
    FormFieldType.TEXT -> R.string.form_field_text
    FormFieldType.MULTILINE -> R.string.form_field_multiline
    FormFieldType.CHECKBOX -> R.string.form_field_checkbox
    FormFieldType.RADIO -> R.string.form_field_radio
    FormFieldType.COMBO -> R.string.form_field_combo
    FormFieldType.SIGNATURE -> R.string.form_field_signature
}

private fun typeIcon(type: FormFieldType) = when (type) {
    FormFieldType.TEXT -> Icons.Default.TextFields
    FormFieldType.MULTILINE -> Icons.Default.Notes
    FormFieldType.CHECKBOX -> Icons.Default.CheckBox
    FormFieldType.RADIO -> Icons.Default.RadioButtonChecked
    FormFieldType.COMBO -> Icons.Default.ArrowDropDownCircle
    FormFieldType.SIGNATURE -> Icons.Default.Draw
}

/** A placed field drawn over the page; drag to move, corner handle to resize. */
@Composable
private fun FieldOverlay(
    field: FieldDraft,
    selected: Boolean,
    wPx: Float,
    hPx: Float,
    onSelect: () -> Unit,
    onMove: (Float, Float) -> Unit,
    onResize: (Float, Float) -> Unit
) {
    val density = LocalDensity.current
    val widthDp = with(density) { ((field.right - field.left) * wPx).toDp() }
    val heightDp = with(density) { ((field.bottom - field.top) * hPx).toDp() }
    val accent = if (selected) MaterialTheme.colorScheme.primary else Color(0xFF3F51B5)

    Box(
        modifier = Modifier
            .offset { IntOffset((field.left * wPx).roundToInt(), (field.top * hPx).roundToInt()) }
            .size(widthDp, heightDp)
            .background(accent.copy(alpha = 0.18f))
            .border(if (selected) 2.dp else 1.dp, accent)
            .pointerInput(field.id) { detectTapGestures(onTap = { onSelect() }) }
            .pointerInput(field.id, wPx, hPx) {
                detectDragGestures(onDragStart = { onSelect() }) { change, drag ->
                    change.consume()
                    onMove(drag.x, drag.y)
                }
            }
    ) {
        Icon(
            typeIcon(field.type),
            contentDescription = null,
            tint = accent,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 2.dp)
                .size(minOf(14.dp, heightDp))
        )
        if (!field.type.isSquare()) {
            Text(
                text = field.name,
                color = accent,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 18.dp, end = 4.dp)
            )
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(8.dp, 8.dp)
                    .size(22.dp)
                    .background(accent, RoundedCornerShape(50))
                    .pointerInput(field.id, wPx, hPx) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            onResize(drag.x, drag.y)
                        }
                    }
            )
        }
    }
}

@Composable
private fun FieldProperties(
    field: FieldDraft,
    onChange: ((FieldDraft) -> FieldDraft) -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(typeIcon(field.type), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(typeLabel(field.type)),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(R.string.form_field_delete),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            OutlinedTextField(
                value = field.name,
                onValueChange = { v -> onChange { it.copy(name = v) } },
                label = {
                    Text(
                        stringResource(
                            if (field.type == FormFieldType.RADIO) R.string.form_field_group
                            else R.string.form_field_name
                        )
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (field.type == FormFieldType.RADIO) {
                OutlinedTextField(
                    value = field.radioValue,
                    onValueChange = { v -> onChange { it.copy(radioValue = v) } },
                    label = { Text(stringResource(R.string.form_field_value)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (field.type.hasFont()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(stringResource(R.string.form_field_fontsize))
                    Text(
                        text = if (field.fontSize <= 0f) stringResource(R.string.form_font_auto)
                        else stringResource(R.string.form_font_pt, field.fontSize.toInt()),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = field.fontSize,
                    onValueChange = { v -> onChange { it.copy(fontSize = v.roundToInt().toFloat()) } },
                    valueRange = 0f..24f,
                    steps = 23
                )
            }

            if (field.type == FormFieldType.COMBO) {
                OutlinedTextField(
                    value = field.options,
                    onValueChange = { v -> onChange { it.copy(options = v) } },
                    label = { Text(stringResource(R.string.form_field_options)) },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.form_field_required), modifier = Modifier.weight(1f))
                Switch(checked = field.required, onCheckedChange = { v -> onChange { it.copy(required = v) } })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.form_field_readonly), modifier = Modifier.weight(1f))
                Switch(checked = field.readOnly, onCheckedChange = { v -> onChange { it.copy(readOnly = v) } })
            }
        }
    }
}

/** Renders one page (and reports the page count) for placing fields on it. */
private suspend fun renderFormPage(
    context: android.content.Context,
    uri: Uri,
    pageIndex: Int
): FormPagePreview? = withContext(Dispatchers.IO) {
    var tempFile: File? = null
    var pfd: ParcelFileDescriptor? = null
    var renderer: PdfRenderer? = null
    var page: PdfRenderer.Page? = null
    try {
        val temp = File.createTempFile("form_preview_", ".pdf", context.cacheDir)
        tempFile = temp
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { output -> input.copyTo(output) }
        } ?: return@withContext null

        pfd = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
        renderer = PdfRenderer(pfd)
        if (renderer.pageCount == 0) return@withContext null

        page = renderer.openPage(pageIndex.coerceIn(0, renderer.pageCount - 1))
        val scale = minOf(2f, 1400f / page.width).coerceAtLeast(1f)
        val bitmap = Bitmap.createBitmap(
            (page.width * scale).toInt().coerceAtLeast(1),
            (page.height * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        bitmap.eraseColor(AndroidColor.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        FormPagePreview(bitmap, renderer.pageCount)
    } catch (e: Exception) {
        null
    } finally {
        try { page?.close() } catch (_: Exception) {}
        try { renderer?.close() } catch (_: Exception) {}
        try { pfd?.close() } catch (_: Exception) {}
        try { tempFile?.delete() } catch (_: Exception) {}
    }
}
