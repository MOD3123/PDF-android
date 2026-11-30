// Copyright 2026 Narisetti Chaitanya Naidu and Pdf_Tools contributors
// Originally from https://github.com/Karna14314/Pdf_Tools (Apache-2.0)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.navigation

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import sk.pdf.app.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.navigation.compose.currentBackStackEntryAsState
import sk.pdf.app.BuildConfig
import sk.pdf.app.ui.screens.PdfViewerScreen
import sk.pdf.app.ui.screens.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Cache management: Clean up old PDF cache files to prevent unbounded growth.
 * Keeps cache under maxCacheSizeMb by deleting oldest files first.
 * NOTE: Cache limit is 20MB (not 50MB) to prevent single large PDFs from dominating cache.
 * This prevents 50MB cache for a single 50MB PDF.
 */
private fun cleanPdfCache(context: android.content.Context) {
    val cacheDir = File(context.cacheDir, "pdf_cache")
    if (!cacheDir.exists()) return

    // Reduced from 50MB to 20MB to prevent large PDFs from filling entire cache
    // and to encourage cleanup of older cached files
    val maxCacheSizeMb = 20L
    val maxCacheSizeBytes = maxCacheSizeMb * 1024 * 1024

    val files = cacheDir.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".pdf") }
        ?.sortedBy { it.lastModified() } // oldest first
        ?: return

    var totalSize = files.sumOf { it.length() }

    // Aggressively delete old files if over limit
    for (file in files) {
        if (totalSize <= maxCacheSizeBytes) break
        totalSize -= file.length()
        file.delete()
        android.util.Log.d("AppNavigation", "Deleted old cache file: ${file.name} (totalCacheSize: ${totalSize / 1024 / 1024}MB)")
    }

    // Also clean up any cache files older than 12 hours for additional cleanup
    val cutoffTime = System.currentTimeMillis() - (12 * 60 * 60 * 1000) // 12 hours
    files.filter { it.lastModified() < cutoffTime }.forEach { oldFile ->
        oldFile.delete()
        android.util.Log.d("AppNavigation", "Auto-deleted aged cache file: ${oldFile.name}")
    }
}

private fun safeNavigate(
    navController: NavHostController,
    route: String?,
    navOptions: (androidx.navigation.NavOptionsBuilder.() -> Unit)? = null
) {
    if (route.isNullOrBlank()) {
        android.util.Log.w("AppNavigation", "Navigation skipped: empty route")
        return
    }

    try {
        if (navOptions != null) {
            navController.navigate(route, navOptions)
        } else {
            navController.navigate(route)
        }
    } catch (e: IllegalArgumentException) {
        android.util.Log.e("AppNavigation", "Navigation failed for route: $route", e)
    } catch (e: IllegalStateException) {
        android.util.Log.e("AppNavigation", "Navigation state invalid for route: $route", e)
    }
}

private fun navigateToPdfViewer(
    navController: NavHostController,
    uri: Uri?,
    name: String?
) {
    val uriString = uri?.toString().orEmpty()
    if (uriString.isBlank()) {
        android.util.Log.w("AppNavigation", "PDF viewer navigation skipped: empty URI")
        return
    }

    val encodedUri = Uri.encode(uriString)
    val encodedName = Uri.encode(name?.takeIf { it.isNotBlank() } ?: "PDF Document")
    if (encodedUri.isNullOrBlank() || encodedName.isNullOrBlank()) {
        android.util.Log.w("AppNavigation", "PDF viewer navigation skipped: invalid encoded arguments")
        return
    }

    // launchSingleTop: a double tap (or a second trigger) must not stack two viewers,
    // otherwise the first "back" only reveals the second copy of the same viewer.
    safeNavigate(navController, Screen.PdfViewer.createRoute(encodedUri, encodedName)) {
        launchSingleTop = true
    }
}

/**
 * Leaves a PDF viewer exactly once.
 *
 * - Ignored unless the viewer is the active, resumed screen, so a quick second tap or a
 *   back gesture during the exit animation cannot pop an additional screen.
 * - If there is nothing below the viewer (app was opened straight from a PDF), the stack is
 *   replaced with the Tools tab instead of popping into an empty NavHost.
 */
