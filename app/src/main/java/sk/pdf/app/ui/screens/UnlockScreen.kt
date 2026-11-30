// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens
import sk.pdf.app.util.safeLaunch

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import sk.pdf.app.data.FileManager
import sk.pdf.app.data.PdfFileInfo
import sk.pdf.app.domain.operations.PdfUnlocker
import sk.pdf.app.domain.operations.UnlockError
import sk.pdf.app.ui.components.*
import sk.pdf.app.util.FileOpener
import sk.pdf.app.util.OutputFolderManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import sk.pdf.app.R

/**
 * Screen for unlocking password-protected PDFs.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UnlockScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val unlocker = remember { PdfUnlocker() }

    // State
    var selectedFile by remember { mutableStateOf<PdfFileInfo?>(sk.pdf.app.util.PendingToolInput.takeFileInfo(context)) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var isEncrypted by remember { mutableStateOf<Boolean?>(null) }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var showResult by remember { mutableStateOf(false) }
    var resultSuccess by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf("") }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var useCustomLocation by remember { mutableStateOf(false) }

    // File picker launcher
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            selectedFile = FileManager.getFileInfo(context, uri)
            password = ""
            isEncrypted = null

            // Check if file is encrypted
            scope.launch {
                isEncrypted = unlocker.isEncrypted(context, uri)
            }
        }
    }

    // Save file launcher (for custom location)
    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { saveUri ->
            val file = selectedFile ?: return@let

            scope.launch {
                isProcessing = true
                progress = 0f

                context.contentResolver.openOutputStream(saveUri)?.use { outputStream ->
                    val result = unlocker.unlockPdf(
                        context = context,
                        inputUri = file.uri,
                        outputStream = outputStream,
                        password = password,
                        onProgress = { progress = it }
                    )

                    result.fold(
                        onSuccess = { unlockResult ->
                            resultSuccess = true
                            resultUri = saveUri
                            resultMessage = buildString {
                                append(context.getString(R.string.pdf_unlocked_successfully))
                                unlockResult.originalPermissions?.let { perms ->
                                    append("\n\nOriginal restrictions:")
                                    if (!perms.canPrint) append("\n• Printing was disabled")
                                    if (!perms.canCopy) append("\n• Copying was disabled")
                                    if (!perms.canModify) append("\n• Editing was disabled")
                                    if (!perms.canAnnotate) append("\n• Annotations were disabled")
                                }
                            }
                            selectedFile = null
                            password = ""
                        },
                        onFailure = { error ->
                            resultSuccess = false
                            resultMessage = when (error) {
                                is UnlockError.IncorrectPassword -> context.getString(R.string.pdf_password_incorrect_retry)
                                is UnlockError.NotEncrypted -> context.getString(R.string.this_pdf_is_not_encrypted)
                                is UnlockError.FileNotFound -> context.getString(R.string.cannot_open_the_file)
                                is UnlockError.EmptyDocument -> context.getString(R.string.the_pdf_has_no_pages)
                                is UnlockError.GenericError -> error.message
                                else -> error.message ?: context.getString(R.string.failed_to_unlock_pdf)
                            }
                        }
                    )
                } ?: run {
                    resultSuccess = false
                    resultMessage = context.getString(R.string.error_cannot_create_output)
                }

                isProcessing = false
                showResult = true
            }
        }
    }

    // Function to unlock with default location
    fun unlockWithDefaultLocation() {
        scope.launch {
            isProcessing = true
            progress = 0f

            val result = withContext(Dispatchers.IO) {
                try {
                    val file = selectedFile!!
                    val baseName = file.name.removeSuffix(".pdf")
                    val fileName = "${baseName}_unlocked.pdf"
                    val outputResult = OutputFolderManager.createOutputStream(context, fileName)

                    if (outputResult != null) {
                        val unlockResult = unlocker.unlockPdf(
                            context = context,
                            inputUri = file.uri,
                            outputStream = outputResult.outputStream,
                            password = password,
                            onProgress = { progress = it }
                        )

                        outputResult.outputStream.close()

                        unlockResult.fold(
                            onSuccess = { result ->
                                val message = buildString {
                                    append(context.getString(R.string.pdf_unlocked_successfully_saved_to, OutputFolderManager.getOutputFolderPath(context), outputResult.outputFile.fileName))
                                    result.originalPermissions?.let { perms ->
                                        append("\n\nOriginal restrictions:")
                                        if (!perms.canPrint) append("\n• Printing was disabled")
                                        if (!perms.canCopy) append("\n• Copying was disabled")
                                        if (!perms.canModify) append("\n• Editing was disabled")
                                        if (!perms.canAnnotate) append("\n• Annotations were disabled")
                                    }
                                }
                                Triple(true, message, outputResult.outputFile.contentUri)
                            },
                            onFailure = { error ->
                                outputResult.outputFile.file.delete()
                                val errorMsg = when (error) {
                                    is UnlockError.IncorrectPassword -> context.getString(R.string.pdf_password_incorrect_retry)
                                    is UnlockError.NotEncrypted -> context.getString(R.string.this_pdf_is_not_encrypted)
                                    is UnlockError.FileNotFound -> context.getString(R.string.cannot_open_the_file)
                                    is UnlockError.EmptyDocument -> context.getString(R.string.the_pdf_has_no_pages)
                                    is UnlockError.GenericError -> error.message
                                    else -> error.message ?: context.getString(R.string.failed_to_unlock_pdf)
                                }
                                Triple(false, errorMsg, null)
                            }
                        )
                    } else {
                        Triple(false, context.getString(R.string.error_cannot_create_output), null)
                    }
                } catch (e: Exception) {
                    Triple(false, e.message ?: context.getString(R.string.failed_to_unlock_pdf), null)
                }
            }

            resultSuccess = result.first
            resultMessage = result.second
            resultUri = result.third
            if (resultSuccess) {
                selectedFile = null
                password = ""
            }
            isProcessing = false
            showResult = true
        }
    }

    Scaffold(
        topBar = {
            ToolTopBar(
                title = stringResource(R.string.tool_unlock_pdf),
                onNavigateBack = onNavigateBack
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // Content area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (selectedFile == null) {
                    ExpressiveEmptyState(
                        icon = Icons.Default.LockOpen,
                        title = stringResource(R.string.tool_unlock_pdf),
                        subtitle = stringResource(R.string.open_a_password_protected_pdf),
                        actionText = stringResource(R.string.action_open_pdf),
                        onAction = {
                            pickPdfLauncher.safeLaunch(arrayOf("application/pdf"), context)
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        contentPadding = PaddingValues(vertical = 16.dp)
                    ) {
                        // Selected file info
                        item {
                            FileItemCard(
                                fileName = selectedFile!!.name,
                                fileSize = selectedFile!!.formattedSize,
                                onRemove = {
                                    selectedFile = null
                                    password = ""
                                    isEncrypted = null
                                }
                            )
                        }

                        // Encryption status
                        item {
                            EncryptionStatusCard(isEncrypted = isEncrypted)
                        }

                        // Password input (only show if encrypted)
                        if (isEncrypted == true) {
                            item {
                                Text(
                                    text = stringResource(R.string.pdf_enter_password),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            item {
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    label = { Text(stringResource(R.string.label_password)) },
                                    placeholder = { Text(stringResource(R.string.enter_pdf_password)) },
                                    singleLine = true,
                                    shape = MaterialTheme.shapes.large,
                                    visualTransformation = if (passwordVisible) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Password
                                    ),
                                    trailingIcon = {
                                        IconButton(
                                            onClick = { passwordVisible = !passwordVisible }
                                        ) {
                                            Icon(
                                                imageVector = if (passwordVisible) {
                                                    Icons.Default.VisibilityOff
                                                } else {
                                                    Icons.Default.Visibility
                                                },
                                                contentDescription = if (passwordVisible) {
                                                    stringResource(R.string.hide_password)
                                                } else {
                                                    stringResource(R.string.show_password)
                                                }
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            item {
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
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = stringResource(R.string.the_unlocked_pdf_will_be),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Progress overlay
                if (isProcessing) {
                    val animatedProgress by animateFloatAsState(
                        targetValue = progress,
                        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                        label = "unlockProgress"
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
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = stringResource(R.string.unlocking_pdf),
                                style = MaterialTheme.typography.titleMedium
                            )
                            LinearWavyProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "${(animatedProgress * 100).toInt()} %",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Bottom action area (only when a file is selected)
            if (selectedFile != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(16.dp)
                    ) {
                        // Save location option
                        SaveLocationToggle(
                            useCustomLocation = useCustomLocation,
                            onUseCustomLocationChange = { useCustomLocation = it }
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        ExpressiveActionButton(
                            text = stringResource(R.string.tool_unlock_pdf),
                            icon = Icons.Default.LockOpen,
                            enabled = isEncrypted == true && password.isNotEmpty(),
                            isLoading = isProcessing,
                            onClick = {
                                if (useCustomLocation) {
                                    val baseName = selectedFile!!.name.removeSuffix(".pdf")
                                    saveFileLauncher.safeLaunch("${baseName}_unlocked.pdf", context)
                                } else {
                                    unlockWithDefaultLocation()
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    // Result dialog with View option
    if (showResult) {
        ResultDialog(
            isSuccess = resultSuccess,
            title = if (resultSuccess) stringResource(R.string.pdf_unlocked) else stringResource(R.string.unlock_failed),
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


// ---------------------------------------------------------------------------
// Material 3 Expressive building blocks
// ---------------------------------------------------------------------------

/**
 * Status card with a morphing-shape badge (or a [LoadingIndicator] while checking).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EncryptionStatusCard(isEncrypted: Boolean?) {
    val colors = MaterialTheme.colorScheme
    val containerColor = when (isEncrypted) {
        true -> colors.errorContainer
        false -> colors.tertiaryContainer
        null -> colors.surfaceContainerHigh
    }
    val contentColor = when (isEncrypted) {
        true -> colors.onErrorContainer
        false -> colors.onTertiaryContainer
        null -> colors.onSurfaceVariant
    }
    val badgeColor = when (isEncrypted) {
        true -> colors.error
        else -> colors.tertiary
    }
    val onBadgeColor = when (isEncrypted) {
        true -> colors.onError
        else -> colors.onTertiary
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isEncrypted == null) {
                LoadingIndicator(modifier = Modifier.size(48.dp))
            } else {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(badgeColor, MaterialShapes.Cookie6Sided.toShape()),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isEncrypted) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = null,
                        tint = onBadgeColor
                    )
                }
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column {
                Text(
                    text = when (isEncrypted) {
                        true -> stringResource(R.string.pdf_is_password_protected)
                        false -> stringResource(R.string.pdf_is_not_encrypted)
                        null -> stringResource(R.string.checking_encryption_status)
                    },
                    style = MaterialTheme.typography.titleMedium
                )
                if (isEncrypted == false) {
                    Text(
                        text = stringResource(R.string.this_file_does_not_require),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

/**
 * Connected toggle buttons for choosing where the unlocked file is saved.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SaveLocationToggle(
    useCustomLocation: Boolean,
    onUseCustomLocationChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
    ) {
        ToggleButton(
            checked = !useCustomLocation,
            onCheckedChange = { onUseCustomLocationChange(false) },
            modifier = Modifier.weight(1f),
            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes()
        ) {
            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(ToggleButtonDefaults.IconSize))
            Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
            Text(stringResource(R.string.app_folder))
        }
        ToggleButton(
            checked = useCustomLocation,
            onCheckedChange = { onUseCustomLocationChange(true) },
            modifier = Modifier.weight(1f),
            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()
        ) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(ToggleButtonDefaults.IconSize))
            Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
            Text(stringResource(R.string.choose_location))
        }
    }
}

/**
 * Medium-sized expressive [Button] (shape-morphing on press) with optional loading state.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpressiveActionButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isLoading: Boolean = false
) {
    val height = ButtonDefaults.MediumContainerHeight
    Button(
        onClick = onClick,
        enabled = enabled && !isLoading,
        shapes = ButtonDefaults.shapes(),
        contentPadding = ButtonDefaults.contentPaddingFor(height),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = height)
    ) {
        val iconSize = ButtonDefaults.iconSizeFor(height)
        if (isLoading) {
            LoadingIndicator(
                modifier = Modifier.size(iconSize),
                color = LocalContentColor.current
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(iconSize)
            )
        }
        Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
        Text(text = text, style = ButtonDefaults.textStyleFor(height))
    }
}


/**
 * Empty state in the same style as the Element Editor screen:
 * cookie-shaped badge, headline, description and a filled action button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpressiveEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionText: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(120.dp)
                .background(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialShapes.Cookie6Sided.toShape()
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }

        Spacer(modifier = Modifier.height(32.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = onAction,
            shapes = ButtonDefaults.shapes()
        ) {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize)
            )
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(actionText)
        }
    }
}