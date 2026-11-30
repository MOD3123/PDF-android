// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.PdfFileInfo
import sk.pdf.app.domain.operations.AesKeyGenerator
import sk.pdf.app.domain.operations.AesStrength
import sk.pdf.app.domain.operations.PdfSecurityManager
import sk.pdf.app.domain.operations.PdfSecurityOptions
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import sk.pdf.app.util.safeLaunch

/**
 * Tools > Encrypt PDF: encrypts a PDF with AES using a random key made by the app, so the
 * person never has to invent (or remember) a password. The key is shown, can be copied or
 * shared, and is not stored anywhere.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun EncryptScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val securityManager = remember { PdfSecurityManager() }

    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(sk.pdf.app.util.PendingToolInput.takeFileInfo(context)) }
    var strength by rememberSaveable { mutableStateOf(AesStrength.AES_256) }
    var key by rememberSaveable { mutableStateOf(AesKeyGenerator.generate(AesStrength.AES_256)) }
    var useCustomLocation by remember { mutableStateOf(false) }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Set once the file has been encrypted; the key stays on screen until the person leaves.
    var doneKey by rememberSaveable { mutableStateOf<String?>(null) }
    var doneStrength by rememberSaveable { mutableStateOf(AesStrength.AES_256) }
    var doneUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    fun reset() {
        selectedFile = null
        errorMessage = null
        doneKey = null
        doneUri = null
        key = AesKeyGenerator.generate(strength)
    }

    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            selectedFile = FileManager.getFileInfo(context, it)
            errorMessage = null
            key = AesKeyGenerator.generate(strength)
        }
    }

    // Common end of both save paths: show the key screen on success, the error otherwise.
    fun finish(success: Boolean, uri: Uri?, error: String?) {
        if (success) {
            doneKey = key
            doneStrength = strength
            doneUri = uri
            selectedFile = null
            errorMessage = null
        } else {
            errorMessage = error ?: context.getString(R.string.encryption_failed)
        }
        isProcessing = false
    }

    fun options() = PdfSecurityOptions(
        password = key,
        allowPrinting = true,
        allowCopying = true,
        allowModifying = true,
        allowAnnotations = true,
        keyLength = strength.keyBits
    )

    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { saveUri ->
        saveUri?.let {
            val file = selectedFile ?: return@let
            scope.launch {
                isProcessing = true
                progress = 0f
                val stream = context.contentResolver.openOutputStream(saveUri)
                if (stream == null) {
                    finish(false, null, context.getString(R.string.error_cannot_create_output))
                    return@launch
                }
                val result = stream.use {
                    securityManager.encryptPdf(
                        context = context,
                        inputUri = file.uri,
                        outputStream = it,
                        options = options(),
                        onProgress = { p -> progress = p }
                    )
                }
                finish(result.isSuccess, saveUri, result.exceptionOrNull()?.message)
            }
        }
    }

    fun encryptWithDefaultLocation() {
        val file = selectedFile ?: return
        scope.launch {
            isProcessing = true
            progress = 0f
            val outcome = withContext(Dispatchers.IO) {
                try {
                    val baseName = file.name.removeSuffix(".pdf")
                    val output = OutputFolderManager.createOutputStream(context, "${baseName}_encrypted.pdf")
                    if (output == null) {
                        Triple(false, null, context.getString(R.string.error_cannot_create_output))
                    } else {
                        val result = output.outputStream.use {
                            securityManager.encryptPdf(
                                context = context,
                                inputUri = file.uri,
                                outputStream = it,
                                options = options(),
                                onProgress = { p -> progress = p }
                            )
                        }
                        if (result.isSuccess) {
                            Triple(true, output.outputFile.contentUri, null)
                        } else {
                            output.outputFile.file.delete()
                            Triple(false, null, result.exceptionOrNull()?.message)
                        }
                    }
                } catch (e: Exception) {
                    Triple(false, null, e.message)
                }
            }
            finish(outcome.first, outcome.second, outcome.third)
        }
    }

    Scaffold(
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.tool_encrypt_pdf),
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
                when {
                    doneKey != null -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(vertical = 16.dp)
                        ) {
                            item {
                                ExpressiveStatusCard(
                                    tone = StatusTone.Success,
                                    title = stringResource(R.string.encrypt_done_title),
                                    subtitle = doneStrength.label
                                )
                            }
                            item {
                                KeyCard(
                                    key = doneKey!!,
                                    onCopy = { copyKey(context, doneKey!!) },
                                    onShare = { shareKey(context, doneKey!!) },
                                    onRegenerate = null
                                )
                            }
                            item { KeyWarningCard() }
                        }
                    }

                    selectedFile == null -> {
                        ExpressiveEmptyState(
                            icon = Icons.Default.EnhancedEncryption,
                            title = stringResource(R.string.tool_encrypt_pdf),
                            subtitle = stringResource(R.string.encrypt_intro),
                            actionText = stringResource(R.string.action_open_pdf),
                            onAction = { pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context) },
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(vertical = 16.dp)
                        ) {
                            item {
                                FileItemCard(
                                    fileName = selectedFile!!.name,
                                    fileSize = selectedFile!!.formattedSize,
                                    onRemove = { if (!isProcessing) reset() }
                                )
                            }

                            errorMessage?.let { msg ->
                                item {
                                    ExpressiveStatusCard(
                                        tone = StatusTone.Warning,
                                        title = msg,
                                        icon = Icons.Default.Error
                                    )
                                }
                            }

                            item {
                                Text(
                                    text = stringResource(R.string.encrypt_cipher_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            item {
                                CipherPicker(
                                    selected = strength,
                                    enabled = !isProcessing,
                                    onSelect = {
                                        if (it != strength) {
                                            strength = it
                                            key = AesKeyGenerator.generate(it)
                                        }
                                    }
                                )
                            }

                            item {
                                KeyCard(
                                    key = key,
                                    onCopy = { copyKey(context, key) },
                                    onShare = { shareKey(context, key) },
                                    onRegenerate = if (isProcessing) null else {
                                        { key = AesKeyGenerator.generate(strength) }
                                    }
                                )
                            }

                            item { KeyWarningCard() }
                        }
                    }
                }

                if (isProcessing) {
                    val animatedProgress by animateFloatAsState(
                        targetValue = progress,
                        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                        label = "encryptProgress"
                    )
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp)
                            .align(Alignment.Center),
                        shape = MaterialTheme.shapes.extraLargeIncreased,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            ExpressiveOperationProgress(
                                progress = animatedProgress,
                                message = stringResource(R.string.encrypting_pdf)
                            )
                        }
                    }
                }
            }

            if (doneKey != null) {
                ExpressiveBottomBar {
                    doneUri?.let { uri ->
                        ExpressiveActionButton(
                            text = stringResource(R.string.action_open_pdf),
                            icon = Icons.Default.PictureAsPdf,
                            onClick = { scope.launch(Dispatchers.IO) { FileOpener.openPdf(context, uri) } }
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    TextButton(
                        onClick = { reset() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.encrypt_another))
                    }
                }
            } else if (selectedFile != null) {
                ExpressiveBottomBar {
                    SaveLocationToggle(
                        useCustomLocation = useCustomLocation,
                        onUseCustomLocationChange = { useCustomLocation = it }
                    )
                    Spacer(Modifier.height(12.dp))
                    ExpressiveActionButton(
                        text = stringResource(R.string.tool_encrypt_pdf),
                        icon = Icons.Default.Lock,
                        isLoading = isProcessing,
                        onClick = {
                            if (useCustomLocation) {
                                val baseName = selectedFile!!.name.removeSuffix(".pdf")
                                saveFileLauncher.safeLaunch("${baseName}_encrypted.pdf", context)
                            } else {
                                encryptWithDefaultLocation()
                            }
                        }
                    )
                }
            }
        }
    }
}

/** Connected toggle buttons for AES-256 / AES-128, with a one-line note for the choice. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CipherPicker(
    selected: AesStrength,
    enabled: Boolean,
    onSelect: (AesStrength) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
        ) {
            ToggleButton(
                checked = selected == AesStrength.AES_256,
                onCheckedChange = { onSelect(AesStrength.AES_256) },
                enabled = enabled,
                modifier = Modifier.weight(1f),
                shapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
            ) {
                Text(AesStrength.AES_256.label)
            }
            ToggleButton(
                checked = selected == AesStrength.AES_128,
                onCheckedChange = { onSelect(AesStrength.AES_128) },
                enabled = enabled,
                modifier = Modifier.weight(1f),
                shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
            ) {
                Text(AesStrength.AES_128.label)
            }
        }
        Text(
            text = stringResource(
                if (selected == AesStrength.AES_256) R.string.encrypt_aes256_note else R.string.encrypt_aes128_note
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The generated key, with copy / share and (before encrypting) a button for a new one. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun KeyCard(
    key: String,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRegenerate: (() -> Unit)?
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CookieBadge(icon = Icons.Default.VpnKey, badgeSize = 48.dp)
                Spacer(Modifier.width(16.dp))
                Text(
                    text = stringResource(R.string.encrypt_key_title),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            SelectionContainer {
                Text(
                    text = key,
                    style = MaterialTheme.typography.titleLarge,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onCopy,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                    contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.ExtraSmallContainerHeight)
                ) {
                    Icon(Icons.Default.ContentCopy, null, Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.ExtraSmallContainerHeight)))
                    Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.ExtraSmallContainerHeight)))
                    Text(stringResource(R.string.encrypt_key_copy))
                }
                FilledTonalButton(
                    onClick = onShare,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                    contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.ExtraSmallContainerHeight)
                ) {
                    Icon(Icons.Default.Share, null, Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.ExtraSmallContainerHeight)))
                    Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.ExtraSmallContainerHeight)))
                    Text(stringResource(R.string.encrypt_key_share))
                }
                if (onRegenerate != null) {
                    OutlinedButton(
                        onClick = onRegenerate,
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.weight(1f),
                        contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.ExtraSmallContainerHeight)
                    ) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.ExtraSmallContainerHeight)))
                        Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.ExtraSmallContainerHeight)))
                        Text(stringResource(R.string.encrypt_key_new))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun KeyWarningCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.encrypt_key_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
        }
    }
}

private fun copyKey(context: Context, key: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText("AES key", key)
    if (Build.VERSION.SDK_INT >= 33) {
        // Keeps the key out of the clipboard preview.
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    clipboard.setPrimaryClip(clip)
    // Android 13+ shows its own confirmation.
    if (Build.VERSION.SDK_INT < 33) {
        Toast.makeText(context, context.getString(R.string.encrypt_key_copied), Toast.LENGTH_SHORT).show()
    }
}

private fun shareKey(context: Context, key: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, key)
    }
    runCatching {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