private fun closeViewer(navController: NavHostController, entry: NavBackStackEntry?) {
    if (entry != null && entry.lifecycle.currentState != Lifecycle.State.RESUMED) return
    if (navController.previousBackStackEntry != null) {
        navController.popBackStack()
    } else {
        safeNavigate(navController, Screen.Tools.route) {
            popUpTo(navController.graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }
}

private fun navigateToDocViewer(
    navController: NavHostController,
    uri: Uri?,
    name: String?
) {
    val uriString = uri?.toString().orEmpty()
    if (uriString.isBlank()) {
        android.util.Log.w("AppNavigation", "Doc viewer navigation skipped: empty URI")
        return
    }

    val encodedUri = Uri.encode(uriString)
    val encodedName = Uri.encode(name?.takeIf { it.isNotBlank() } ?: "Document")
    if (encodedUri.isNullOrBlank() || encodedName.isNullOrBlank()) {
        android.util.Log.w("AppNavigation", "Doc viewer navigation skipped: invalid encoded arguments")
        return
    }

    safeNavigate(navController, Screen.DocViewer.createRoute(encodedUri, encodedName))
}

private fun navigateToPdfTool(
    navController: NavHostController,
    tool: String,
    toolUri: Uri?,
    toolName: String?
) {
    val uriString = toolUri?.toString().orEmpty()
    if (uriString.isBlank()) {
        android.util.Log.w("AppNavigation", "Tool navigation skipped for $tool: empty URI")
        return
    }

    val encodedUri = Uri.encode(uriString)
    val encodedName = Uri.encode(toolName?.takeIf { it.isNotBlank() } ?: "PDF Document")
    if (encodedUri.isNullOrBlank() || encodedName.isNullOrBlank()) {
        android.util.Log.w("AppNavigation", "Tool navigation skipped for $tool: invalid encoded arguments")
        return
    }

    when (tool) {
        "compress" -> safeNavigate(navController, "compress?uri=$encodedUri&name=$encodedName")
        "watermark" -> safeNavigate(navController, "watermark?uri=$encodedUri&name=$encodedName")
        "element_editor" -> safeNavigate(navController, Screen.ElementEditorFile.createRoute(encodedUri, encodedName))
        else -> {
            // Any other tool from the viewer's "Open in tool" sheet: hand the file over and open
            // the tool's normal screen, which picks it up on first composition.
            if (tool in sk.pdf.app.util.PendingToolInput.SUPPORTED_IDS) {
                sk.pdf.app.util.PendingToolInput.set(toolUri!!, toolName)
                safeNavigate(navController, Screen.getRouteForToolId(tool))
            }
        }
    }
}

/**
 * URI normalization helper: copies content URIs from external providers to cache for reliable access.
 * Returns FileProvider URI for external content URIs, original URI for FileProvider URIs or file:// URIs.
 * Implements cache size management to prevent 40MB+ accumulation.
 */
private suspend fun normalizeUriToCache(context: android.content.Context, uri: Uri, snackbarHostState: SnackbarHostState, sessionCacheRef: MutableState<File?>): Uri? {
    // Only process content:// URIs that aren't from our FileProvider
    if (uri.scheme != "content") return uri
    if (uri.authority == "${context.packageName}.provider") return uri

    return withContext(Dispatchers.IO) {
        try {
            // Clean cache before adding new file
            cleanPdfCache(context)

            val cacheDir = File(context.cacheDir, "pdf_cache")
            if (!cacheDir.exists()) cacheDir.mkdirs()

            // Generate unique filename based on URI for potential reuse
            val uriHash = uri.toString().hashCode().toLong().toString(16)
            val cacheFile = File(cacheDir, "pdf_${uriHash}.pdf")

            // Check if valid cached copy already exists (same size as source)
            val sourceSize = try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            } catch (e: Exception) { -1L }

            if (cacheFile.exists() && sourceSize > 0 && cacheFile.length() == sourceSize) {
                android.util.Log.d("AppNavigation", "Reusing existing cache file: ${cacheFile.name}")
                sessionCacheRef.value = cacheFile
                return@withContext FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.provider",
                    cacheFile
                )
            }

            // Need to copy - use unique temp file
            val tempFile = File(cacheDir, "pdf_${System.currentTimeMillis()}_${uriHash}.pdf")

            // Try to take persistable permission first (required for media documents provider)
            try {
                val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, takeFlags)
                android.util.Log.d("AppNavigation", "Took persistable permission for: $uri")
            } catch (e: SecurityException) {
                // Permission may not be persistable, continue anyway - temporary grant might work
                android.util.Log.w("AppNavigation", "Could not take persistable permission for $uri: ${e.message}")
            } catch (e: Exception) {
                // Other errors, log and continue
                android.util.Log.w("AppNavigation", "Error taking permission for $uri: ${e.message}")
            }

            // Track if we successfully copied the file
            var copiedSuccessfully = false

            // First attempt: direct input stream open (works for most providers)
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                    copiedSuccessfully = true
                    android.util.Log.d("AppNavigation", "Copied URI to cache via input stream: $uri")
                }
            } catch (e: SecurityException) {
                android.util.Log.w("AppNavigation", "Direct open failed for $uri: ${e.message}")
            } catch (e: IOException) {
                android.util.Log.w("AppNavigation", "IO error opening $uri: ${e.message}")
            } catch (e: Exception) {
                android.util.Log.w("AppNavigation", "Error opening input stream for $uri: ${e.message}")
            }

            // Second attempt: open as file descriptor (works for media documents provider)
            if (!copiedSuccessfully) {
                try {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        java.io.FileInputStream(pfd.fileDescriptor).use { fdInput ->
                            FileOutputStream(tempFile).use { output ->
                                fdInput.copyTo(output)
                            }
                        }
                        copiedSuccessfully = true
                        android.util.Log.d("AppNavigation", "Copied URI to cache via file descriptor: $uri")
                    }
                } catch (e: SecurityException) {
                    android.util.Log.w("AppNavigation", "File descriptor approach failed (SecurityException): ${e.message}")
                } catch (e: IOException) {
                    android.util.Log.w("AppNavigation", "File descriptor approach failed (IOException): ${e.message}")
                } catch (e: Exception) {
                    android.util.Log.w("AppNavigation", "File descriptor approach failed: ${e.message}")
                }
            }

            // Third attempt: query the document and get a fresh URI
            if (!copiedSuccessfully) {
                try {
                    // For media documents, try to get a fresh URI via query
                    val docId = android.provider.DocumentsContract.getDocumentId(uri)
                    val freshUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(uri, docId)

                    if (freshUri != null && freshUri != uri) {
                        android.util.Log.d("AppNavigation", "Trying fresh URI: $freshUri")
                        try {
                            context.contentResolver.openInputStream(freshUri)?.use { input ->
                                FileOutputStream(tempFile).use { output ->
                                    input.copyTo(output)
                                }
                                copiedSuccessfully = true
                                android.util.Log.d("AppNavigation", "Copied using fresh URI")
                            }
                        } catch (e: Exception) {
                            android.util.Log.w("AppNavigation", "Fresh URI approach failed: ${e.message}")
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.w("AppNavigation", "Could not build fresh URI: ${e.message}")
                }
            }

            if (!copiedSuccessfully) {
                throw IllegalStateException("Cannot access PDF file. Permission may have expired or file is no longer accessible.")
            }

            // Verify the temp file was created successfully
            if (!tempFile.exists() || tempFile.length() == 0L) {
                throw IllegalStateException("Failed to copy PDF file to cache")
            }

            // Track this cache file for cleanup when viewer closes
            sessionCacheRef.value = tempFile

            FileProvider.getUriForFile(
                context,
                "${context.packageName}.provider",
                tempFile
            )
        } catch (e: Exception) {
            android.util.Log.e("AppNavigation", "Failed to normalize URI: $uri", e)
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                snackbarHostState.showSnackbar(context.getString(R.string.failed_to_access_pdf, e.message))
            }
            null
        }
    }
}

