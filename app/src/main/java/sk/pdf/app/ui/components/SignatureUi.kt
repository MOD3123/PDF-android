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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.toShape
import sk.pdf.app.ui.theme.ExpressiveShapes
import androidx.compose.material3.SegmentedButton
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
 * A pad to draw a signature on. This is the only place signatures are drawn (Tools > My
 * signatures); everything else just picks from what is saved. Returns the strokes in pad pixels
 * together with the pen width (also pixels) and colour; SignatureStore.fromDrawing trims and
 * stores them.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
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
    val guide = MaterialTheme.colorScheme.outlineVariant

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = ExpressiveShapes.Container,
        title = {
            Text(
                stringResource(R.string.signature_pad_title),
                style = MaterialTheme.typography.headlineSmallEmphasized
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // The pad stays white: the ink ends up on white paper (or transparent).
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(MaterialTheme.shapes.extraLarge)
                        .background(Color.White)
                        .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraLarge)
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
                        // A signing line, so the signature has something to sit on.
                        val y = size.height * 0.72f
                        drawLine(
                            guide, Offset(size.width * 0.06f, y), Offset(size.width * 0.94f, y),
                            strokeWidth = 2f, cap = StrokeCap.Round,
                        )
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
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(
                                    width = if (i == colorIndex) 3.dp else 1.dp,
                                    color = if (i == colorIndex) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant,
                                    shape = CircleShape,
                                )
                                .clickable { colorIndex = i },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (i == colorIndex) {
                                Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                val widthLabels = listOf(
                    R.string.signature_width_thin,
                    R.string.signature_width_normal,
                    R.string.signature_width_bold,
                )
                androidx.compose.material3.SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    widthLabels.forEachIndexed { i, label ->
                        SegmentedButton(
                            selected = widthIndex == i,
                            onClick = { widthIndex = i },
                            shape = androidx.compose.material3.SegmentedButtonDefaults.itemShape(i, widthLabels.size),
                        ) { Text(stringResource(label), maxLines = 1) }
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.Button(
                enabled = strokes.isNotEmpty(),
                shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                onClick = {
                    val out = strokes.map { s -> s.map { SigPoint(it.x, it.y) } }
                    onDone(out, strokePx, color.toArgb())
                },
            ) { Text(stringResource(R.string.signature_save)) }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = { strokes.clear(); current.clear() },
                    shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.action_clear)) }
                TextButton(
                    onClick = onDismiss,
                    shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.action_cancel)) }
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
 * Pick one of the signatures kept in "My signatures". Signatures are never drawn here: the
 * sheet only chooses. "My signatures" opens the same screen as in Tools (as a full-screen
 * overlay, so whatever is open underneath keeps its state) to draw, rename or delete them.
 */
@OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)
@Composable
fun SignaturePickerDialog(
    onPick: (StoredSignature) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var signatures by remember { mutableStateOf<List<StoredSignature>?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var managing by remember { mutableStateOf(false) }

    LaunchedEffect(refresh) {
        signatures = withContext(Dispatchers.IO) { SignatureStore.list(context) }
    }

    if (managing) {
        sk.pdf.app.ui.screens.SignaturesOverlay(onClose = { managing = false; refresh++ })
    }

    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.signature_pick_title),
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { managing = true }, shapes = androidx.compose.material3.ButtonDefaults.shapes()) {
                    Icon(Icons.Filled.Draw, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.sig_manage))
                }
            }
            Spacer(Modifier.height(8.dp))
            val list = signatures
            when {
                list == null -> Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.LoadingIndicator()
                }
                list.isEmpty() -> Column(
                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(72.dp).background(
                            MaterialTheme.colorScheme.tertiaryContainer,
                            androidx.compose.material3.MaterialShapes.Cookie9Sided.toShape(),
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Draw, null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    Text(stringResource(R.string.sig_pick_empty_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.sig_pick_empty_text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    androidx.compose.material3.Button(
                        onClick = { managing = true },
                        shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.signature_new))
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(list, key = { it.id }) { sig ->
                        androidx.compose.material3.Surface(
                            onClick = { onPick(sig) },
                            shape = MaterialTheme.shapes.largeIncreased,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                SignatureThumbnail(sig, Modifier.width(150.dp).height(68.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(sig.name, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                                    Text(
                                        java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                                            .format(java.util.Date(sig.createdAt)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
