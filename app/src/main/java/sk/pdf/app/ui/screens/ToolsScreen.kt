// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens
import sk.pdf.app.util.safeLaunch

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sk.pdf.app.BuildConfig
import sk.pdf.app.R
import sk.pdf.app.data.SafUriManager
import sk.pdf.app.ui.navigation.Screen
import sk.pdf.app.ui.theme.ExpressiveMotion
import sk.pdf.app.ui.theme.ExpressiveScope
import sk.pdf.app.ui.theme.expressiveIconShape
import sk.pdf.app.ui.theme.ExpressiveShapes
import sk.pdf.app.ui.theme.ExpressiveTone
import sk.pdf.app.ui.theme.expressiveTone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Tool section enumeration for categorization.
 */
@Composable
fun getToolSections(): List<ToolSectionData> {
    return listOf(
        ToolSectionData(stringResource(R.string.category_quick_actions)),
        ToolSectionData(stringResource(R.string.category_organize)),
        ToolSectionData(stringResource(R.string.category_convert)),
        ToolSectionData(stringResource(R.string.category_security)),
        ToolSectionData(stringResource(R.string.category_image_tools)),
        ToolSectionData(stringResource(R.string.category_view_export))
    )
}

data class ToolSectionData(val title: String)

/**
 * Favorite tool ids persisted in SharedPreferences as a string set.
 */
private const val FAVORITE_TOOLS_PREFS = "favorite_tools_prefs"
private const val FAVORITE_TOOLS_KEY = "favorite_tool_ids"

private fun loadFavoriteToolIds(context: android.content.Context): Set<String> {
    return context.getSharedPreferences(FAVORITE_TOOLS_PREFS, android.content.Context.MODE_PRIVATE)
        .getStringSet(FAVORITE_TOOLS_KEY, emptySet())
        .orEmpty()
}

private fun saveFavoriteToolIds(context: android.content.Context, ids: Set<String>) {
    context.getSharedPreferences(FAVORITE_TOOLS_PREFS, android.content.Context.MODE_PRIVATE)
        .edit()
        .putStringSet(FAVORITE_TOOLS_KEY, ids)
        .apply()
}

// Keep for backwards compatibility
enum class ToolSection(val title: String) {
    QUICK_ACTIONS("Quick Actions"),
    ORGANIZE("Organize"),
    CONVERT("Convert"),
    SECURITY("Security"),
    JAVASCRIPT("JavaScript"),
    SIGNATURE("Signature"),
    FORMS("Forms"),
    IMAGE_TOOLS("Image Tools"),
    VIEW_EXPORT("View & Export")
}

/**
 * Data class representing a PDF/Image tool.
 */
data class ToolItem(
    val id: String,
    val titleResId: Int,
    val descResId: Int,
    val icon: ImageVector,
    val section: ToolSection,
    val screen: Screen
) {
    @Composable
    fun getTitle(): String = stringResource(titleResId)

    @Composable
    fun getDescription(): String = stringResource(descResId)
}