/**
 * Main navigation component with Bottom Navigation (4 tabs: Home, Tools, Files)
 * and Settings accessible via top bar icon.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavigation(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    startDestination: String = Screen.Home.route,
    initialPdfUri: Uri? = null,
    initialPdfName: String? = null,
    initialDocUri: Uri? = null,
    initialDocName: String? = null
) {
    val context = LocalContext.current
    val actualStartDestination = when {
        initialPdfUri != null -> "pdf_viewer_direct"
        else -> startDestination
    }

    // Handle dynamic URI changes (e.g., from onNewIntent)
    LaunchedEffect(initialPdfUri) {
        if (initialPdfUri != null) {
            // On a cold start pdf_viewer_direct already is the start destination; navigating to
            // it again stacked a second copy, so closing the PDF needed two presses of "back".
            // When it is already showing, the composable simply picks up the new URI.
            if (navController.currentDestination?.route != "pdf_viewer_direct") {
                // Use pdf_viewer_direct route which already has access to initialPdfUri/initialPdfName
                safeNavigate(navController, "pdf_viewer_direct") {
                    launchSingleTop = true
                    // Pop up to Home to avoid building up a large back stack
                    popUpTo(Screen.Home.route) { inclusive = false }
                }
            }
        }
    }

    // External Word documents open straight in the document viewer
    LaunchedEffect(initialDocUri) {
        if (initialDocUri != null) {
            navigateToDocViewer(navController, initialDocUri, initialDocName)
        }
    }

    // Track current route
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    // Bottom bar is ALWAYS visible (main tabs and every tool screen).
    // Any route that is not one of the other tabs / settings counts as a tool, so
    // the "Tools" tab stays highlighted while a tool is open.
    val isToolRoute = currentRoute != null && currentRoute !in listOf(
        Screen.Home.route,
        Screen.Tools.route,
        Screen.Recent.route,
        Screen.Files.route,
        Screen.Settings.route
    )

    // Top bar is shown only on main tabs
    val showTopBar = currentRoute in listOf(
        Screen.Home.route,
        Screen.Tools.route,
        Screen.Recent.route,
        Screen.Files.route
    )

    // Snackbar for URI errors
    val snackbarHostState = remember { SnackbarHostState() }

    // Track session cache file for cleanup when viewer closes
    val sessionCacheFile = remember { mutableStateOf<File?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            // IMPORTANT: never let this outer Scaffold reserve top (status bar) space in the
            // paddingValues it hands to the NavHost. When showTopBar is true, the TopAppBar
            // below already draws/consumes the status bar inset itself and its measured height
            // is what pushes the body down - contentWindowInsets is irrelevant to that. When
            // showTopBar is false (Split, ElementEditor, PdfViewer, ...), each of those screens
            // owns its own Scaffold/TopAppBar and handles the status bar inset itself. If this
            // outer Scaffold also reserved top space for those routes, the inset would be applied
            // twice - once here, once inside the screen - producing the extra gap under the
            // status bar that keeps reappearing screen by screen. Bottom/horizontal safe insets
            // are still reserved here since most non-tab screens don't draw their own bottom bar.
            // IME is explicitly excluded: safeDrawing's bottom already includes it, and screens
            // that need to react to the keyboard (ElementEditor) call Modifier.imePadding()
            // themselves. Reserving it here too meant the content got pushed up by the keyboard
            // height twice - once via this padding, once via the screen's own imePadding() -
            // leaving a gap above the keyboard where the Scaffold's bare (black) background
            // showed through while editing text.
            contentWindowInsets = WindowInsets.safeDrawing.exclude(WindowInsets.ime).only(
                WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
            ),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (showTopBar) {
                    TopAppBar(
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // App Icon
                                Surface(
                                    shape = MaterialTheme.shapes.small,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PictureAsPdf,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(6.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = when (currentRoute) {
                                        Screen.Home.route -> APP_TITLE
                                        Screen.Tools.route -> stringResource(R.string.nav_tab_tools)
                                        Screen.Recent.route -> stringResource(R.string.nav_tab_recent)
                                        Screen.Files.route -> stringResource(R.string.nav_tab_files)
                                        else -> APP_TITLE
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = {
                                    safeNavigate(navController, Screen.Settings.route)
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = stringResource(R.string.settings_title)
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                }
            },
            bottomBar = {
                BottomNavigationBar(
                    navController = navController,
                    currentRoute = currentRoute,
                    isToolRoute = isToolRoute
                )
            }
        ) { paddingValues ->
            NavHost(
                navController = navController,
                startDestination = actualStartDestination,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    // The bottom bar already consumes the navigation-bar inset. Without this,
                    // every screen's own Scaffold / navigationBarsPadding() applies it a
                    // second time and leaves an empty strip above the bottom navigation.
                    .consumeWindowInsets(paddingValues),
                enterTransition = {
                    slideIntoContainer(
                        AnimatedContentTransitionScope.SlideDirection.Left,
                        animationSpec = tween(300)
                    ) + fadeIn(animationSpec = tween(300))
                },
                exitTransition = {
                    slideOutOfContainer(
                        AnimatedContentTransitionScope.SlideDirection.Left,
                        animationSpec = tween(300)
                    ) + fadeOut(animationSpec = tween(300))
                },
                popEnterTransition = {
                    slideIntoContainer(
                        AnimatedContentTransitionScope.SlideDirection.Right,
                        animationSpec = tween(300)
                    ) + fadeIn(animationSpec = tween(300))
                },
                popExitTransition = {
                    slideOutOfContainer(
                        AnimatedContentTransitionScope.SlideDirection.Right,
                        animationSpec = tween(300)
                    ) + fadeOut(animationSpec = tween(300))
                }
            ) {
                // Main Tabs
                composable(Screen.Home.route) {
                    HomeScreen(
                        onOpenPdfViewer = { uri, name ->
                            navigateToPdfViewer(navController, uri, name)
                        },
                        onOpenDocViewer = { uri, name ->
                            navigateToDocViewer(navController, uri, name)
                        },
                        onNavigateToScreen = { screen ->
                            safeNavigate(navController, screen.route)
                        },
                        onShowAllRecent = {
                            safeNavigate(navController, Screen.Recent.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }

                composable(Screen.Tools.route) {
                    ToolsScreen(
                        onNavigateToScreen = { screen ->
                            safeNavigate(navController, screen.route)
                        },
                        onNavigateToRoute = { route ->
                            safeNavigate(navController, route)
                        },
                        onOpenPdfViewer = { uri, name ->
                            navigateToPdfViewer(navController, uri, name)
                        }
                    )
                }

                composable(Screen.Recent.route) {
                    RecentScreen(
                        onOpenPdfViewer = { uri, name ->
                            navigateToPdfViewer(navController, uri, name)
                        },
                        onOpenDocViewer = { uri, name ->
                            navigateToDocViewer(navController, uri, name)
                        }
                    )
                }

                composable(Screen.Files.route) {
                    FilesScreen(
                        onOpenPdfViewer = { uri, name ->
                            navigateToPdfViewer(navController, uri, name)
                        },
                        onOpenDocViewer = { uri, name ->
                            navigateToDocViewer(navController, uri, name)
                        }
                    )
                }

                composable(Screen.Settings.route) {
                    SettingsScreen(
                        onNavigateBack = { navController.popBackStack() }
                    )
                }
                // PDF Viewer with URI parameters - Always uses Legacy viewer for full annotation support
                composable(
                    route = Screen.PdfViewer.route,
                    arguments = listOf(
                        navArgument("uri") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("name") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = "PDF Document"
                        }
                    )
                ) { backStackEntry ->
                    val uriString = backStackEntry.arguments?.getString("uri") ?: ""
                    val name = backStackEntry.arguments?.getString("name") ?: "PDF Document"
                    val rawUri = if (uriString.isNotEmpty()) Uri.parse(Uri.decode(uriString)) else null

                    // URI normalization state
                    var normalizedUri by remember(rawUri) { mutableStateOf<Uri?>(null) }
                    var isNormalizing by remember { mutableStateOf(rawUri != null) }

                    LaunchedEffect(rawUri) {
                        if (rawUri != null) {
                            isNormalizing = true
                            normalizedUri = normalizeUriToCache(context, rawUri, snackbarHostState, sessionCacheFile)
                            isNormalizing = false
                        } else {
                            normalizedUri = null
                        }
                    }

                    // Cleanup cache file when leaving viewer
                    DisposableEffect(Unit) {
                        onDispose {
                            sessionCacheFile.value?.let { cacheFile ->
                                if (cacheFile.exists()) {
                                    cacheFile.delete()
                                    android.util.Log.d("AppNavigation", "Deleted session cache file: ${cacheFile.name}")
                                }
                                sessionCacheFile.value = null
                            }
                        }
                    }

                    // Show loading while normalizing
                    if (isNormalizing) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        return@composable
                    }

                    if (rawUri != null && normalizedUri == null) {
                        LaunchedEffect(rawUri) {
                            navController.popBackStack()
                        }
                        return@composable
                    }

                    PdfViewerScreen(
                        pdfUri = normalizedUri,
                        pdfName = Uri.decode(name),
                        onNavigateBack = { closeViewer(navController, backStackEntry) },
                        onNavigateToTool = { tool, toolUri, toolName ->
                            navigateToPdfTool(navController, tool, toolUri, toolName)
                        }
                    )
                }

                // Direct PDF viewer for intent handling - Always uses Legacy viewer
                composable("pdf_viewer_direct") { directEntry ->
                    // URI normalization state for initialPdfUri
                    var normalizedUri by remember(initialPdfUri) { mutableStateOf<Uri?>(null) }
                    var isNormalizing by remember { mutableStateOf(initialPdfUri != null) }

                    // Track session cache file for cleanup when viewer closes
                    val directSessionCacheFile = remember { mutableStateOf<File?>(null) }

                    LaunchedEffect(initialPdfUri) {
                        if (initialPdfUri != null) {
                            isNormalizing = true
                            normalizedUri = normalizeUriToCache(context, initialPdfUri, snackbarHostState, directSessionCacheFile)
                            isNormalizing = false
                        } else {
                            normalizedUri = null
                        }
                    }

                    // Cleanup cache file when leaving viewer
                    DisposableEffect(Unit) {
                        onDispose {
                            directSessionCacheFile.value?.let { cacheFile ->
                                if (cacheFile.exists()) {
                                    cacheFile.delete()
                                    android.util.Log.d("AppNavigation", "Deleted session cache file: ${cacheFile.name}")
                                }
                                directSessionCacheFile.value = null
                            }
                        }
                    }

                    // Show loading while normalizing
                    if (isNormalizing) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        return@composable
                    }

                    if (initialPdfUri != null && normalizedUri == null) {
                        LaunchedEffect(initialPdfUri) {
                            safeNavigate(navController, Screen.Tools.route) {
                                popUpTo("pdf_viewer_direct") { inclusive = true }
                            }
                        }
                        return@composable
                    }

                    PdfViewerScreen(
                        pdfUri = normalizedUri,
                        pdfName = initialPdfName ?: stringResource(R.string.pdf_document_default_name),
                        onNavigateBack = { closeViewer(navController, directEntry) },
                        onNavigateToTool = { tool, toolUri, toolName ->
                            navigateToPdfTool(navController, tool, toolUri, toolName)
                        }
                    )
                }


                // PDF Tool Screens
                composable(Screen.Merge.route) {
                    MergeScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Split.route) {
                    SplitScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(
                    route = "compress?uri={uri}&name={name}",
                    arguments = listOf(
                        navArgument("uri") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("name") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    )
                ) { backStackEntry ->
                    val uriString = backStackEntry.arguments?.getString("uri") ?: ""
                    val name = backStackEntry.arguments?.getString("name") ?: ""
                    val uri = if (uriString.isNotEmpty()) Uri.parse(uriString) else null

                    CompressScreen(
                        onNavigateBack = { navController.popBackStack() },
                        initialUri = uri,
                        initialName = if (name.isNotEmpty()) Uri.decode(name) else null
                    )
                }

                composable(Screen.Convert.route) {
                    ConvertScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.PdfToImage.route) {
                    PdfToImageScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Extract.route) {
                    ExtractScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Rotate.route) {
                    RotateScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Security.route) {
                    SecurityScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Batch.route) {
                    BatchScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Compare.route) {
                    CompareScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.FillSign.route) {
                    FillSignScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.PdfInspector.route) {
                    InspectorScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Metadata.route) {
                    MetadataScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.PageNumber.route) {
                    PageNumberScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Organize.route) {
                    OrganizeScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Reorder.route) {
                    ReorderScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Unlock.route) {
                    UnlockScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Encrypt.route) {
                    EncryptScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Repair.route) {
                    RepairScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.HtmlToPdf.route) {
                    HtmlToPdfScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.ExtractText.route) {
                    ExtractTextScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(
                    route = "watermark?uri={uri}&name={name}",
                    arguments = listOf(
                        navArgument("uri") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("name") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    )
                ) { backStackEntry ->
                    val uriString = backStackEntry.arguments?.getString("uri") ?: ""
                    val name = backStackEntry.arguments?.getString("name") ?: ""
                    val uri = if (uriString.isNotEmpty()) Uri.parse(uriString) else null

                    WatermarkScreen(
                        onNavigateBack = { navController.popBackStack() },
                        initialUri = uri,
                        initialName = if (name.isNotEmpty()) Uri.decode(name) else null
                    )
                }

                composable(Screen.RemoveJs.route) {
                    RemoveJavaScriptScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.JsView.route) {
                    JsEditorScreen(JsMode.VIEW, onNavigateBack = { navController.popBackStack() })
                }
                composable(Screen.JsEdit.route) {
                    JsEditorScreen(JsMode.EDIT, onNavigateBack = { navController.popBackStack() })
                }
                composable(Screen.JsAdd.route) {
                    JsEditorScreen(JsMode.ADD, onNavigateBack = { navController.popBackStack() })
                }
                composable(Screen.JsDebug.route) {
                    JsEditorScreen(JsMode.DEBUG, onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Sanitize.route) {
                    SanitizeScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Flatten.route) {
                    FlattenScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Crop.route) {
                    CropScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.TonerSaver.route) {
                    TonerSaverScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Bookmarks.route) {
                    BookmarksScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Signatures.route) {
                    SignaturesScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.SignPdf.route) {
                    SignPdfScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.FillForms.route) {
                    FillFormsScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.CreateForm.route) {
                    CreateFormScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Annotate.route) {
                    AnnotationScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.ElementEditor.route) {
                    sk.pdf.app.elementeditor.ui.ElementEditorScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.Redact.route) {
                    val pendingUri = remember { sk.pdf.app.util.PendingToolInput.take()?.first }
                    sk.pdf.app.elementeditor.ui.ElementEditorScreen(
                        onNavigateBack = { navController.popBackStack() },
                        startTool = sk.pdf.app.elementeditor.ui.InkTool.REDACT,
                        initialUri = pendingUri,
                    )
                }

                composable(
                    route = Screen.ElementEditorFile.route,
                    arguments = listOf(
                        navArgument("uri") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null },
                    ),
                ) { backStackEntry ->
                    val uriString = backStackEntry.arguments?.getString("uri")
                    val initialUri = uriString?.let { Uri.parse(Uri.decode(it)) }
                    sk.pdf.app.elementeditor.ui.ElementEditorScreen(
                        onNavigateBack = { navController.popBackStack() },
                        initialUri = initialUri,
                    )
                }

                composable(Screen.DocToPdf.route) {
                    DocToPdfScreen(
                        onNavigateBack = { navController.popBackStack() },
                        onOpenPdfViewer = { uri, name ->
                            navigateToPdfViewer(navController, uri, name)
                        },
                        onCreateBlank = { safeNavigate(navController, Screen.BlankPdf.route) }
                    )
                }

                composable(Screen.PdfToWord.route) {
                    PdfToWordScreen(onNavigateBack = { navController.popBackStack() })
                }

                composable(Screen.BlankPdf.route) {
                    BlankPdfScreen(
                        onNavigateBack = { navController.popBackStack() },
                        onOpenPdfViewer = { uri, name ->
                            navigateToPdfViewer(navController, uri, name)
                        },
                        onEditPdf = { uri, name ->
                            navigateToPdfTool(navController, "element_editor", uri, name)
                        }
                    )
                }

                composable(
                    route = Screen.DocViewer.route,
                    arguments = listOf(
                        navArgument("uri") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("name") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = "Document"
                        }
                    )
                ) { backStackEntry ->
                    val uriString = backStackEntry.arguments?.getString("uri") ?: ""
                    val name = backStackEntry.arguments?.getString("name") ?: "Document"
                    if (uriString.isEmpty()) {
                        LaunchedEffect(Unit) { navController.popBackStack() }
                    } else {
                        DocxViewerScreen(
                            uriString = Uri.decode(uriString),
                            displayName = Uri.decode(name),
                            onNavigateBack = { navController.popBackStack() },
                            onOpenPdfViewer = { uri, pdfName ->
                                navigateToPdfViewer(navController, uri, pdfName)
                            }
                        )
                    }
                }

                composable(
                    route = Screen.ImageTools.route,
                    arguments = listOf(
                        navArgument("operation") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = "resize"
                        }
                    )
                ) { backStackEntry ->
                    val operation = backStackEntry.arguments?.getString("operation") ?: "resize"
                    ImageToolsScreen(
                        initialOperation = operation,
                        onNavigateBack = { navController.popBackStack() }
                    )
                }

                composable(Screen.PrintStudio.route) {
                    sk.pdf.app.ui.screens.imposition.PrintImpositionStudioScreen(
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    } // End Box
}

/**
 * Bottom Navigation Bar with 4 tabs (Home, Tools, Recent, Files).
 */
