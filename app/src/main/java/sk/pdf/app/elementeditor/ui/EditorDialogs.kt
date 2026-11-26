// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.elementeditor.ui

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.vector.ImageVector
import sk.pdf.app.ui.theme.ExpressiveShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import sk.pdf.app.R

// Compose's AlertDialog/Dialog opens in its own Android Window, separate from the
// Activity's. That window never hears about our enableEdgeToEdge() call, so it keeps
// whatever default soft-input mode it got and its (otherwise invisible) window
// background flashes black over the area the keyboard is animating into. Forcing
// SOFT_INPUT_ADJUST_RESIZE + decorFitsSystemWindows(true) on just this dialog window
// makes it resize the classic way, independent of the edge-to-edge host Activity
// behind it. Call this once from inside a dialog that hosts a focusable text field.
@Composable
internal fun FixDialogSoftInput() {
    val view = LocalView.current
    LaunchedEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, true)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TextEntryDialog(
    title: String,
    hint: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    var text by remember { mutableStateOf(initial) }
    FixDialogSoftInput()
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = ExpressiveShapes.ContainerLarge,
        icon = { Icon(Icons.Filled.EditNote, contentDescription = null) },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(hint) },
                minLines = 3,
                maxLines = 8,
                shape = ExpressiveShapes.rounded(20.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                enabled = text.isNotBlank(),
                shapes = ButtonDefaults.shapes(),
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(
                        onClick = onDelete,
                        shapes = ButtonDefaults.shapes(),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.action_delete)) }
                }
                TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
    )
}

/**
 * Expressive confirmation dialog. [icon] is shown above the title; a [destructive] action
 * (discarding edits) gets the error colours so it reads as the risky choice.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    icon: ImageVector? = null,
    destructive: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = ExpressiveShapes.ContainerLarge,
        icon = if (icon != null) { { Icon(icon, contentDescription = null) } } else null,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shapes = ButtonDefaults.shapes(),
                colors = if (destructive) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/**
 * "Save changes?" dialog with three outcomes: save, discard, or keep editing (cancel).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UnsavedChangesDialog(
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        shape = ExpressiveShapes.ContainerLarge,
        icon = { Icon(Icons.Filled.Save, contentDescription = null) },
        title = { Text(stringResource(R.string.element_editor_save_changes_title)) },
        text = { Text(stringResource(R.string.element_editor_discard_text)) },
        confirmButton = {
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onDiscard,
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.element_editor_discard)) }
                Button(onClick = onSave, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.action_save))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

// A small pad to draw a signature; the result is a black-on-transparent bitmap
// cropped to the ink, ready to be placed on the page as an image.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SignatureDialog(onDone: (Bitmap) -> Unit, onDismiss: () -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    val current = remember { mutableStateListOf<Offset>() }
    val strokePx = with(LocalDensity.current) { 3.dp.toPx() }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = ExpressiveShapes.ContainerLarge,
        icon = { Icon(Icons.Filled.Draw, contentDescription = null) },
        title = { Text(stringResource(R.string.element_editor_signature_title)) },
        text = {
            // The pad stays white: the ink is black-on-transparent and ends up on a page.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .clip(ExpressiveShapes.rounded(24.dp))
                    .background(Color.White)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, ExpressiveShapes.rounded(24.dp))
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { start ->
                                current.clear()
                                current.add(start)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                current.add(change.position)
                            },
                            onDragEnd = {
                                if (current.isNotEmpty()) strokes.add(current.toList())
                                current.clear()
                            },
                            onDragCancel = { current.clear() },
                        )
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    fun draw(points: List<Offset>) {
                        if (points.isEmpty()) return
                        val path = Path().apply {
                            moveTo(points[0].x, points[0].y)
                            for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                        }
                        drawPath(
                            path, Color.Black,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                    strokes.forEach { draw(it) }
                    draw(current)
                }
                if (strokes.isEmpty() && current.isEmpty()) {
                    Text(
                        stringResource(R.string.element_editor_signature_hint),
                        modifier = Modifier.align(Alignment.Center),
                        color = Color.LightGray,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = strokes.isNotEmpty(),
                onClick = { renderSignature(strokes.toList(), strokePx)?.let(onDone) },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.action_done)) }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = { strokes.clear(); current.clear() },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.action_clear)) }
                TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
    )
}

private fun renderSignature(strokes: List<List<Offset>>, strokePx: Float): Bitmap? {
    val pts = strokes.flatten()
    if (pts.isEmpty()) return null
    val minX = pts.minOf { it.x } - strokePx
    val minY = pts.minOf { it.y } - strokePx
    val w = pts.maxOf { it.x } + strokePx - minX
    val h = pts.maxOf { it.y } + strokePx - minY
    if (w < 2f || h < 2f) return null
    // Small signatures are upscaled so they stay sharp once placed on a page.
    val k = (900f / w).coerceIn(1f, 6f)
    val bmp = Bitmap.createBitmap((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bmp)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
        strokeWidth = strokePx * k
        color = android.graphics.Color.BLACK
    }
    for (s in strokes) {
        if (s.isEmpty()) continue
        val path = android.graphics.Path()
        path.moveTo((s[0].x - minX) * k, (s[0].y - minY) * k)
        if (s.size == 1) path.lineTo((s[0].x - minX) * k + 0.1f, (s[0].y - minY) * k)
        for (i in 1 until s.size) path.lineTo((s[i].x - minX) * k, (s[i].y - minY) * k)
        canvas.drawPath(path, paint)
    }
    return bmp
}