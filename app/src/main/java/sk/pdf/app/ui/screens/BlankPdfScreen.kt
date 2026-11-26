// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import sk.pdf.app.data.HistoryManager
import sk.pdf.app.data.OperationType
import sk.pdf.app.data.SafUriManager
import sk.pdf.app.domain.operations.BlankPageFormat
import sk.pdf.app.domain.operations.BlankPdfCreator
import sk.pdf.app.ui.components.CookieBadge
import java.io.File

/**
 * "Create blank PDF": choose paper size, orientation and page count, then open,
 * edit (Element Editor), share or save the empty document.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BlankPdfScreen(
    onNavigateBack: () -> Unit,
    onOpenPdfViewer: (Uri, String) -> Unit,
    onEditPdf: (Uri, String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var format by remember { mutableStateOf(BlankPageFormat.A4) }
    var landscape by remember { mutableStateOf(false) }
    var pageCountText by remember { mutableStateOf("1") }
    val defaultName = stringResource(R.string.blank_pdf_default_name)
    var fileName by remember { mutableStateOf(defaultName) }

    var isCreating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var resultFile by remember { mutableStateOf<File?>(null) }
    var resultPages by remember { mutableStateOf(0) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }

    val pageCount = pageCountText.toIntOrNull()
    val pageCountValid = pageCount != null &&
        pageCount in BlankPdfCreator.MIN_PAGES..BlankPdfCreator.MAX_PAGES

    // Strip characters that are illegal in file names on common file systems.
    fun cleanName(): String {
        val cleaned = fileName.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .removeSuffix(".pdf").removeSuffix(".PDF").trim().take(80)
        return cleaned.ifBlank { defaultName }
    }

    val saveCopyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val file = resultFile
        if (uri != null && file != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { it.copyTo(out) }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    LaunchedEffect(resultFile) {
        val file = resultFile
        preview = null
        if (file != null) {
            preview = withContext(Dispatchers.IO) {
                try {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            renderer.openPage(0).use { page ->
                                // Keep the preview small: it is just a white page.
                                val scale = 480f / page.width
                                val bmp = Bitmap.createBitmap(
                                    480, (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888
                                )
                                bmp.eraseColor(android.graphics.Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                bmp
                            }
                        }
                    }
                } catch (e: Exception) {
                    null
                }
            }
        }
    }

    /** Copies the result into persistent app storage so history / viewer can reopen it later. */
    suspend fun persist(file: File): Uri = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "converted").apply { mkdirs() }
        val copy = File(dir, "blank_${System.currentTimeMillis()}.pdf")
        file.inputStream().use { input -> copy.outputStream().use { input.copyTo(it) } }
        val uri = Uri.fromFile(copy)
        SafUriManager.addRecentFile(context, uri)
        uri
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tool_blank_pdf)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(
                shape = MaterialTheme.shapes.largeIncreased,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CookieBadge(icon = Icons.Default.NoteAdd)
                    Spacer(Modifier.width(16.dp))
                    Text(
                        text = stringResource(R.string.desc_blank_pdf),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Page size
            Text(stringResource(R.string.blank_pdf_page_size), fontWeight = FontWeight.Bold)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BlankPageFormat.entries.forEach { option ->
                    FilterChip(
                        selected = format == option,
                        onClick = { format = option },
                        label = { Text(option.label) }
                    )
                }
            }

            // Orientation
            Text(stringResource(R.string.blank_pdf_orientation), fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !landscape,
                    onClick = { landscape = false },
                    leadingIcon = { Icon(Icons.Default.CropPortrait, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text(stringResource(R.string.blank_pdf_portrait)) }
                )
                FilterChip(
                    selected = landscape,
                    onClick = { landscape = true },
                    leadingIcon = { Icon(Icons.Default.CropLandscape, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text(stringResource(R.string.blank_pdf_landscape)) }
                )
            }

            // Page count
            OutlinedTextField(
                value = pageCountText,
                onValueChange = { input -> pageCountText = input.filter { it.isDigit() }.take(3) },
                label = { Text(stringResource(R.string.blank_pdf_page_count)) },
                supportingText = {
                    Text(stringResource(R.string.blank_pdf_page_count_hint, BlankPdfCreator.MAX_PAGES))
                },
                isError = !pageCountValid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                leadingIcon = {
                    IconButton(
                        onClick = { pageCountText = ((pageCount ?: 2) - 1).coerceAtLeast(BlankPdfCreator.MIN_PAGES).toString() }
                    ) { Icon(Icons.Default.Remove, contentDescription = null) }
                },
                trailingIcon = {
                    IconButton(
                        onClick = { pageCountText = ((pageCount ?: 0) + 1).coerceAtMost(BlankPdfCreator.MAX_PAGES).toString() }
                    ) { Icon(Icons.Default.Add, contentDescription = null) }
                },
                modifier = Modifier.fillMaxWidth()
            )

            // File name
            OutlinedTextField(
                value = fileName,
                onValueChange = { fileName = it.take(80) },
                label = { Text(stringResource(R.string.blank_pdf_file_name)) },
                suffix = { Text(".pdf") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = {
                    val count = pageCount ?: return@Button
                    scope.launch {
                        isCreating = true
                        error = null
                        resultFile = null
                        val out = File(context.cacheDir, "${cleanName()}.pdf")
                        BlankPdfCreator.create(context, out, format, landscape, count).fold(
                            onSuccess = { pages ->
                                resultFile = out
                                resultPages = pages
                                HistoryManager.recordSuccess(
                                    context = context,
                                    operationType = OperationType.BLANK_PDF,
                                    inputFileName = null,
                                    outputFileName = out.name,
                                    details = context.getString(
                                        R.string.blank_pdf_details, pages, format.label,
                                        context.getString(
                                            if (landscape) R.string.blank_pdf_landscape else R.string.blank_pdf_portrait
                                        )
                                    )
                                )
                            },
                            onFailure = {
                                error = it.localizedMessage ?: context.getString(R.string.blank_pdf_failed)
                            }
                        )
                        isCreating = false
                    }
                },
                enabled = pageCountValid && !isCreating,
                shapes = ButtonDefaults.shapes(),
                contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight),
                modifier = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.MediumContainerHeight)
            ) {
                if (isCreating) {
                    LoadingIndicator(color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.blank_pdf_creating))
                } else {
                    Icon(Icons.Default.NoteAdd, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.blank_pdf_create))
                }
            }

            error?.let {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(it, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(16.dp))
                }
            }

            val result = resultFile
            if (result != null) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        preview?.let { bmp ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier
                                    .heightIn(max = 280.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.White)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
                            )
                        } ?: LoadingIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text(
                            stringResource(R.string.blank_pdf_done, resultPages),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    scope.launch { onOpenPdfViewer(persist(result), result.name) }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.OpenInNew, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.doc_open_pdf))
                            }
                            FilledTonalButton(
                                onClick = {
                                    scope.launch { onEditPdf(persist(result), result.name) }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.blank_pdf_edit))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    try {
                                        val shareUri = FileProvider.getUriForFile(
                                            context, "${context.packageName}.provider", result
                                        )
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/pdf"
                                            putExtra(Intent.EXTRA_STREAM, shareUri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(
                                            Intent.createChooser(intent, context.getString(R.string.doc_share))
                                        )
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.doc_share))
                            }
                            OutlinedButton(
                                onClick = { saveCopyLauncher.launch(result.name) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.Save, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.doc_save_copy))
                            }
                        }
                    }
                }
            }
        }
    }
}
