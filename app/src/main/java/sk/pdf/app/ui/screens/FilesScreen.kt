// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import sk.pdf.app.R
import sk.pdf.app.data.DeviceFileScanner
import sk.pdf.app.data.DeviceFileScanner.DeviceFile
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.SafUriManager
import sk.pdf.app.ui.theme.ExpressiveMotion
import sk.pdf.app.ui.theme.ExpressiveScope
import sk.pdf.app.ui.theme.ExpressiveShapes
import sk.pdf.app.ui.theme.expressiveIconShape
import sk.pdf.app.ui.theme.expressiveTone
import sk.pdf.app.util.copyDocumentToViewerCache
import sk.pdf.app.util.safeLaunch
import java.io.File

private enum class SortMode(val titleRes: Int) {
    DATE(R.string.files_sort_date),
    NAME(R.string.files_sort_name),
    SIZE(R.string.files_sort_size)
}

/** Document types offered by the system file picker (PDF + Word). */
private val DOC_MIME_TYPES = arrayOf(
    "application/pdf",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/msword"
)

private fun isWordDocument(name: String, mimeType: String?): Boolean =
    mimeType == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ||
        mimeType == "application/msword" ||
        name.endsWith(".docx", true) || name.endsWith(".doc", true)

private fun queryDisplayName(context: Context, uri: Uri): String {
    var name = context.getString(R.string.ribbon_group_document)
    try {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) c.getString(i)?.let { name = it }
            }
        }
    } catch (_: Exception) {
    }
    return name
}

/** API 30+: "All files access"; older versions: the regular READ_EXTERNAL_STORAGE permission. */
private fun hasStorageAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }

