// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import sk.pdf.app.domain.signature.StoredSignature
import sk.pdf.app.domain.signature.SignatureFormat
import sk.pdf.app.domain.signature.SignatureStore
import sk.pdf.app.ui.components.ExpressiveEmptyState
import sk.pdf.app.ui.components.SignaturePadDialog
import sk.pdf.app.ui.components.SignatureThumbnail
import sk.pdf.app.ui.components.ToolTopBar
import java.text.DateFormat
import java.util.Date

/**
 * Tools > Signature: the signatures kept in the app. Draw new ones, rename or delete them and
 * export each one as PNG (transparent), JPG (white background) or SVG (vector).
 */
@Composable
fun SignaturesScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var signatures by remember { mutableStateOf<List<StoredSignature>?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var drawing by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<StoredSignature?>(null) }
    var deleting by remember { mutableStateOf<StoredSignature?>(null) }
    var pendingExport by remember { mutableStateOf<StoredSignature?>(null) }
    val defaultName = stringResource(R.string.signature_default_name)

    LaunchedEffect(refresh) {
        signatures = withContext(Dispatchers.IO) { SignatureStore.list(context) }
    }

    // One launcher per format: the file type is fixed when a launcher is created.
    fun writeExport(uri: android.net.Uri?, format: SignatureFormat) {
        val sig = pendingExport
        pendingExport = null
        if (uri == null || sig == null) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = SignatureStore.export(sig, format)
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null
                }.getOrDefault(false)
            }
            Toast.makeText(
                context,
                if (ok) context.getString(R.string.signature_exported, format.extension.uppercase())
                else context.getString(R.string.signature_export_failed),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val pngLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(SignatureFormat.PNG.mime),
    ) { writeExport(it, SignatureFormat.PNG) }
    val jpgLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(SignatureFormat.JPG.mime),
    ) { writeExport(it, SignatureFormat.JPG) }
    val svgLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(SignatureFormat.SVG.mime),
    ) { writeExport(it, SignatureFormat.SVG) }

    fun export(sig: StoredSignature, format: SignatureFormat) {
        pendingExport = sig
        val name = SignatureStore.fileName(sig, format)
        when (format) {
            SignatureFormat.PNG -> pngLauncher.launch(name)
            SignatureFormat.JPG -> jpgLauncher.launch(name)
            SignatureFormat.SVG -> svgLauncher.launch(name)
        }
    }

    Scaffold(
        topBar = { ToolTopBar(title = stringResource(R.string.tool_signatures), onNavigateBack = onNavigateBack) },
        floatingActionButton = {
            // The empty state carries its own "New signature" button.
            if (!signatures.isNullOrEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { drawing = true },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.signature_new)) },
                )
            }
        },
    ) { padding ->
        val list = signatures
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                list == null -> LoadingIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> ExpressiveEmptyState(
                    icon = Icons.Filled.Draw,
                    title = stringResource(R.string.tool_signatures),
                    subtitle = stringResource(R.string.signature_empty),
                    actionText = stringResource(R.string.signature_new),
                    actionIcon = Icons.Filled.Add,
                    onAction = { drawing = true },
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "info", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        androidx.compose.material3.Surface(
                            shape = sk.pdf.app.ui.theme.ExpressiveShapes.Container,
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(Icons.Filled.Draw, contentDescription = null)
                                Text(stringResource(R.string.sig_banner), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    items(list, key = { it.id }) { sig ->
                        SignatureCard(
                            sig = sig,
                            onRename = { renaming = sig },
                            onDelete = { deleting = sig },
                            onExport = { export(sig, it) },
                        )
                    }
                }
            }
        }
    }

    if (drawing) {
        SignaturePadDialog(
            onDismiss = { drawing = false },
            onDone = { strokes, strokePx, argb ->
                drawing = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        SignatureStore.fromDrawing(
                            name = SignatureStore.nextName(context, defaultName),
                            strokes = strokes, strokePx = strokePx, argb = argb,
                        )?.let { SignatureStore.save(context, it) }
                    }
                    refresh++
                }
            },
        )
    }

    renaming?.let { sig ->
        var text by remember(sig.id) { mutableStateOf(sig.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.signature_rename)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = text.isNotBlank(),
                    onClick = {
                        renaming = null
                        scope.launch {
                            withContext(Dispatchers.IO) { SignatureStore.save(context, sig.renamed(text.trim())) }
                            refresh++
                        }
                    },
                ) { Text(stringResource(R.string.signature_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    deleting?.let { sig ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.signature_delete_title)) },
            text = { Text(stringResource(R.string.signature_delete_text, sig.name)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        withContext(Dispatchers.IO) { SignatureStore.delete(context, sig.id) }
                        refresh++
                    }
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/**
 * The same screen as Tools > My signatures, shown full-screen on top of whatever is open (Sign,
 * Fill & Sign, the editor), so signatures can be drawn or managed without leaving it.
 */
@Composable
fun SignaturesOverlay(onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            SignaturesScreen(onNavigateBack = onClose)
        }
    }
}

@Composable
private fun SignatureCard(
    sig: StoredSignature,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onExport: (SignatureFormat) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(12.dp)) {
            SignatureThumbnail(sig, Modifier.fillMaxWidth().height(90.dp))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(sig.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(sig.createdAt)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.signature_more))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        SignatureFormat.entries.forEach { f ->
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.signature_export_as, f.extension.uppercase())) },
                                onClick = { menu = false; onExport(f) },
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.signature_rename)) },
                            onClick = { menu = false; onRename() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_delete)) },
                            onClick = { menu = false; onDelete() },
                        )
                    }
                }
            }
        }
    }
}
