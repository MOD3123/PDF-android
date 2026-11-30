// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.screens

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.pdf.app.R
import sk.pdf.app.domain.operations.OutlineEntry

/** How page bitmaps are tinted in the viewer. */
enum class ViewerColorMode {
    NORMAL, NIGHT, SEPIA;

    fun next(): ViewerColorMode = entries[(ordinal + 1) % entries.size]

    /** Filter applied to rendered pages; null leaves them untouched. */
    fun colorFilter(): ColorFilter? = when (this) {
        NORMAL -> null
        // Inverts to a soft dark grey background with light grey text (not harsh pure black/white)
        NIGHT -> ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    -0.88f, 0f, 0f, 0f, 224f,
                    0f, -0.88f, 0f, 0f, 224f,
                    0f, 0f, -0.88f, 0f, 224f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        // Classic sepia matrix: white pages turn light cream
        SEPIA -> ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    0.393f, 0.769f, 0.189f, 0f, 0f,
                    0.349f, 0.686f, 0.168f, 0f, 0f,
                    0.272f, 0.534f, 0.131f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }
}

/** Colour filter for the viewer's page images; provided by [PdfViewerScreen], read by the page item. */
val LocalPageColorFilter = compositionLocalOf<ColorFilter?> { null }

/** Viewer preferences that persist between sessions (SharedPreferences, per app). */
class ViewerPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("viewer_prefs", Context.MODE_PRIVATE)

    var colorMode: ViewerColorMode
        get() = prefs.getString("color_mode", null)
            ?.let { name -> ViewerColorMode.entries.firstOrNull { it.name == name } }
            ?: ViewerColorMode.NORMAL
        set(value) = prefs.edit().putString("color_mode", value.name).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", false)
        set(value) = prefs.edit().putBoolean("keep_screen_on", value).apply()

    var pageByPage: Boolean
        get() = prefs.getBoolean("page_by_page", false)
        set(value) = prefs.edit().putBoolean("page_by_page", value).apply()
}

/** Table of contents of the PDF. [entries] == null means it is still loading. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutlineSheet(
    entries: List<OutlineEntry>?,
    onSelect: (pageIndex: Int) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Text(
            text = stringResource(R.string.pdf_outline),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        )
        when {
            entries == null -> Text(
                text = stringResource(R.string.label_loading),
                modifier = Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            entries.isEmpty() -> Text(
                text = stringResource(R.string.pdf_outline_empty),
                modifier = Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            else -> LazyColumn(modifier = Modifier.navigationBarsPadding()) {
                itemsIndexed(entries) { _, entry ->
                    val clickable = entry.pageIndex >= 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = clickable) { onSelect(entry.pageIndex) }
                            .padding(
                                start = (24 + 16 * entry.level.coerceAtMost(6)).dp,
                                end = 24.dp,
                                top = 12.dp,
                                bottom = 12.dp
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = entry.title.ifBlank { "—" },
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = if (entry.level == 0) MaterialTheme.typography.bodyLarge
                            else MaterialTheme.typography.bodyMedium,
                            fontWeight = if (entry.level == 0) FontWeight.Medium else FontWeight.Normal,
                            color = if (clickable) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (clickable) {
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = (entry.pageIndex + 1).toString(),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

/** List of all search hits ("Page 3 · match 2"); tapping one jumps to it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchResultsSheet(
    matches: List<SearchMatch>,
    currentIndex: Int,
    onSelect: (matchIndex: Int) -> Unit,
    onDismiss: () -> Unit
) {
    // ordinal of each hit within its own page
    val ordinals = remember(matches) {
        val seen = HashMap<Int, Int>()
        matches.map { m -> seen.merge(m.pageIndex, 1, Int::plus) ?: 1 }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Text(
            text = stringResource(R.string.pdf_search_results_title, matches.size),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        )
        LazyColumn(modifier = Modifier.navigationBarsPadding()) {
            itemsIndexed(matches) { index, match ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(index) }
                        .padding(horizontal = 24.dp, vertical = 14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.pdf_search_result_item, match.pageIndex + 1, ordinals[index]),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (index == currentIndex) FontWeight.Bold else FontWeight.Normal,
                        color = if (index == currentIndex) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface
                    )
                }
                HorizontalDivider()
            }
        }
    }
}


/** All tools that can start with the open PDF already loaded ("Open in tool"). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenInToolSheet(
    onSelect: (toolId: String) -> Unit,
    onDismiss: () -> Unit
) {
    val order = sk.pdf.app.util.PendingToolInput.SUPPORTED_IDS
    val tools = getAllTools().filter { it.id in order }.sortedBy { order.indexOf(it.id) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Text(
            text = stringResource(R.string.pdf_open_in_tool),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        )
        LazyColumn(modifier = Modifier.navigationBarsPadding()) {
            itemsIndexed(tools) { _, tool ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(tool.id) }
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.material3.Icon(
                        tool.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tool.getTitle(), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            tool.getDescription(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
