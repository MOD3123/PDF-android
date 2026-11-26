// Copyright (c) 2026 Shardul Vikram Singh
// Originally from https://github.com/shardulvs/pdfinspector-android (MIT)
// Modifications Copyright 2026 Mano Peniaško - this file has been changed from the original.
// SPDX-License-Identifier: MIT

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package sk.pdf.app.elementeditor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun InspectorDock(
    dock: Dock,
    transparent: Boolean,
    sizeDp: Dp,
    onResizePx: (Float) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val color =
        if (transparent) MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.80f)
        else MaterialTheme.colorScheme.surfaceContainer
    // Large expressive corners on the free edges of the docked sheet.
    val shape =
        if (dock == Dock.BOTTOM) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        else RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)

    if (dock == Dock.BOTTOM) {
        Column(modifier) {
            ResizeHandle(dock, onResizePx)
            Surface(
                modifier = Modifier.fillMaxWidth().height(sizeDp),
                color = color,
                shape = shape,
                tonalElevation = 3.dp,
                shadowElevation = 8.dp,
            ) { content() }
        }
    } else {
        Row(modifier) {
            ResizeHandle(dock, onResizePx)
            Surface(
                modifier = Modifier.width(sizeDp).fillMaxHeight(),
                color = color,
                shape = shape,
                tonalElevation = 3.dp,
                shadowElevation = 8.dp,
            ) { content() }
        }
    }
}

@Composable
private fun ResizeHandle(dock: Dock, onResizePx: (Float) -> Unit) {
    val grip = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    if (dock == Dock.BOTTOM) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, dy ->
                        change.consume()
                        onResizePx(dy)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(width = 44.dp, height = 5.dp).clip(CircleShape).background(grip))
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(24.dp)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, dx ->
                        change.consume()
                        onResizePx(dx)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(width = 5.dp, height = 44.dp).clip(CircleShape).background(grip))
        }
    }
}