/**
 * Tools Screen - primary home screen, redesigned in Material 3 Expressive.
 *
 * - Large emphasized headline instead of a small subtitle
 * - Pill-shaped search field on a tonal surface
 * - Favorites as a horizontally scrolling row of pill chips
 * - "Quick actions" as big feature cards (icon, title and description)
 * - Remaining sections as tonal tiles; every section has its own color role and
 *   icon containers alternate between asymmetric "leaf" shapes
 * - Tiles morph their corners and scale with a spring while pressed
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ToolsScreen(
    onNavigateToScreen: (Screen) -> Unit,
    onNavigateToRoute: ((String) -> Unit)? = null,
    onOpenPdfViewer: (Uri, String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    /**
     * Copy content URI to app cache for reliable access.
     * This is critical for picker URIs that lose permission quickly.
     */
    suspend fun copyUriToCache(context: android.content.Context, uri: Uri): Uri? = withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val cacheDir = File(context.cacheDir, "viewer_cache")
            if (!cacheDir.exists()) cacheDir.mkdirs()

            val tempFile = File(cacheDir, "pdf_${System.currentTimeMillis()}.pdf")

            // Try to copy the file
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return@withContext null

            // Return file:// URI for direct file access
            Uri.fromFile(tempFile)
        } catch (e: Exception) {
            android.util.Log.e("ToolsScreen", "Failed to copy URI to cache", e)
            null
        }
    }

    /**
     * PDF picker using SAF (ACTION_OPEN_DOCUMENT).
     * Immediately copies picked file to cache before opening to avoid permission issues.
     */
    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { selectedUri ->
            scope.launch {
                // Take persistable URI permission immediately
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                val persistedFile = SafUriManager.addRecentFile(context, selectedUri, flags)

                val name = persistedFile?.name?.substringBeforeLast('.') ?: run {
                    var displayName = context.getString(R.string.pdf_document_default_name)
                    context.contentResolver.query(selectedUri, null, null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val nameIndex = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (nameIndex >= 0) {
                                displayName = c.getString(nameIndex)?.substringBeforeLast('.') ?: displayName
                            }
                        }
                    }
                    displayName
                }

                // CRITICAL: Copy to cache before opening to avoid permission expiration
                val cachedUri = copyUriToCache(context, selectedUri)
                if (cachedUri != null) {
                    onOpenPdfViewer(cachedUri, name)
                } else {
                    // Fallback to direct URI if copy fails
                    onOpenPdfViewer(selectedUri, name)
                }
            }
        }
    }

    val allTools = getAllTools()

    var searchQuery by remember { mutableStateOf("") }
    var favoriteIds by remember { mutableStateOf(loadFavoriteToolIds(context)) }
    var showFavoritePicker by remember { mutableStateOf(false) }

    fun toggleFavorite(tool: ToolItem) {
        val updated = if (favoriteIds.contains(tool.id)) {
            favoriteIds - tool.id
        } else {
            favoriteIds + tool.id
        }
        favoriteIds = updated
        saveFavoriteToolIds(context, updated)
    }

    fun handleToolClick(tool: ToolItem) {
        if (tool.screen == Screen.Home && tool.id == "view_pdf") {
            // Special handling for View PDF
            pdfPickerLauncher.safeLaunch(arrayOf("application/pdf"), context)
        } else {
            // Check if this is an image tool that needs special routing
            val imageToolIds = listOf("image_compress", "image_resize", "image_convert", "image_metadata")
            if (imageToolIds.contains(tool.id) && onNavigateToRoute != null) {
                // Use route with operation parameter for image tools
                val route = Screen.getRouteForToolId(tool.id)
                onNavigateToRoute(route)
            } else {
                // Use screen object for other tools
                onNavigateToScreen(tool.screen)
            }
        }
    }

    val trimmedQuery = searchQuery.trim()
    // Derived so typing only recomputes the filtered lists instead of
    // re-running string lookups for every card on each keystroke.
    val searchResults by remember(trimmedQuery) {
        derivedStateOf {
            if (trimmedQuery.isEmpty()) {
                emptyList()
            } else {
                allTools.filter { tool ->
                    context.getString(tool.titleResId).contains(trimmedQuery, ignoreCase = true) ||
                        context.getString(tool.descResId).contains(trimmedQuery, ignoreCase = true)
                }
            }
        }
    }
    val favoriteTools by remember(allTools, favoriteIds) {
        derivedStateOf { allTools.filter { favoriteIds.contains(it.id) } }
    }

    // @Composable color lookups can't run inside LazyListScope, so resolve them up front
    val sectionTones = ToolSection.entries.indices.map { expressiveTone(it) }

    ExpressiveScope {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp)
        ) {
            // Emphasized headline + supporting text
            item {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text(
                        text = stringResource(R.string.nav_tab_tools),
                        style = MaterialTheme.typography.displaySmallEmphasized,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Pill search field
            item {
                ExpressiveSearchField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = stringResource(R.string.tools_search_hint),
                    clearDescription = stringResource(R.string.action_cancel)
                )
            }

            if (trimmedQuery.isNotEmpty()) {
                // Search results replace sections while searching
                item {
                    SectionHeader(
                        title = stringResource(R.string.tools_search_results),
                        tone = expressiveTone(0)
                    )
                }

                if (searchResults.isEmpty()) {
                    item {
                        EmptySearchState()
                    }
                } else {
                    item {
                        ToolGrid(
                            tools = searchResults,
                            tone = expressiveTone(0),
                            onToolClick = ::handleToolClick
                        )
                    }
                }
            } else {
                // Favorites
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.tools_favorites),
                            style = MaterialTheme.typography.titleMediumEmphasized,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalIconButton(
                            onClick = { showFavoritePicker = true },
                            shapes = IconButtonDefaults.shapes()
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = stringResource(R.string.tools_add_favorite)
                            )
                        }
                    }
                }

                item {
                    if (favoriteTools.isEmpty()) {
                        FavoritesEmptyHint(onClick = { showFavoritePicker = true })
                    } else {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 0.dp)
                        ) {
                            items(favoriteTools, key = { it.id }) { tool ->
                                FavoriteChip(
                                    tool = tool,
                                    onClick = { handleToolClick(tool) }
                                )
                            }
                        }
                    }
                }

                // Sections
                ToolSection.entries.forEachIndexed { sectionIndex, section ->
                    val sectionTools = allTools.filter { it.section == section }
                    if (sectionTools.isNotEmpty()) {
                        val tone = sectionTones[sectionIndex]

                        item(key = "header_${section.name}") {
                            SectionHeader(title = getSectionTitle(section), tone = tone)
                        }

                        item(key = "grid_${section.name}") {
                            if (section == ToolSection.QUICK_ACTIONS) {
                                FeatureGrid(
                                    tools = sectionTools,
                                    tone = tone,
                                    onToolClick = ::handleToolClick
                                )
                            } else {
                                ToolGrid(
                                    tools = sectionTools,
                                    tone = tone,
                                    onToolClick = ::handleToolClick
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showFavoritePicker) {
            FavoritePickerDialog(
                allTools = allTools,
                favoriteIds = favoriteIds,
                onToggleFavorite = ::toggleFavorite,
                onDismiss = { showFavoritePicker = false }
            )
        }
    }
}

/**
 * Get localized title for a ToolSection.
 */
@Composable
private fun getSectionTitle(section: ToolSection): String {
    return when (section) {
        ToolSection.QUICK_ACTIONS -> stringResource(R.string.category_quick_actions)
        ToolSection.ORGANIZE -> stringResource(R.string.category_organize)
        ToolSection.CONVERT -> stringResource(R.string.category_convert)
        ToolSection.SECURITY -> stringResource(R.string.category_security)
        ToolSection.JAVASCRIPT -> stringResource(R.string.category_javascript)
        ToolSection.SIGNATURE -> stringResource(R.string.category_signature)
        ToolSection.FORMS -> stringResource(R.string.category_forms)
        ToolSection.IMAGE_TOOLS -> stringResource(R.string.category_image_tools)
        ToolSection.VIEW_EXPORT -> stringResource(R.string.category_view_export)
    }
}

// ---------------------------------------------------------------------------------------------
// Expressive building blocks
// ---------------------------------------------------------------------------------------------

@Composable
private fun ExpressiveSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    clearDescription: String
) {
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = {
            if (value.isNotEmpty()) {
                IconButton(onClick = { onValueChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = clearDescription)
                }
            }
        },
        singleLine = true,
        shape = ExpressiveShapes.Pill,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = container,
            unfocusedContainerColor = container,
            disabledContainerColor = container,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SectionHeader(title: String, tone: ExpressiveTone) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Small accent "pill" marker in the section color
        Box(
            modifier = Modifier
                .size(width = 20.dp, height = 8.dp)
                .clip(CircleShape)
                .background(tone.accent)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMediumEmphasized,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun EmptySearchState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val tone = expressiveTone(1)
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(expressiveIconShape(1))
                .background(tone.container),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.SearchOff,
                contentDescription = null,
                tint = tone.onContainer,
                modifier = Modifier.size(44.dp)
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.tools_search_empty),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun FavoritesEmptyHint(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ExpressiveShapes.Container,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.StarBorder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.tools_favorites_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Rounded icon container. Pass a different [shape] per position to get the expressive rhythm.
 */
@Composable
private fun ToolIcon(
    icon: ImageVector,
    tone: ExpressiveTone,
    shape: Shape,
    size: Dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(tone.container),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tone.onContainer,
            modifier = Modifier.size(size * 0.5f)
        )
    }
}

/**
 * Staggered "pop in" + pressed scale, both driven by springs.
 */
@Composable
private fun Modifier.expressiveEntrance(index: Int): Modifier {
    val appear = remember { Animatable(0f) }
    val entranceSpec = ExpressiveMotion.spatialDefault<Float>()
    LaunchedEffect(Unit) {
        delay((index.coerceAtMost(12) * 24).toLong())
        appear.animateTo(1f, entranceSpec)
    }
    return this.graphicsLayer {
        val enter = 0.85f + 0.15f * appear.value
        scaleX = enter
        scaleY = enter
        alpha = appear.value.coerceIn(0f, 1f)
    }
}

/** Corner radius that "squares up" while pressed - the expressive shape-morph. */
@Composable
private fun pressedCorner(pressed: Boolean, rest: Dp, down: Dp): Dp {
    val corner by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (pressed) down else rest,
        animationSpec = ExpressiveMotion.spatial(),
        label = "expressive_corner"
    )
    return corner
}

