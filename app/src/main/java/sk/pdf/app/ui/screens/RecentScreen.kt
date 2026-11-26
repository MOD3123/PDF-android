// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens
import sk.pdf.app.util.safeLaunch

import androidx.compose.ui.res.stringResource
import sk.pdf.app.R

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextAlign
import android.text.format.DateUtils
import sk.pdf.app.ui.theme.ExpressiveMotion
import sk.pdf.app.ui.theme.ExpressiveScope
import sk.pdf.app.ui.theme.expressiveIconShape
import sk.pdf.app.ui.theme.ExpressiveShapes
import sk.pdf.app.ui.theme.ExpressiveTone
import sk.pdf.app.ui.theme.expressiveTone
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.PersistedFile
import sk.pdf.app.data.SafUriManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

/**
 * File type filter options.
 */
enum class FileFilter(val titleRes: Int, val icon: ImageVector) {
    ALL(R.string.files_filter_all, Icons.Default.Folder),
    PDF(R.string.files_filter_pdf, Icons.Default.PictureAsPdf),
    DOCS(R.string.files_filter_docs, Icons.Default.Description)
}

/**
 * Recent Screen - list of recently opened documents (own bottom-navigation tab).
 * Purpose: quick access to files the user opened before, NOT tools.
 * 
 * Features:
 * - Recent files list (PDF, Images)
 * - Open Document button using SAF (ACTION_OPEN_DOCUMENT)
 * - System file picker with persistent URI permissions
 * - Simple filters (PDF / Image)
 * 
 * IMPORTANT: This screen uses SafUriManager for proper SAF compliance.
 * All files are stored as URI strings, NOT file paths.
 * This ensures proper scoped storage compliance on Android 10+.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RecentScreen(
    onOpenPdfViewer: (Uri, String) -> Unit = { _, _ -> },
    onOpenDocViewer: (Uri, String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedFilter by remember { mutableStateOf(FileFilter.ALL) }
    var recentFiles by remember { mutableStateOf<List<PersistedFile>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }

    fun isWordFile(name: String, mimeType: String?): Boolean {
        return mimeType == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ||
            mimeType == "application/msword" ||
            name.endsWith(".docx", true) || name.endsWith(".doc", true)
    }
    
    /**
     * Copy content URI to app cache for reliable access.
     * This is critical for in-app picker URIs that lose permission quickly.
     */
    suspend fun copyUriToCache(context: Context, uri: Uri, fileName: String? = null): android.net.Uri? = withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val cacheDir = File(context.cacheDir, "viewer_cache")
            if (!cacheDir.exists()) cacheDir.mkdirs()

            val ext = fileName?.substringAfterLast('.', "")?.lowercase()
                ?.takeIf { it == "pdf" || it == "docx" || it == "doc" } ?: "pdf"
            val prefix = if (ext == "pdf") "pdf" else "doc"
            val tempFile = File(cacheDir, "${prefix}_${System.currentTimeMillis()}.$ext")
            
            // Try to copy the file
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext null
            
            // Return file:// URI for direct file access
            android.net.Uri.fromFile(tempFile)
        } catch (e: Exception) {
            android.util.Log.e("FilesScreen", "Failed to copy URI to cache", e)
            null
        }
    }
    
    // Load recent files from SafUriManager
    LaunchedEffect(Unit) {
        isLoading = true
        recentFiles = SafUriManager.loadRecentFiles(context)
        isLoading = false
    }
    
    // Filter files based on selection
    val filteredFiles = remember(recentFiles, selectedFilter) {
        when (selectedFilter) {
            FileFilter.ALL -> recentFiles
            FileFilter.PDF -> recentFiles.filter { it.mimeType == "application/pdf" }
            FileFilter.DOCS -> recentFiles.filter { isWordFile(it.name, it.mimeType) }
        }
    }
    
    // Open a recent entry. Logic unchanged from the previous design.
    fun openRecent(file: PersistedFile) {
        scope.launch {
            val uri = file.toUri()
            if (uri != null) {
                // Update last accessed time
                SafUriManager.updateLastAccessed(context, file.uriString)

                // CRITICAL: Copy to cache before opening to avoid permission expiration
                val cachedUri = copyUriToCache(context, uri, file.name)
                if (cachedUri == null) {
                    // Source is gone (e.g. cleared cache copy):
                    // opening it would only show a parse-error
                    // screen, so explain instead.
                    Toast.makeText(
                        context,
                        context.getString(R.string.doc_access_expired),
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                // Route by actual content: some older entries were cached
                // under a .pdf name while holding Word bytes (or vice
                // versa), which used to land in the wrong viewer.
                val displayName = file.name.substringBeforeLast('.')
                when (sniffFileKind(cachedUri)) {
                    FileKind.PDF -> onOpenPdfViewer(cachedUri, displayName)
                    FileKind.WORD -> onOpenDocViewer(cachedUri, file.name)
                    FileKind.UNKNOWN -> {
                        if (file.mimeType == "application/pdf") {
                            onOpenPdfViewer(cachedUri, displayName)
                        } else if (isWordFile(file.name, file.mimeType)) {
                            onOpenDocViewer(cachedUri, file.name)
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.doc_access_expired),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        }
    }

    ExpressiveScope {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            // Headline + supporting text + clear action
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.files_recent_title),
                        style = MaterialTheme.typography.displaySmallEmphasized,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (recentFiles.isNotEmpty()) {
                    FilledTonalIconButton(
                        onClick = { showClearHistoryDialog = true },
                        shapes = IconButtonDefaults.shapes()
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = stringResource(R.string.history_clear_all)
                        )
                    }
                }
            }

            // Connected filter group
            ConnectedFilterGroup(
                selected = selectedFilter,
                onSelect = { selectedFilter = it }
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    LoadingIndicator()
                }
            } else if (filteredFiles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    EmptyRecentState()
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    // Items are visually grouped: tiny gaps + small inner corners
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
                ) {
                    itemsIndexed(filteredFiles, key = { _, f -> f.uriString }) { index, file ->
                        RecentFileItem(
                            file = file,
                            index = index,
                            count = filteredFiles.size,
                            onClick = { openRecent(file) }
                        )
                    }
                }
            }
        }

        // Clear History Dialog
        if (showClearHistoryDialog) {
            AlertDialog(
                onDismissRequest = { showClearHistoryDialog = false },
                shape = ExpressiveShapes.ContainerLarge,
                icon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
                title = { Text(stringResource(R.string.files_clear_dialog_title)) },
                text = {
                    Text(stringResource(R.string.files_clear_dialog_message))
                },
                confirmButton = {
                    Button(
                        shapes = ButtonDefaults.shapes(),
                        onClick = {
                            scope.launch {
                                SafUriManager.clearAllRecentFiles(context)
                                recentFiles = emptyList()
                                showClearHistoryDialog = false
                            }
                        }
                    ) {
                        Text(stringResource(R.string.action_clear))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showClearHistoryDialog = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }
    }
}

private enum class FileKind { PDF, WORD, UNKNOWN }

private fun sniffFileKind(uri: android.net.Uri): FileKind {
    return try {
        val path = uri.path ?: return FileKind.UNKNOWN
        val file = File(path)
        if (!file.exists()) return FileKind.UNKNOWN
        FileInputStream(file).use { input ->
            val header = ByteArray(5)
            val read = input.read(header)
            if (read < 4) return FileKind.UNKNOWN
            if (header[0] == '%'.code.toByte() && header[1] == 'P'.code.toByte() &&
                header[2] == 'D'.code.toByte() && header[3] == 'F'.code.toByte()
            ) {
                return FileKind.PDF
            }
            if (header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()) {
                return FileKind.WORD
            }
            if (read >= 4 && header[0] == 0xD0.toByte() && header[1] == 0xCF.toByte() &&
                header[2] == 0x11.toByte() && header[3] == 0xE0.toByte()
            ) {
                return FileKind.WORD
            }
            FileKind.UNKNOWN
        }
    } catch (_: Exception) {
        FileKind.UNKNOWN
    }
}

/**
 * Official connected button group: leading / middle / trailing shapes, the checked segment
 * becomes a fully rounded pill and morphs while pressed.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConnectedFilterGroup(
    selected: FileFilter,
    onSelect: (FileFilter) -> Unit
) {
    val entries = FileFilter.entries
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
    ) {
        entries.forEachIndexed { index, filter ->
            ToggleButton(
                checked = filter == selected,
                onCheckedChange = { if (it) onSelect(filter) },
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.RadioButton },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    entries.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                }
            ) {
                Icon(
                    imageVector = filter.icon,
                    contentDescription = null,
                    modifier = Modifier.size(ToggleButtonDefaults.IconSize)
                )
                Spacer(modifier = Modifier.size(ToggleButtonDefaults.IconSpacing))
                Text(
                    text = stringResource(filter.titleRes),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun EmptyRecentState() {
    val tone = expressiveTone(1)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(32.dp)
    ) {
        Box(
            modifier = Modifier
                .size(120.dp)
                .clip(expressiveIconShape(1))
                .background(tone.container),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.FolderOpen,
                contentDescription = null,
                tint = tone.onContainer,
                modifier = Modifier.size(56.dp)
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.files_empty_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.files_empty_desc),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Official expressive segmented list item: the group gets large outer corners, small inner
 * corners, and every item morphs while pressed.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RecentFileItem(
    file: PersistedFile,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    val tone = fileTone(file.mimeType)
    val extension = file.name.substringAfterLast('.', "").uppercase().take(5)
    val iconShape = expressiveIconShape(
        when {
            file.mimeType == "application/pdf" -> 0
            isWordFileName(file) -> 2
            else -> 1
        }
    )

    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(iconShape)
                    .background(tone.container),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = getFileIcon(file.mimeType),
                    contentDescription = null,
                    tint = tone.onContainer,
                    modifier = Modifier.size(26.dp)
                )
            }
        },
        supportingContent = {
            Text(
                text = "${FileManager.formatFileSize(file.size)} • ${formatDate(file.lastAccessed)}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        trailingContent = if (extension.isNotEmpty()) {
            {
                Surface(
                    shape = CircleShape,
                    color = tone.container,
                    contentColor = tone.onContainer
                ) {
                    Text(
                        text = extension,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        } else null
    ) {
        Text(
            text = file.name.substringBeforeLast('.'),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun isWordFileName(file: PersistedFile): Boolean =
    file.mimeType.contains("word") || file.mimeType.contains("document") ||
        file.name.endsWith(".docx", true) || file.name.endsWith(".doc", true)

@Composable
private fun fileTone(mimeType: String): ExpressiveTone {
    val c = MaterialTheme.colorScheme
    return when {
        mimeType == "application/pdf" ->
            ExpressiveTone(c.errorContainer, c.onErrorContainer, c.error, c.onError)
        mimeType.startsWith("image/") -> expressiveTone(1)
        mimeType.contains("word") || mimeType.contains("document") -> expressiveTone(0)
        else -> expressiveTone(2)
    }
}

private fun getFileIcon(mimeType: String): ImageVector {
    return when {
        mimeType == "application/pdf" -> Icons.Default.PictureAsPdf
        mimeType.startsWith("image/") -> Icons.Default.Photo
        mimeType.contains("word") || mimeType.contains("document") -> Icons.Default.Description
        mimeType.contains("excel") || mimeType.contains("spreadsheet") -> Icons.Default.TableView
        mimeType.contains("powerpoint") || mimeType.contains("presentation") -> Icons.Default.Slideshow
        else -> Icons.Default.InsertDriveFile
    }
}

/** Localized relative date ("Today", "Yesterday", "3 days ago", then absolute). */
private fun formatDate(timestamp: Long): String {
    return DateUtils.getRelativeTimeSpanString(
        timestamp,
        System.currentTimeMillis(),
        DateUtils.DAY_IN_MILLIS
    ).toString()
}

