// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sk.pdf.app.R
import sk.pdf.app.data.PersistedFile
import sk.pdf.app.data.SafUriManager
import sk.pdf.app.ui.navigation.Screen
import sk.pdf.app.ui.theme.ExpressiveScope
import sk.pdf.app.ui.theme.ExpressiveShapes
import sk.pdf.app.ui.theme.expressiveIconShape
import sk.pdf.app.ui.theme.expressiveTone
import sk.pdf.app.util.copyDocumentToViewerCache
import sk.pdf.app.util.safeLaunch
import java.util.Calendar

/** Tool ids surfaced as one-tap shortcuts on the Home tab. */
private val HOME_QUICK_TOOL_IDS = listOf("element_editor", "doc_to_pdf", "sign", "merge", "split")

/** How many recent documents Home previews before pointing to the Files tab. */
private const val HOME_RECENT_LIMIT = 3

private val DOC_MIME_TYPES = arrayOf(
    "application/pdf",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/msword"
)

/**
 * Home tab - a landing page that combines the most common entry points:
 * open a document, jump into a favourite tool, or resume a recent file.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(
    onOpenPdfViewer: (Uri, String) -> Unit,
    onOpenDocViewer: (Uri, String) -> Unit,
    onNavigateToScreen: (Screen) -> Unit,
    onShowAllRecent: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var recentFiles by remember { mutableStateOf<List<PersistedFile>>(emptyList()) }
    LaunchedEffect(Unit) {
        recentFiles = SafUriManager.loadRecentFiles(context)
    }

    /** Copies to app cache (picker URIs lose permission quickly) and routes to the right viewer. */
    suspend fun openDocument(uri: Uri, name: String, mimeType: String?) {
        val cached = copyDocumentToViewerCache(context, uri, name)
        if (cached == null) {
            Toast.makeText(context, context.getString(R.string.doc_access_expired), Toast.LENGTH_LONG).show()
            return
        }
        if (isWordDocument(name, mimeType)) {
            onOpenDocViewer(cached, name)
        } else {
            onOpenPdfViewer(cached, name.substringBeforeLast('.'))
        }
    }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val persisted = SafUriManager.addRecentFile(context, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val name = persisted?.name ?: "Document.pdf"
            openDocument(uri, name, persisted?.mimeType)
            recentFiles = SafUriManager.loadRecentFiles(context)
        }
    }

    // getAllTools() is @Composable, so it must be called outside remember { }
    val allTools = getAllTools()
    val quickTools = remember(allTools) {
        val byId = allTools.associateBy { it.id }
        HOME_QUICK_TOOL_IDS.mapNotNull { byId[it] }
    }

    val greeting = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> stringResource(R.string.home_greeting_morning)
        in 12..17 -> stringResource(R.string.home_greeting_afternoon)
        else -> stringResource(R.string.home_greeting_evening)
    }

    ExpressiveScope {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp)
        ) {
            // Greeting
            item {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text(
                        text = greeting,
                        style = MaterialTheme.typography.displaySmallEmphasized,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.home_tab_subtitle),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Primary action: open a document
            item {
                val tone = expressiveTone(0)
                Surface(
                    onClick = { pickerLauncher.safeLaunch(DOC_MIME_TYPES, context) },
                    shape = ExpressiveShapes.ContainerLarge,
                    color = tone.container,
                    contentColor = tone.onContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(expressiveIconShape(0))
                                .background(tone.accent),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.FileOpen,
                                contentDescription = null,
                                tint = tone.onAccent,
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
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                    }
                }
            }

            // Quick tools
            item {
                Text(
                    text = stringResource(R.string.category_quick_actions),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 8.dp, top = 8.dp)
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(quickTools.size) { index ->
                        val tool = quickTools[index]
                        QuickToolCard(
                            icon = tool.icon,
                            title = tool.getTitle(),
                            index = index,
                            onClick = { onNavigateToScreen(tool.screen) }
                        )
                    }
                }
            }

            // Recent files
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.files_recent_title),
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (recentFiles.isNotEmpty()) {
                        TextButton(onClick = onShowAllRecent) {
                            Text(stringResource(R.string.home_show_all))
                        }
                    }
                }
            }

            if (recentFiles.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.files_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = stringResource(R.string.files_empty_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                val shown = recentFiles.take(HOME_RECENT_LIMIT)
                // One item = one segmented group, so the rows sit tightly together
                // (the LazyColumn's 12.dp spacing would otherwise push them apart).
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
                    ) {
                        shown.forEachIndexed { index, file ->
                            HomeRecentItem(
                                file = file,
                                index = index,
                                count = shown.size,
                                onClick = {
                                    val uri = file.toUri() ?: return@HomeRecentItem
                                    scope.launch {
                                        SafUriManager.updateLastAccessed(context, file.uriString)
                                        openDocument(uri, file.name, file.mimeType)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickToolCard(
    icon: ImageVector,
    title: String,
    index: Int,
    onClick: () -> Unit
) {
    val tone = expressiveTone(index + 1)
    Surface(
        onClick = onClick,
        shape = ExpressiveShapes.Container,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.width(112.dp)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(expressiveIconShape(index))
                    .background(tone.container),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = tone.onContainer)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HomeRecentItem(
    file: PersistedFile,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    val isPdf = file.mimeType == "application/pdf"
    val c = MaterialTheme.colorScheme
    val container = if (isPdf) c.errorContainer else c.primaryContainer
    val onContainer = if (isPdf) c.onErrorContainer else c.onPrimaryContainer

    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = ListItemDefaults.segmentedColors(containerColor = c.surfaceContainerHigh),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(expressiveIconShape(if (isPdf) 0 else 2))
                    .background(container),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPdf) Icons.Default.PictureAsPdf else Icons.Default.Description,
                    contentDescription = null,
                    tint = onContainer
                )
            }
        },
        supportingContent = {
            Text(
                text = DateUtils.getRelativeTimeSpanString(
                    file.lastAccessed, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS
                ).toString(),
                maxLines = 1
            )
        }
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

private fun isWordDocument(name: String, mimeType: String?): Boolean =
    mimeType == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ||
            mimeType == "application/msword" ||
            name.endsWith(".docx", true) || name.endsWith(".doc", true)