/**
 * Compact tool tile: an official expressive [FilledTonalButton] whose shape morphs on press
 * (28dp -> 12dp corners), with the icon on a MaterialShapes container.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ToolTile(
    tool: ToolItem,
    tone: ExpressiveTone,
    iconShape: Shape,
    index: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(
            shape = RoundedCornerShape(28.dp),
            pressedShape = RoundedCornerShape(12.dp)
        ),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        contentPadding = PaddingValues(8.dp),
        modifier = modifier
            .expressiveEntrance(index)
            .aspectRatio(1f)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            ToolIcon(icon = tool.icon, tone = tone, shape = iconShape, size = 48.dp)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = tool.getTitle(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ToolGrid(
    tools: List<ToolItem>,
    tone: ExpressiveTone,
    onToolClick: (ToolItem) -> Unit
) {
    // 3-column grid for compact display
    val rows = tools.chunked(3)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEachIndexed { rowIndex, rowTools ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowTools.forEachIndexed { colIndex, tool ->
                    val flatIndex = rowIndex * 3 + colIndex
                    ToolTile(
                        tool = tool,
                        tone = tone,
                        iconShape = expressiveIconShape(flatIndex),
                        index = flatIndex,
                        onClick = { onToolClick(tool) },
                        modifier = Modifier.weight(1f)
                    )
                }
                // Fill remaining space if row is incomplete
                repeat(3 - rowTools.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Large feature card for Quick actions: official expressive [Button] with morphing shape.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FeatureCard(
    tool: ToolItem,
    tone: ExpressiveTone,
    iconShape: Shape,
    index: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(
            shape = RoundedCornerShape(32.dp),
            pressedShape = RoundedCornerShape(14.dp)
        ),
        colors = ButtonDefaults.buttonColors(
            containerColor = tone.container,
            contentColor = tone.onContainer
        ),
        contentPadding = PaddingValues(16.dp),
        modifier = modifier.expressiveEntrance(index)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 148.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.Start
        ) {
            // Icon sits on a strong accent shape for contrast against the container
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(iconShape)
                    .background(tone.accent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = tool.icon,
                    contentDescription = null,
                    tint = tone.onAccent,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Column {
                Text(
                    text = tool.getTitle(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Start,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = tool.getDescription(),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Start,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = tone.onContainer.copy(alpha = 0.78f)
                )
            }
        }
    }
}

@Composable
private fun FeatureGrid(
    tools: List<ToolItem>,
    tone: ExpressiveTone,
    onToolClick: (ToolItem) -> Unit
) {
    val rows = tools.chunked(2)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEachIndexed { rowIndex, rowTools ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowTools.forEachIndexed { colIndex, tool ->
                    val flatIndex = rowIndex * 2 + colIndex
                    FeatureCard(
                        tool = tool,
                        tone = tone,
                        iconShape = expressiveIconShape(flatIndex),
                        index = flatIndex,
                        onClick = { onToolClick(tool) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
                // A lone last card simply spans the full row
            }
        }
    }
}

/**
 * Favorites row item: official expressive tonal button (shape morphs on press).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FavoriteChip(
    tool: ToolItem,
    onClick: () -> Unit
) {
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes()
    ) {
        Icon(
            imageVector = tool.icon,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize)
        )
        Spacer(modifier = Modifier.size(ButtonDefaults.IconSpacing))
        Text(
            text = tool.getTitle(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Picker dialog for choosing favorite tools. The tool grid itself stays
 * untouched; all favorite management happens here.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FavoritePickerDialog(
    allTools: List<ToolItem>,
    favoriteIds: Set<String>,
    onToggleFavorite: (ToolItem) -> Unit,
    onDismiss: () -> Unit
) {
    val sectionTones = ToolSection.entries.indices.map { expressiveTone(it) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = ExpressiveShapes.ContainerLarge,
        icon = {
            Icon(Icons.Default.Star, contentDescription = null)
        },
        title = { Text(stringResource(R.string.tools_favorites), fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // Group rows by section for quick scanning
                ToolSection.entries.forEachIndexed { sectionIndex, section ->
                    val sectionTools = allTools.filter { it.section == section }
                    if (sectionTools.isNotEmpty()) {
                        val tone = sectionTones[sectionIndex]
                        item(key = "header_${section.name}") {
                            Text(
                                text = getSectionTitle(section),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = tone.accent,
                                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp, start = 4.dp)
                            )
                        }
                        items(
                            items = sectionTools,
                            key = { it.id }
                        ) { tool ->
                            val checked = favoriteIds.contains(tool.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { onToggleFavorite(tool) }
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ToolIcon(
                                    icon = tool.icon,
                                    tone = tone,
                                    shape = RoundedCornerShape(16.dp),
                                    size = 40.dp
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = tool.getTitle(),
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.weight(1f)
                                )
                                IconToggleButton(
                                    checked = checked,
                                    onCheckedChange = { onToggleFavorite(tool) }
                                ) {
                                    Icon(
                                        imageVector = if (checked) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = stringResource(
                                            if (checked) R.string.tools_remove_favorite else R.string.tools_add_favorite
                                        ),
                                        tint = if (checked) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

/**
 * Get all tools organized by section.
 * Total: 25+ tools
 */
