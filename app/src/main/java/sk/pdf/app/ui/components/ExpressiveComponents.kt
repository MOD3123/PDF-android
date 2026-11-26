// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import sk.pdf.app.R

/** Scalloped "cookie" badge with an icon (Material 3 Expressive hero shape). */
@Composable
fun CookieBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    badgeSize: Dp = 44.dp,
    iconSize: Dp = 24.dp,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary
) {
    Box(
        modifier = modifier
            .size(badgeSize)
            .background(containerColor, MaterialShapes.Cookie6Sided.toShape()),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Empty state: cookie badge, headline, description and a filled action button.
 * Same look as the Element Editor / Split screens.
 */
@Composable
fun ExpressiveEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionText: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    actionIcon: ImageVector = Icons.Outlined.Folder
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CookieBadge(
            icon = icon,
            badgeSize = 120.dp,
            iconSize = 48.dp,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )

        Spacer(modifier = Modifier.height(32.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.headlineMediumEmphasized,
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
                imageVector = actionIcon,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize)
            )
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(actionText)
        }
    }
}

/** Medium expressive [Button] (shape-morphing on press) with optional loading state. */
@Composable
fun ExpressiveActionButton(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector,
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

/** Drop-in replacement for OperationProgress: title + wavy progress + percent. */
@Composable
fun ExpressiveOperationProgress(
    progress: Float,
    message: String,
    modifier: Modifier = Modifier
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "operationProgress"
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = message, style = MaterialTheme.typography.titleMedium)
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

/** Connected toggle buttons for choosing where the output is saved. */
@Composable
fun SaveLocationToggle(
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


enum class StatusTone { Loading, Warning, Success }

/**
 * Status card with a cookie badge (or a [LoadingIndicator] while working) - the same look as
 * the encryption status card on the Unlock screen.
 */
@Composable
fun ExpressiveStatusCard(
    tone: StatusTone,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null
) {
    val c = MaterialTheme.colorScheme
    val container = when (tone) {
        StatusTone.Loading -> c.surfaceContainerHigh
        StatusTone.Warning -> c.errorContainer
        StatusTone.Success -> c.tertiaryContainer
    }
    val content = when (tone) {
        StatusTone.Loading -> c.onSurfaceVariant
        StatusTone.Warning -> c.onErrorContainer
        StatusTone.Success -> c.onTertiaryContainer
    }
    val badge = if (tone == StatusTone.Warning) c.error else c.tertiary
    val onBadge = if (tone == StatusTone.Warning) c.onError else c.onTertiary
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (tone == StatusTone.Loading) {
                LoadingIndicator(modifier = Modifier.size(48.dp))
            } else {
                CookieBadge(
                    icon = icon ?: if (tone == StatusTone.Warning) Icons.Default.Warning else Icons.Default.CheckCircle,
                    badgeSize = 48.dp,
                    containerColor = badge,
                    contentColor = onBadge
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                if (subtitle != null) {
                    Text(text = subtitle, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Bottom action area used by the tool screens once a file is selected. */
@Composable
fun ExpressiveBottomBar(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp),
            content = content
        )
    }
}
