// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sk.pdf.app.R
import sk.pdf.app.domain.signature.StoredSignature
import sk.pdf.app.domain.signature.SigPoint
import sk.pdf.app.domain.signature.SignatureStore

private val InkColors = listOf(
    Color.Black, Color(0xFF0D2A6B), Color(0xFF1565C0), Color(0xFFC62828),
)

// Pen thicknesses offered on the pad, in dp.
private val InkWidthsDp = listOf(2f, 3.5f, 5.5f)

/**
 * A pad to draw a signature on. Returns the strokes in pad pixels together with the pen width
 * (also pixels) and colour; SignatureStore.fromDrawing trims and stores them.
 */
@Composable
fun SignaturePadDialog(
    onDismiss: () -> Unit,
    onDone: (strokes: List<List<SigPoint>>, strokePx: Float, argb: Int) -> Unit,
) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    val current = remember { mutableStateListOf<Offset>() }
    var colorIndex by remember { mutableStateOf(0) }
    var widthIndex by remember { mutableStateOf(1) }
    val density = LocalDensity.current
    val strokePx = with(density) { InkWidthsDp[widthIndex].dp.toPx() }
    val color = InkColors[colorIndex]

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.signature_pad_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // The pad stays white: the ink ends up on white paper (or transparent).
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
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
                                path, color,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                        strokes.forEach { draw(it) }
                        draw(current)
                    }
                    if (strokes.isEmpty() && current.isEmpty()) {
                        Text(
                            stringResource(R.string.signature_pad_hint),
                            modifier = Modifier.align(Alignment.Center),
                            color = Color.LightGray,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    InkColors.forEachIndexed { i, c ->
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(
                                    width = if (i == colorIndex) 3.dp else 1.dp,
                                    color = if (i == colorIndex) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant,
                                    shape = CircleShape,
                                )
                                .clickable { colorIndex = i },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    listOf(
                        R.string.signature_width_thin,
                        R.string.signature_width_normal,
                        R.string.signature_width_bold,
                    ).forEachIndexed { i, label ->
                        FilterChip(
                            selected = widthIndex == i,
                            onClick = { widthIndex = i },
                            label = { Text(stringResource(label), maxLines = 1) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = strokes.isNotEmpty(),
                onClick = {
                    val out = strokes.map { s -> s.map { SigPoint(it.x, it.y) } }
                    onDone(out, strokePx, color.toArgb())
                },
            ) { Text(stringResource(R.string.signature_save)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { strokes.clear(); current.clear() }) {
                    Text(stringResource(R.string.action_clear))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

/** A signature as a small picture on white (so any ink colour is readable in dark mode). */
@Composable
fun SignatureThumbnail(sig: StoredSignature, modifier: Modifier = Modifier) {
    val image = remember(sig.id, sig.strokes.size) {
        SignatureStore.toBitmap(sig, 480, android.graphics.Color.WHITE).asImageBitmap()
    }
    Image(
        bitmap = image,
        contentDescription = sig.name,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White),
        contentScale = ContentScale.Fit,
    )
}

/**
 * Saved signatures to pick from, with "new". A freshly drawn signature is saved in the app
 * first (so it is there next time) and then handed to onPick.
 */
@Composable
fun SignaturePickerDialog(
    onPick: (StoredSignature) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var signatures by remember { mutableStateOf<List<StoredSignature>?>(null) }
    var drawing by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    val defaultName = stringResource(R.string.signature_default_name)

    LaunchedEffect(refresh) {
        signatures = withContext(Dispatchers.IO) { SignatureStore.list(context) }
    }

    if (drawing) {
        SignaturePadDialog(
            onDismiss = { drawing = false },
            onDone = { strokes, strokePx, argb ->
                drawing = false
                val sig = SignatureStore.fromDrawing(
                    name = SignatureStore.nextName(context, defaultName),
                    strokes = strokes, strokePx = strokePx, argb = argb,
                )
                if (sig != null) {
                    SignatureStore.save(context, sig)
                    onPick(sig)
                }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.signature_pick_title)) },
        text = {
            val list = signatures
            when {
                list == null -> Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.signature_loading))
                }
                list.isEmpty() -> Text(stringResource(R.string.signature_none_yet))
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(list, key = { it.id }) { sig ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onPick(sig) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            SignatureThumbnail(sig, Modifier.width(150.dp).height(70.dp))
                            Text(
                                sig.name,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 2,
                            )
                            IconButton(onClick = {
                                SignatureStore.delete(context, sig.id)
                                refresh++
                            }) {
                                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { drawing = true }) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.signature_new))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
