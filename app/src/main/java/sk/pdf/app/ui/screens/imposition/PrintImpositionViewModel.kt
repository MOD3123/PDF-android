// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens.imposition

import android.app.Application
import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import sk.pdf.app.domain.imposition.*
import sk.pdf.app.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import sk.pdf.app.util.AppStrings
import sk.pdf.app.R

data class ImpositionUiState(
    val fileUri: Uri? = null,
    val fileName: String = "",
    val pageCount: Int = 0,
    val sourceWidthPt: Float = 595.28f,
    val sourceHeightPt: Float = 841.89f,
    val config: ImpositionConfig = ImpositionConfig(),
    val calculatedSheets: List<SheetLayout> = emptyList(),
    val isExporting: Boolean = false,
    val exportProgressMessage: String = "",
    val exportedFile: File? = null,
    val exportedUri: Uri? = null,
    val exportedName: String? = null,
    val errorMessage: String? = null
)

class PrintImpositionViewModel(application: Application) : AndroidViewModel(application) {

    private val context: Context get() = getApplication<Application>().applicationContext

    private val _uiState = MutableStateFlow(ImpositionUiState())
    val uiState: StateFlow<ImpositionUiState> = _uiState.asStateFlow()

    fun setSelectedFile(uri: Uri, name: String) {
        viewModelScope.launch {
            try {
                var count = 0
                var width = 595.28f
                var height = 841.89f

                withContext(Dispatchers.IO) {
                    val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                    pfd?.use { descriptor ->
                        val renderer = PdfRenderer(descriptor)
                        count = renderer.pageCount
                        if (count > 0) {
                            val firstPage = renderer.openPage(0)
                            width = firstPage.width.toFloat()
                            height = firstPage.height.toFloat()
                            firstPage.close()
                        }
                        renderer.close()
                    }
                }

                _uiState.update { state ->
                    val updatedState = state.copy(
                        fileUri = uri,
                        fileName = name,
                        pageCount = count,
                        sourceWidthPt = width,
                        sourceHeightPt = height,
                        errorMessage = null
                    )
                    val sheets = ImpositionEngine.calculateLayout(
                        pageCount = count,
                        sourceWidthPt = width,
                        sourceHeightPt = height,
                        config = updatedState.config
                    )
                    updatedState.copy(calculatedSheets = sheets)
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = AppStrings.get(R.string.err_failed_to_load_pdf_metadata, e.message)) }
            }
        }
    }

    fun updateConfig(update: (ImpositionConfig) -> ImpositionConfig) {
        _uiState.update { state ->
            val newConfig = update(state.config)
            val sheets = ImpositionEngine.calculateLayout(
                pageCount = state.pageCount,
                sourceWidthPt = state.sourceWidthPt,
                sourceHeightPt = state.sourceHeightPt,
                config = newConfig
            )
            state.copy(config = newConfig, calculatedSheets = sheets)
        }
    }

    fun exportImposedPdf() {
        val state = _uiState.value
        val uri = state.fileUri ?: return
        if (state.calculatedSheets.isEmpty()) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true, exportProgressMessage = AppStrings.get(R.string.err_generating_imposed_pdf_sheets), errorMessage = null) }
            try {
                val outName = "Imposed_${state.fileName.ifBlank { "document.pdf" }}"
                val finalName = if (outName.endsWith(".pdf")) outName else "$outName.pdf"

                val tempOut = File(context.cacheDir, "imposed_temp_${System.currentTimeMillis()}.pdf")
                val exported = ImpositionPdfExporter.exportImposedPdf(
                    context = context,
                    inputUri = uri,
                    sheetLayouts = state.calculatedSheets,
                    outputFile = tempOut
                )

                // Publish: MediaStore on Android 10+ (scoped storage blocks
                // direct file creation in Documents), direct file below Q.
                var publishedUri: Uri? = null
                var publishedFile: File? = null
                var publishedName: String? = null
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val published = OutputFolderManager.publishFileToPublicFolder(
                        context, tempOut, finalName
                    ) ?: throw IllegalStateException("Could not save output file in the PDF folder")
                    publishedUri = published.first
                    publishedName = published.second
                } else {
                    val outputFileResult = OutputFolderManager.createOutputFile(context, finalName)
                        ?: throw IllegalStateException("Could not create output file in the PDF folder")
                    // Copy to public folder
                    tempOut.inputStream().use { input ->
                        outputFileResult.file.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    publishedUri = outputFileResult.contentUri
                    publishedFile = outputFileResult.file
                    publishedName = outputFileResult.fileName
                }
                tempOut.delete()

                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportedFile = publishedFile,
                        exportedUri = publishedUri,
                        exportedName = publishedName,
                        exportProgressMessage = AppStrings.get(R.string.err_export_complete)
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        errorMessage = AppStrings.get(R.string.err_export_failed, e.message)
                    )
                }
            }
        }
    }

    fun clearExportResult() {
        _uiState.update {
            it.copy(
                exportedFile = null,
                exportedUri = null,
                exportedName = null,
                errorMessage = null
            )
        }
    }
}
