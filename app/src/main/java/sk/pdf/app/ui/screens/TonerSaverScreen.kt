// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InvertColors
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sk.pdf.app.R
import sk.pdf.app.data.FileManager
import sk.pdf.app.domain.operations.PdfTonerSaver
import sk.pdf.app.domain.operations.TonerConfig
import sk.pdf.app.domain.operations.TonerMode
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.safeLaunch

data class TonerSaverUiState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val sourceSize: Long = 0L,
    val mode: TonerMode = TonerMode.GRAYSCALE,
    val dpi: Int = 150,
    val lighten: Boolean = false,
    val isProcessing: Boolean = false,
    val progress: Float = 0f,
    val isComplete: Boolean = false,
    val error: String? = null,
    val pagesConverted: Int = 0,
    val resultSize: Long = 0L,
    val resultUri: Uri? = null
)

class TonerSaverViewModel : ViewModel() {
    private val _state = MutableStateFlow(TonerSaverUiState())
    val state: StateFlow<TonerSaverUiState> = _state.asStateFlow()

    fun setSource(uri: Uri, name: String, size: Long) {
        _state.value = _state.value.copy(
            sourceUri = uri,
            sourceName = name,
            sourceSize = size,
            isComplete = false,
            error = null,
            resultUri = null
        )
    }

    fun setMode(mode: TonerMode) {
        _state.value = _state.value.copy(mode = mode)
    }

    fun setDpi(dpi: Int) {
        _state.value = _state.value.copy(dpi = dpi)
    }

    fun setLighten(lighten: Boolean) {
        _state.value = _state.value.copy(lighten = lighten)
    }

    fun convert(context: Context, outputUri: Uri) {
        val current = _state.value
        if (current.isProcessing) return
        val sourceUri = current.sourceUri ?: return
        val appContext = context.applicationContext

        viewModelScope.launch {
            _state.value = _state.value.copy(
                isProcessing = true,
                progress = 0f,
                error = null,
                isComplete = false
            )

            val result = PdfTonerSaver().convert(
                context = appContext,
                inputUri = sourceUri,
                outputUri = outputUri,
                config = TonerConfig(
                    mode = current.mode,
                    dpi = current.dpi,
                    lighten = current.lighten
                ),
                onProgress = { value -> _state.value = _state.value.copy(progress = value) }
            )

            result.fold(
                onSuccess = { pages ->
                    val size = kotlinx.coroutines.withContext(Dispatchers.IO) {
                        FileManager.getFileInfo(appContext, outputUri)?.size ?: 0L
                    }
                    _state.value = _state.value.copy(
                        isProcessing = false,
                        isComplete = true,
                        pagesConverted = pages,
                        resultSize = size,
                        resultUri = outputUri
                    )
                },
                onFailure = { e ->
                    _state.value = _state.value.copy(
                        isProcessing = false,
                        isComplete = false,
                        error = e.message ?: e.toString()
                    )
                }
            )
        }
    }

    fun reset() {
        _state.value = TonerSaverUiState()
    }
}

/** "Save toner": converts a PDF to grayscale or black and white. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TonerSaverScreen(
    onNavigateBack: () -> Unit,
    viewModel: TonerSaverViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        sk.pdf.app.util.PendingToolInput.take()?.let { (pUri, _) ->
            val info = FileManager.getFileInfo(context, pUri)
            viewModel.setSource(
                uri = pUri,
                name = info?.name ?: context.getString(R.string.selected_pdf),
                size = info?.size ?: 0L
            )
        }
    }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            val info = FileManager.getFileInfo(context, it)
            viewModel.setSource(
                uri = it,
                name = info?.name ?: context.getString(R.string.selected_pdf),
                size = info?.size ?: 0L
            )
        }
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { viewModel.convert(context, it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tool_save_toner)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.Default.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                }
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
            // Info / warning card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.toner_info),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            // Source PDF
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.source_pdf),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    if (state.sourceUri != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.PictureAsPdf,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = state.sourceName,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                if (state.sourceSize > 0) {
                                    Text(
                                        text = FileManager.formatFileSize(state.sourceSize),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            IconButton(
                                onClick = { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) }
                            ) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = stringResource(R.string.action_change)
                                )
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = { pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.FileOpen, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.action_select_pdf))
                        }
                    }
                }
            }

            // Mode
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.toner_mode_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    TonerModeRow(
                        selected = state.mode == TonerMode.GRAYSCALE,
                        title = stringResource(R.string.toner_mode_grayscale),
                        description = stringResource(R.string.toner_mode_grayscale_desc),
                        onClick = { viewModel.setMode(TonerMode.GRAYSCALE) }
                    )
                    TonerModeRow(
                        selected = state.mode == TonerMode.BLACK_WHITE,
                        title = stringResource(R.string.toner_mode_bw),
                        description = stringResource(R.string.toner_mode_bw_desc),
                        onClick = { viewModel.setMode(TonerMode.BLACK_WHITE) }
                    )
                }
            }

            // Quality + lighten
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.toner_quality_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(100, 150, 200, 300).forEach { value ->
                            FilterChip(
                                selected = state.dpi == value,
                                onClick = { viewModel.setDpi(value) },
                                label = { Text(stringResource(R.string.toner_dpi_value, value)) }
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.toner_quality_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.toner_lighten),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                stringResource(R.string.toner_lighten_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.lighten,
                            onCheckedChange = { viewModel.setLighten(it) }
                        )
                    }
                }
            }

            // Progress
            AnimatedVisibility(visible = state.isProcessing) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.toner_progress, (state.progress * 100).toInt()))
                        LinearProgressIndicator(
                            progress = { state.progress },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // Success
            AnimatedVisibility(visible = state.isComplete && !state.isProcessing) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.toner_done),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                stringResource(R.string.toner_pages_converted, state.pagesConverted),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (state.sourceSize > 0 && state.resultSize > 0) {
                                Text(
                                    stringResource(
                                        R.string.toner_size_compare,
                                        FileManager.formatFileSize(state.sourceSize),
                                        FileManager.formatFileSize(state.resultSize)
                                    ),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                        state.resultUri?.let { uri ->
                            FilledTonalButton(
                                onClick = { scope.launch(Dispatchers.IO) { FileOpener.openPdf(context, uri) } }
                            ) {
                                Icon(
                                    Icons.Default.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.action_open))
                            }
                        }
                    }
                }
            }

            // Error
            state.error?.let { error ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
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

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = {
                    val base = state.sourceName.substringBeforeLast('.', state.sourceName)
                        .ifBlank { "document" }
                    saveDocumentLauncher.safeLaunch("${base}_toner.pdf", context)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = state.sourceUri != null && !state.isProcessing
            ) {
                Icon(Icons.Default.InvertColors, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.toner_button_convert))
            }

            if (state.isComplete) {
                OutlinedButton(
                    onClick = { viewModel.reset() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.toner_another))
                }
            }
        }
    }
}

@Composable
private fun TonerModeRow(
    selected: Boolean,
    title: String,
    description: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