@Composable
private fun BottomNavigationBar(
    navController: NavHostController,
    currentRoute: String?,
    isToolRoute: Boolean
) {
    NavigationBar {
        BottomNavTab.entries.forEach { tab ->
            val selected = when (tab) {
                BottomNavTab.HOME -> currentRoute == Screen.Home.route
                BottomNavTab.TOOLS -> currentRoute == Screen.Tools.route || isToolRoute
                BottomNavTab.RECENT -> currentRoute == Screen.Recent.route
                BottomNavTab.FILES -> currentRoute == Screen.Files.route
            }

            val tabTitle = getTabTitle(tab)

            NavigationBarItem(
                icon = {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tabTitle
                    )
                },
                label = { Text(tabTitle) },
                selected = selected,
                onClick = {
                  // A screen with unsaved work (element editor) may ask save / discard first.
                  sk.pdf.app.util.NavigationGuard.run {
                    // Tapping "Tools" while inside a tool goes back to the tools list
                    if (tab == BottomNavTab.TOOLS && isToolRoute &&
                        navController.popBackStack(Screen.Tools.route, false)
                    ) {
                        return@run
                    }

                    val targetRoute = when (tab) {
                        BottomNavTab.HOME -> Screen.Home.route
                        BottomNavTab.TOOLS -> Screen.Tools.route
                        BottomNavTab.RECENT -> Screen.Recent.route
                        BottomNavTab.FILES -> Screen.Files.route
                    }

                    safeNavigate(navController, targetRoute) {
                        // Pop up to start destination to avoid building up a stack
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        // Avoid multiple copies of the same destination
                        launchSingleTop = true
                        // Restore state when reselecting a previously selected item
                        restoreState = true
                    }
                  }
                }
            )
        }
    }
}

@Composable
private fun getTabTitle(tab: BottomNavTab): String {
    return when (tab) {
        BottomNavTab.HOME -> stringResource(R.string.nav_tab_home)
        BottomNavTab.TOOLS -> stringResource(R.string.nav_tab_tools)
        BottomNavTab.RECENT -> stringResource(R.string.nav_tab_recent)
        BottomNavTab.FILES -> stringResource(R.string.nav_tab_files)
    }
}

/** Short app name shown in the top bar. */
private const val APP_TITLE = "PDF"