@Composable
fun getAllTools(): List<ToolItem> = listOf(
    // SECTION 1: QUICK ACTIONS (Top, Always Visible)
    ToolItem(
        id = "element_editor",
        titleResId = R.string.tool_element_editor,
        descResId = R.string.desc_element_editor,
        icon = Icons.Default.EditNote,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.ElementEditor
    ),
    ToolItem(
        id = "merge",
        titleResId = R.string.tool_merge_pdf,
        descResId = R.string.desc_merge_pdfs,
        icon = Icons.Default.MergeType,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.Merge
    ),
    ToolItem(
        id = "split",
        titleResId = R.string.tool_split_pdf,
        descResId = R.string.desc_split_pdf,
        icon = Icons.Default.CallSplit,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.Split
    ),
    ToolItem(
        id = "compress",
        titleResId = R.string.tool_compress_pdf,
        descResId = R.string.desc_compress_pdf,
        icon = Icons.Default.Compress,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.Compress
    ),
    ToolItem(
        id = "pdf_to_image",
        titleResId = R.string.tool_pdf_to_images,
        descResId = R.string.desc_pdf_to_images,
        icon = Icons.Default.PhotoLibrary,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.PdfToImage
    ),
    ToolItem(
        id = "image_to_pdf",
        titleResId = R.string.tool_images_to_pdf,
        descResId = R.string.desc_images_to_pdf,
        icon = Icons.Default.Image,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.Convert
    ),
    
    // SECTION 2: ORGANIZE
    ToolItem(
        id = "reorder",
        titleResId = R.string.tool_reorder_pages,
        descResId = R.string.desc_reorder_pages,
        icon = Icons.Default.SwapVert,
        section = ToolSection.ORGANIZE,
        screen = Screen.Reorder
    ),
    ToolItem(
        id = "rotate",
        titleResId = R.string.tool_rotate_pages,
        descResId = R.string.desc_rotate_pages,
        icon = Icons.Default.RotateRight,
        section = ToolSection.ORGANIZE,
        screen = Screen.Rotate
    ),
    ToolItem(
        id = "crop",
        titleResId = R.string.tool_crop_pages,
        descResId = R.string.desc_crop_pages,
        icon = Icons.Default.Crop,
        section = ToolSection.ORGANIZE,
        screen = Screen.Crop
    ),
    ToolItem(
        id = "edit_bookmarks",
        titleResId = R.string.tool_edit_bookmarks,
        descResId = R.string.desc_edit_bookmarks,
        icon = Icons.Default.Bookmarks,
        section = ToolSection.ORGANIZE,
        screen = Screen.Bookmarks
    ),
    ToolItem(
        id = "toner_saver",
        titleResId = R.string.tool_save_toner,
        descResId = R.string.desc_save_toner,
        icon = Icons.Default.Print,
        section = ToolSection.CONVERT,
        screen = Screen.TonerSaver
    ),
    ToolItem(
        id = "delete_pages",
        titleResId = R.string.tool_delete_pages,
        descResId = R.string.desc_delete_pages,
        icon = Icons.Default.Delete,
        section = ToolSection.ORGANIZE,
        screen = Screen.Organize
    ),
    ToolItem(
        id = "extract",
        titleResId = R.string.tool_extract_pages,
        descResId = R.string.desc_extract_pages,
        icon = Icons.Default.ContentCopy,
        section = ToolSection.ORGANIZE,
        screen = Screen.Extract
    ),
    ToolItem(
        id = "print_studio",
        titleResId = R.string.tool_print_studio,
        descResId = R.string.desc_print_studio,
        icon = Icons.Default.Print,
        section = ToolSection.ORGANIZE,
        screen = Screen.PrintStudio
    ),
    
    // SECTION 3: CONVERT (PDF-CENTRIC)
    ToolItem(
        id = "html_to_pdf",
        titleResId = R.string.tool_html_to_pdf,
        descResId = R.string.desc_html_to_pdf,
        icon = Icons.Default.Language,
        section = ToolSection.CONVERT,
        screen = Screen.HtmlToPdf
    ),
    ToolItem(
        id = "doc_to_pdf",
        titleResId = R.string.tool_create_pdf,
        descResId = R.string.desc_create_pdf,
        icon = Icons.Default.Description,
        section = ToolSection.CONVERT,
        screen = Screen.DocToPdf
    ),
    ToolItem(
        id = "pdf_to_word",
        titleResId = R.string.tool_pdf_to_word,
        descResId = R.string.desc_pdf_to_word,
        icon = Icons.Default.TextSnippet,
        section = ToolSection.CONVERT,
        screen = Screen.PdfToWord
    ),
    ToolItem(
        id = "blank_pdf",
        titleResId = R.string.tool_blank_pdf,
        descResId = R.string.desc_blank_pdf,
        icon = Icons.Default.NoteAdd,
        section = ToolSection.CONVERT,
        screen = Screen.BlankPdf
    ),
    ToolItem(
        id = "extract_text",
        titleResId = R.string.tool_extract_text,
        descResId = R.string.desc_extract_text,
        icon = Icons.Default.TextFields,
        section = ToolSection.CONVERT,
        screen = Screen.ExtractText
    ),
    
    // SECTION 4: SECURITY
    ToolItem(
        id = "lock",
        titleResId = R.string.tool_lock_pdf,
        descResId = R.string.desc_lock_pdf,
        icon = Icons.Default.Lock,
        section = ToolSection.SECURITY,
        screen = Screen.Security
    ),
    ToolItem(
        id = "encrypt",
        titleResId = R.string.tool_encrypt_pdf,
        descResId = R.string.desc_encrypt_pdf,
        icon = Icons.Default.EnhancedEncryption,
        section = ToolSection.SECURITY,
        screen = Screen.Encrypt
    ),
    ToolItem(
        id = "unlock",
        titleResId = R.string.tool_unlock_pdf,
        descResId = R.string.desc_unlock_pdf,
        icon = Icons.Default.LockOpen,
        section = ToolSection.SECURITY,
        screen = Screen.Unlock
    ),
    ToolItem(
        id = "watermark",
        titleResId = R.string.tool_add_watermark,
        descResId = R.string.desc_add_watermark,
        icon = Icons.Default.WaterDrop,
        section = ToolSection.SECURITY,
        screen = Screen.Watermark
    ),
    ToolItem(
        id = "fill_sign",
        titleResId = R.string.tool_fill_sign,
        descResId = R.string.desc_fill_sign,
        icon = Icons.Default.EditNote,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.FillSign
    ),
    ToolItem(
        id = "sign",
        titleResId = R.string.tool_sign_pdf,
        descResId = R.string.desc_sign,
        icon = Icons.Default.Draw,
        section = ToolSection.SIGNATURE,
        screen = Screen.SignPdf
    ),
    ToolItem(
        id = "signatures",
        titleResId = R.string.tool_signatures,
        descResId = R.string.desc_signatures,
        icon = Icons.Default.Gesture,
        section = ToolSection.SIGNATURE,
        screen = Screen.Signatures
    ),
    ToolItem(
        id = "fill_forms",
        titleResId = R.string.tool_fill_forms,
        descResId = R.string.desc_fill_forms,
        icon = Icons.Default.EditNote,
        section = ToolSection.FORMS,
        screen = Screen.FillForms
    ),
    ToolItem(
        id = "create_form",
        titleResId = R.string.tool_create_form,
        descResId = R.string.desc_create_form,
        icon = Icons.Default.DynamicForm,
        section = ToolSection.FORMS,
        screen = Screen.CreateForm
    ),
    ToolItem(
        id = "redact",
        titleResId = R.string.tool_redact,
        descResId = R.string.desc_redact,
        icon = Icons.Default.HideSource,
        section = ToolSection.QUICK_ACTIONS,
        screen = Screen.Redact
    ),
    ToolItem(
        id = "js_view",
        titleResId = R.string.tool_js_view,
        descResId = R.string.desc_js_view,
        icon = Icons.Default.Visibility,
        section = ToolSection.JAVASCRIPT,
        screen = Screen.JsView
    ),
    ToolItem(
        id = "js_edit",
        titleResId = R.string.tool_js_edit,
        descResId = R.string.desc_js_edit,
        icon = Icons.Default.Edit,
        section = ToolSection.JAVASCRIPT,
        screen = Screen.JsEdit
    ),
    ToolItem(
        id = "js_add",
        titleResId = R.string.tool_js_add,
        descResId = R.string.desc_js_add,
        icon = Icons.Default.Add,
        section = ToolSection.JAVASCRIPT,
        screen = Screen.JsAdd
    ),
    ToolItem(
        id = "js_debug",
        titleResId = R.string.tool_js_debug,
        descResId = R.string.desc_js_debug,
        icon = Icons.Default.BugReport,
        section = ToolSection.JAVASCRIPT,
        screen = Screen.JsDebug
    ),
    ToolItem(
        id = "remove_js",
        titleResId = R.string.tool_remove_js,
        descResId = R.string.desc_remove_js,
        icon = Icons.Default.DeleteSweep,
        section = ToolSection.JAVASCRIPT,
        screen = Screen.RemoveJs
    ),
    ToolItem(
        id = "sanitize",
        titleResId = R.string.tool_sanitize,
        descResId = R.string.desc_sanitize,
        icon = Icons.Default.CleaningServices,
        section = ToolSection.SECURITY,
        screen = Screen.Sanitize
    ),
    ToolItem(
        id = "flatten",
        titleResId = R.string.tool_flatten_pdf,
        descResId = R.string.desc_flatten_pdf,
        icon = Icons.Default.Layers,
        section = ToolSection.SECURITY,
        screen = Screen.Flatten
    ),
    
    // SECTION 5: IMAGE TOOLS (LOW-BLOAT ONLY)
    ToolItem(
        id = "image_compress",
        titleResId = R.string.tool_image_compress,
        descResId = R.string.desc_compress_image,
        icon = Icons.Default.Compress,
        section = ToolSection.IMAGE_TOOLS,
        screen = Screen.ImageTools
    ),
    ToolItem(
        id = "image_resize",
        titleResId = R.string.tool_image_resize,
        descResId = R.string.desc_resize_image,
        icon = Icons.Default.AspectRatio,
        section = ToolSection.IMAGE_TOOLS,
        screen = Screen.ImageTools
    ),
    ToolItem(
        id = "image_convert",
        titleResId = R.string.tool_image_convert,
        descResId = R.string.desc_convert_format,
        icon = Icons.Default.Transform,
        section = ToolSection.IMAGE_TOOLS,
        screen = Screen.ImageTools
    ),
    ToolItem(
        id = "image_metadata",
        titleResId = R.string.tool_image_metadata,
        descResId = R.string.desc_strip_metadata,
        icon = Icons.Default.DeleteSweep,
        section = ToolSection.IMAGE_TOOLS,
        screen = Screen.ImageTools
    ),
    
    // SECTION 6: VIEW & EXPORT
    ToolItem(
        id = "view_pdf",
        titleResId = R.string.tool_view_pdf,
        descResId = R.string.desc_view_pdf,
        icon = Icons.Default.PictureAsPdf,
        section = ToolSection.VIEW_EXPORT,
        screen = Screen.Home // Special handling
    ),
    ToolItem(
        id = "page_numbers",
        titleResId = R.string.tool_page_numbers,
        descResId = R.string.desc_page_numbers,
        icon = Icons.Default.FormatListNumbered,
        section = ToolSection.VIEW_EXPORT,
        screen = Screen.PageNumber
    ),
    ToolItem(
        id = "metadata",
        titleResId = R.string.tool_view_metadata,
        descResId = R.string.desc_view_metadata,
        icon = Icons.Default.Info,
        section = ToolSection.VIEW_EXPORT,
        screen = Screen.Metadata
    ),
    ToolItem(
        id = "batch",
        titleResId = R.string.tool_batch,
        descResId = R.string.desc_batch,
        icon = Icons.Default.DynamicFeed,
        section = ToolSection.ORGANIZE,
        screen = Screen.Batch
    ),
    ToolItem(
        id = "compare",
        titleResId = R.string.tool_compare,
        descResId = R.string.desc_compare,
        icon = Icons.Default.Compare,
        section = ToolSection.VIEW_EXPORT,
        screen = Screen.Compare
    ),
    ToolItem(
        id = "pdf_inspector",
        titleResId = R.string.tool_pdf_inspector,
        descResId = R.string.desc_pdf_inspector,
        icon = Icons.Default.Search,
        section = ToolSection.VIEW_EXPORT,
        screen = Screen.PdfInspector
    )
)
