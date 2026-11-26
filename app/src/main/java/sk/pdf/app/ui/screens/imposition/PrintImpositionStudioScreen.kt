// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens.imposition

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import sk.pdf.app.domain.imposition.*
import sk.pdf.app.ui.components.ExpressiveActionButton
import sk.pdf.app.ui.components.ResultDialog
import androidx.compose.ui.res.stringResource
import sk.pdf.app.R
import androidx.annotation.StringRes

data class ImpositionModeMeta(
    val mode: ImpositionToolMode,
    val icon: String,
    @StringRes val titleRes: Int,
    @StringRes val descRes: Int
)

val impositionModes = listOf(
    ImpositionModeMeta(ImpositionToolMode.BOOKLET, "📖", R.string.imp_mode_booklet, R.string.imp_mode_booklet_desc),
    ImpositionModeMeta(ImpositionToolMode.N_UP, "🔲", R.string.imp_mode_nup, R.string.imp_mode_nup_desc),
    ImpositionModeMeta(ImpositionToolMode.CARDS, "🃏", R.string.imp_mode_cards, R.string.imp_mode_cards_desc),
    ImpositionModeMeta(ImpositionToolMode.CROP_RESIZE, "✂️", R.string.imp_mode_crop, R.string.imp_mode_crop_desc),
    ImpositionModeMeta(ImpositionToolMode.BLEED_GENERATOR, "🩸", R.string.imp_mode_bleed, R.string.imp_mode_bleed_desc),
    ImpositionModeMeta(ImpositionToolMode.REGISTRATION_MARKS, "🎯", R.string.imp_mode_reg, R.string.imp_mode_reg_desc),
    ImpositionModeMeta(ImpositionToolMode.ZINE, "📰", R.string.imp_mode_zine, R.string.imp_mode_zine_desc)
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PrintImpositionStudioScreen(
    onBack: () -> Unit = {},
    viewModel: PrintImpositionViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.setSelectedFile(uri, uri.lastPathSegment ?: "document.pdf")
        }
    }

    var isModeMenuExpanded by remember { mutableStateOf(false) }
    var isPaperPresetMenuExpanded by remember { mutableStateOf(false) }

    val currentModeMeta = impositionModes.firstOrNull { it.mode == uiState.config.mode } ?: impositionModes[0]

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.print_imposition_studio),
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )
                        if (uiState.fileName.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.file_pages_line, uiState.fileName, uiState.pageCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    FilledTonalButton(
                        onClick = { pdfPickerLauncher.launch("application/pdf") },
                        shapes = ButtonDefaults.shapes(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_open_pdf), fontSize = 12.sp)
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
            ) {
                ExpressiveActionButton(
                    text = when {
                        uiState.isExporting -> stringResource(R.string.exporting_imposed_pdf)
                        uiState.fileUri != null -> stringResource(R.string.export_imposed_pdf_sheets, uiState.calculatedSheets.size)
                        else -> stringResource(R.string.select_a_pdf_to_export)
                    },
                    onClick = { viewModel.exportImposedPdf() },
                    icon = Icons.Default.Download,
                    enabled = uiState.fileUri != null,
                    isLoading = uiState.isExporting,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Unified Mode Selector Dropdown Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isModeMenuExpanded = true },
                shape = MaterialTheme.shapes.largeIncreased,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(currentModeMeta.icon, fontSize = 22.sp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.imposition_mode),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(currentModeMeta.titleRes),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(currentModeMeta.descRes),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        Icon(
                            Icons.Default.ArrowDropDown,
                            contentDescription = stringResource(R.string.select_mode),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    DropdownMenu(
                        expanded = isModeMenuExpanded,
                        onDismissRequest = { isModeMenuExpanded = false },
                        modifier = Modifier.fillMaxWidth(0.9f)
                    ) {
                        impositionModes.forEach { meta ->
                            val isSelected = meta.mode == uiState.config.mode
                            DropdownMenuItem(
                                leadingIcon = { Text(meta.icon, fontSize = 18.sp) },
                                text = {
                                    Column {
                                        Text(stringResource(meta.titleRes), fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium)
                                        Text(stringResource(meta.descRes), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                },
                                trailingIcon = {
                                    if (isSelected) {
                                        Icon(Icons.Default.Check, contentDescription = stringResource(R.string.cd_selected), tint = MaterialTheme.colorScheme.primary)
                                    }
                                },
                                onClick = {
                                    isModeMenuExpanded = false
                                    viewModel.updateConfig { it.copy(mode = meta.mode) }
                                }
                            )
                        }
                    }
                }
            }

            // 2. Interactive Live Preview Viewport
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp),
                shape = MaterialTheme.shapes.extraLargeIncreased,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (uiState.fileUri != null) {
                        InteractivePreviewEngine(
                            fileUri = uiState.fileUri,
                            sheetLayouts = uiState.calculatedSheets,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text("📄", fontSize = 42.sp)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.compress_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.open_a_pdf_to_see),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(
                                onClick = { pdfPickerLauncher.launch("application/pdf") },
                                shapes = ButtonDefaults.shapes()
                            ) {
                                Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                Text(stringResource(R.string.choose_pdf_file))
                            }
                        }
                    }

                    if (uiState.isExporting) {
                        Card(
                            shape = MaterialTheme.shapes.extraLargeIncreased,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                            modifier = Modifier.align(Alignment.Center)
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                ContainedLoadingIndicator(modifier = Modifier.size(64.dp))
                                Spacer(Modifier.height(12.dp))
                                Text(uiState.exportProgressMessage, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }

            // 3. Imposition Controls Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLargeIncreased,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.imp_config_title, stringResource(currentModeMeta.titleRes)),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    // Target Paper Size Selection
                    Column {
                        Text(
                            text = stringResource(R.string.target_sheet_paper_size),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { isPaperPresetMenuExpanded = true },
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        stringResource(uiState.config.targetPaperSize.preset.displayNameRes),
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
                                }
                            }

                            DropdownMenu(
                                expanded = isPaperPresetMenuExpanded,
                                onDismissRequest = { isPaperPresetMenuExpanded = false },
                                modifier = Modifier.fillMaxWidth(0.85f)
                            ) {
                                PaperPreset.entries.forEach { preset ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(preset.displayNameRes)) },
                                        trailingIcon = {
                                            if (uiState.config.targetPaperSize.preset == preset) {
                                                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            }
                                        },
                                        onClick = {
                                            isPaperPresetMenuExpanded = false
                                            viewModel.updateConfig { cfg ->
                                                cfg.copy(targetPaperSize = cfg.targetPaperSize.copy(preset = preset))
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Landscape Toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(stringResource(R.string.landscape_orientation), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text(
                                if (uiState.config.isLandscape) stringResource(R.string.horizontal_sheet_alignment) else stringResource(R.string.vertical_sheet_alignment),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = uiState.config.isLandscape,
                            onCheckedChange = { isLand ->
                                viewModel.updateConfig { it.copy(isLandscape = isLand) }
                            }
                        )
                    }

                    Divider()

                    // Mode-specific configuration parameters
                    when (uiState.config.mode) {
                        ImpositionToolMode.BOOKLET -> {
                            Text(stringResource(R.string.binding_direction), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            BindingDirection.entries.forEach { dir ->
                                val isSelected = uiState.config.bindingDirection == dir
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { viewModel.updateConfig { it.copy(bindingDirection = dir) } }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = isSelected,
                                        onClick = { viewModel.updateConfig { it.copy(bindingDirection = dir) } }
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Column {
                                        Text(stringResource(dir.displayNameRes), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                        Text(stringResource(dir.descRes), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }

                        ImpositionToolMode.N_UP, ImpositionToolMode.CARDS -> {
                            Text(stringResource(R.string.grid_columns_rows), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OutlinedTextField(
                                    value = uiState.config.gridCols.toString(),
                                    onValueChange = {
                                        val c = it.toIntOrNull() ?: 1
                                        viewModel.updateConfig { cfg -> cfg.copy(gridCols = maxOf(1, c)) }
                                    },
                                    label = { Text(stringResource(R.string.columns)) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                OutlinedTextField(
                                    value = uiState.config.gridRows.toString(),
                                    onValueChange = {
                                        val r = it.toIntOrNull() ?: 1
                                        viewModel.updateConfig { cfg -> cfg.copy(gridRows = maxOf(1, r)) }
                                    },
                                    label = { Text(stringResource(R.string.rows)) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    shape = RoundedCornerShape(10.dp)
                                )
                            }
                            Text(
                                stringResource(R.string.total_pages_per_sheet, uiState.config.gridCols * uiState.config.gridRows),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        ImpositionToolMode.CROP_RESIZE -> {
                            Text(stringResource(R.string.page_fit_mode), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            FitMode.entries.forEach { fit ->
                                val isSelected = uiState.config.fitMode == fit
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { viewModel.updateConfig { it.copy(fitMode = fit) } }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = isSelected,
                                        onClick = { viewModel.updateConfig { it.copy(fitMode = fit) } }
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(fit.displayNameRes), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }

                        ImpositionToolMode.BLEED_GENERATOR, ImpositionToolMode.REGISTRATION_MARKS -> {
                            Text(stringResource(R.string.bleed_mark_boundaries), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            OutlinedTextField(
                                value = uiState.config.bleedMm.toString(),
                                onValueChange = {
                                    val b = it.toFloatOrNull() ?: 3f
                                    viewModel.updateConfig { cfg -> cfg.copy(bleedMm = b) }
                                },
                                label = { Text(stringResource(R.string.bleed_margin_mm)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = uiState.config.showCropMarks,
                                    onCheckedChange = { show -> viewModel.updateConfig { it.copy(showCropMarks = show) } }
                                )
                                Text(stringResource(R.string.show_printer_crop_marks_corner), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = uiState.config.showRegistrationTargets,
                                    onCheckedChange = { show -> viewModel.updateConfig { it.copy(showRegistrationTargets = show) } }
                                )
                                Text(stringResource(R.string.show_registration_crosshairs_targets), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }

                        ImpositionToolMode.ZINE -> {
                            Text(stringResource(R.string.zine_publication_type), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            ZineType.entries.forEach { zine ->
                                val isSelected = uiState.config.zineType == zine
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { viewModel.updateConfig { it.copy(zineType = zine) } }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = isSelected,
                                        onClick = { viewModel.updateConfig { it.copy(zineType = zine) } }
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Column {
                                        Text(stringResource(zine.displayNameRes), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                        Text(stringResource(zine.descRes), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    // Error Alert Dialog
    if (uiState.errorMessage != null) {
        AlertDialog(
            onDismissRequest = { viewModel.clearExportResult() },
            title = { Text(stringResource(R.string.export_issue), fontWeight = FontWeight.Bold) },
            text = { Text(uiState.errorMessage ?: stringResource(R.string.an_unexpected_error_occurred)) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearExportResult() }) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }

    // Export Success Dialog
    if (uiState.exportedUri != null) {
        ResultDialog(
            isSuccess = true,
            title = stringResource(R.string.export_complete),
            message = stringResource(R.string.imposed_pdf_successfully_saved_to, uiState.exportedName ?: uiState.exportedFile?.name ?: ""),
            onDismiss = { viewModel.clearExportResult() },
            onAction = {
                val uri = uiState.exportedUri
                if (uri != null) {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/pdf")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Open Imposed PDF"))
                }
                viewModel.clearExportResult()
            },
            actionText = stringResource(R.string.action_open)
        )
    }
}