/**
 * Files Screen - browser for every PDF and Word document on the device
 * (internal storage and SD card). Recently opened files live on the Recent tab.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FilesScreen(
    onOpenPdfViewer: (Uri, String) -> Unit = { _, _ -> },
    onOpenDocViewer: (Uri, String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var hasAccess by remember { mutableStateOf(hasStorageAccess(context)) }
    var files by remember { mutableStateOf(DeviceFileScanner.cached().orEmpty()) }
    var isScanning by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(FileFilter.ALL) }
    var sort by remember { mutableStateOf(SortMode.DATE) }
    var showSortMenu by remember { mutableStateOf(false) }

    // System picker (SAF): works without the "All files" permission, e.g. for cloud providers.
    val pickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val persisted = SafUriManager.addRecentFile(context, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val name = persisted?.name ?: queryDisplayName(context, uri)
            val mime = persisted?.mimeType ?: context.contentResolver.getType(uri)
            // Copy first so an expiring picker grant can't break the viewer; fall back to the raw URI.
            val target = copyDocumentToViewerCache(context, uri, name) ?: uri
            when {
                isWordDocument(name, mime) -> onOpenDocViewer(target, name)
                mime == "application/pdf" || name.endsWith(".pdf", true) ->
                    onOpenPdfViewer(target, name.substringBeforeLast('.'))
                else -> Toast.makeText(context, R.string.doc_access_expired, Toast.LENGTH_LONG).show()
            }
        }
    }

    // Pre-Android 11 runtime permission
    val legacyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasAccess = granted }

    fun requestAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val opened = try {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                )
                true
            } catch (_: Exception) {
                try {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    true
                } catch (_: Exception) {
                    false
                }
            }
            if (!opened) {
                Toast.makeText(context, R.string.files_permission_open_failed, Toast.LENGTH_LONG).show()
            }
        } else {
            legacyPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    // The user grants access in system settings, so re-check whenever we come back.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hasAccess = hasStorageAccess(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // (Re)scan when access appears or the user taps refresh. Otherwise the cached list is used.
    LaunchedEffect(hasAccess, refreshKey) {
        if (!hasAccess) return@LaunchedEffect
        isScanning = true
        files = DeviceFileScanner.scan(context, force = refreshKey > 0)
        isScanning = false
    }

    val visible = remember(files, query, filter, sort) {
        val q = query.trim()
        val filtered = files.filter { f ->
            val typeOk = when (filter) {
                FileFilter.ALL -> true
                FileFilter.PDF -> f.isPdf
                FileFilter.DOCS -> !f.isPdf
            }
            typeOk && (q.isEmpty() ||
                f.name.contains(q, ignoreCase = true) ||
                f.folder.contains(q, ignoreCase = true))
        }
        when (sort) {
            SortMode.DATE -> filtered.sortedByDescending { it.modified }
            SortMode.NAME -> filtered.sortedBy { it.name.lowercase() }
            SortMode.SIZE -> filtered.sortedByDescending { it.size }
        }
    }

    fun openFile(file: DeviceFile) {
        scope.launch {
            val source = File(file.path)
            val cached = if (source.exists()) {
                copyDocumentToViewerCache(context, Uri.fromFile(source), file.name)
            } else null
            if (cached == null) {
                Toast.makeText(context, context.getString(R.string.doc_access_expired), Toast.LENGTH_LONG).show()
                return@launch
            }
            // Shows up on the Recent tab as well
            SafUriManager.addRecentFile(context, Uri.fromFile(source))
            if (file.isPdf) {
                onOpenPdfViewer(cached, file.name.substringBeforeLast('.'))
            } else {
                onOpenDocViewer(cached, file.name)
            }
        }
    }

    ExpressiveScope {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            // Headline + actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.nav_tab_files),
                        style = MaterialTheme.typography.displaySmallEmphasized,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (hasAccess) {
                    Box {
                        FilledTonalIconButton(
                            onClick = { showSortMenu = true },
                            shapes = IconButtonDefaults.shapes()
                        ) {
                            Icon(Icons.Default.Sort, contentDescription = stringResource(R.string.files_sort))
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            SortMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(mode.titleRes)) },
                                    leadingIcon = {
                                        if (mode == sort) Icon(Icons.Default.Check, contentDescription = null)
                                    },
                                    onClick = {
                                        sort = mode
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    FilledTonalIconButton(
                        onClick = { refreshKey++ },
                        enabled = !isScanning,
                        shapes = IconButtonDefaults.shapes()
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.files_refresh))
                    }
                }
            }

            // Hero "open document" card (system file picker)
            OpenDocumentCard(
                onClick = { pickerLauncher.safeLaunch(DOC_MIME_TYPES, context) }
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (!hasAccess) {
                PermissionRequest(
                    onGrant = ::requestAccess,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            } else {
                SearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = stringResource(R.string.files_search_hint),
                    clearDescription = stringResource(R.string.action_cancel)
                )

                Spacer(modifier = Modifier.height(12.dp))

                ConnectedFilterGroup(selected = filter, onSelect = { filter = it })

                Spacer(modifier = Modifier.height(12.dp))

                if (isScanning && files.isNotEmpty()) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(8.dp))
                } else if (!isScanning) {
                    Text(
                        text = stringResource(R.string.files_found_count, visible.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
                    )
                }

                when {
                    isScanning && files.isEmpty() -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) { LoadingIndicator() }

                    visible.isEmpty() -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) { NoDocumentsState() }

                    else -> LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
                    ) {
                        itemsIndexed(visible, key = { _, f -> f.path }) { index, file ->
                            DeviceFileItem(
                                file = file,
                                index = index,
                                count = visible.size,
                                onClick = { openFile(file) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRequest(onGrant: () -> Unit, modifier: Modifier = Modifier) {
    val tone = expressiveTone(0)
    Box(
        modifier = modifier.verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = ExpressiveShapes.ContainerLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .clip(expressiveIconShape(1))
                        .background(tone.container),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        tint = tone.onContainer,
                        modifier = Modifier.size(44.dp)
                    )
                }
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = stringResource(R.string.files_permission_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.files_permission_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(24.dp))
                Button(onClick = onGrant, shapes = ButtonDefaults.shapes()) {
                    Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.files_permission_grant))
                }
            }
        }
    }
}

@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    clearDescription: String
) {
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = CircleShape,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = if (value.isNotEmpty()) {
            {
                IconButton(onClick = { onValueChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = clearDescription)
                }
            }
        } else null,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = container,
            unfocusedContainerColor = container,
            disabledContainerColor = container,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent
        )
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DeviceFileItem(
    file: DeviceFile,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val container = if (file.isPdf) c.errorContainer else c.primaryContainer
    val onContainer = if (file.isPdf) c.onErrorContainer else c.onPrimaryContainer
    val extension = file.name.substringAfterLast('.', "").uppercase().take(5)
    val location = if (file.isRemovable) {
        "${stringResource(R.string.files_volume_sd)} • ${file.folder}"
    } else {
        file.folder
    }

    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(containerColor = c.surfaceContainerHigh),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(expressiveIconShape(if (file.isPdf) 0 else 2))
                    .background(container),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (file.isPdf) Icons.Default.PictureAsPdf else Icons.Default.Description,
                    contentDescription = null,
                    tint = onContainer,
                    modifier = Modifier.size(26.dp)
                )
            }
        },
        supportingContent = {
            Column {
                Text(
                    text = location,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${FileManager.formatFileSize(file.size)} • " +
                        DateUtils.getRelativeTimeSpanString(
                            file.modified, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS
                        ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        trailingContent = if (extension.isNotEmpty()) {
            {
                Surface(
                    shape = CircleShape,
                    color = container,
                    contentColor = onContainer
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
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun NoDocumentsState() {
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
                imageVector = Icons.Default.SearchOff,
                contentDescription = null,
                tint = tone.onContainer,
                modifier = Modifier.size(56.dp)
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.files_none_found_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.files_none_found_desc),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun OpenDocumentCard(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val big by animateDpAsState(if (pressed) 24.dp else 40.dp, ExpressiveMotion.spatial(), label = "open_big")
    val small by animateDpAsState(if (pressed) 24.dp else 16.dp, ExpressiveMotion.spatial(), label = "open_small")
    val scale by animateFloatAsState(
        if (pressed) 0.98f else 1f, ExpressiveMotion.spatial(), label = "open_scale"
    )

    // Asymmetric corners give the hero card its expressive silhouette
    val shape = RoundedCornerShape(
        topStart = big.coerceAtLeast(0.dp),
        topEnd = small.coerceAtLeast(0.dp),
        bottomEnd = big.coerceAtLeast(0.dp),
        bottomStart = small.coerceAtLeast(0.dp)
    )

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = shape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(expressiveIconShape(1))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.FileOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.files_open_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.files_open_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null
                )
            }
        }
    }
}
