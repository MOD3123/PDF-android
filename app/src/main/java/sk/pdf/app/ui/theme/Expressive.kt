// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Material 3 Expressive helpers for the Tools and Recent screens (material3 1.5.0-alpha27).
 *
 * [ExpressiveScope] re-provides the *current* color scheme, shapes and typography but swaps in
 * the expressive [MotionScheme], so every official expressive component inside it (buttons,
 * list items, loading indicator, ...) gets springy spatial motion - without touching the
 * global theme of the rest of the app. To enable it app-wide, use MaterialExpressiveTheme in
 * Theme.kt instead and drop this wrapper.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveScope(content: @Composable () -> Unit) {
    MaterialExpressiveTheme(
        colorScheme = MaterialTheme.colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = MaterialTheme.shapes,
        typography = MaterialTheme.typography,
        content = content
    )
}

/** Spring specs taken from the active [MotionScheme]. */
object ExpressiveMotion {
    /** Fast spatial spring: shape morphs, scale and position changes. */
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    fun <T> spatial(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.fastSpatialSpec()

    /** Default spatial spring: larger movements such as entrances. */
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    fun <T> spatialDefault(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.defaultSpatialSpec()

    /** Effects spring (no overshoot): color and alpha. */
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    fun <T> effects(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.defaultEffectsSpec()
}

object ExpressiveShapes {
    val Container = RoundedCornerShape(28.dp)
    val ContainerLarge = RoundedCornerShape(36.dp)
    val Pill = CircleShape

    /** Rounded shape whose corner radius is safe against negative spring overshoot. */
    fun rounded(corner: Dp): RoundedCornerShape = RoundedCornerShape(corner.coerceAtLeast(0.dp))

    fun rounded(top: Dp, bottom: Dp): RoundedCornerShape = RoundedCornerShape(
        topStart = top.coerceAtLeast(0.dp),
        topEnd = top.coerceAtLeast(0.dp),
        bottomEnd = bottom.coerceAtLeast(0.dp),
        bottomStart = bottom.coerceAtLeast(0.dp)
    )
}

/**
 * Official Material expressive shape (cookie / clover / sunny ...) for icon containers.
 * Pass the item index to alternate shapes for visual rhythm.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun expressiveIconShape(index: Int): Shape {
    val polygons = remember {
        listOf(
            MaterialShapes.Cookie6Sided,
            MaterialShapes.Clover4Leaf,
            MaterialShapes.Cookie9Sided,
            MaterialShapes.Sunny
        )
    }
    return polygons[((index % polygons.size) + polygons.size) % polygons.size].toShape()
}

/** A container / on-container pair with a stronger accent, taken from the active color scheme. */
@Immutable
class ExpressiveTone(
    val container: Color,
    val onContainer: Color,
    val accent: Color,
    val onAccent: Color
)

/** Cycles primary -> tertiary -> secondary so neighbouring sections get distinct colors. */
@Composable
fun expressiveTone(index: Int): ExpressiveTone {
    val c = MaterialTheme.colorScheme
    return when (((index % 3) + 3) % 3) {
        0 -> ExpressiveTone(c.primaryContainer, c.onPrimaryContainer, c.primary, c.onPrimary)
        1 -> ExpressiveTone(c.tertiaryContainer, c.onTertiaryContainer, c.tertiary, c.onTertiary)
        else -> ExpressiveTone(c.secondaryContainer, c.onSecondaryContainer, c.secondary, c.onSecondary)
    }
}
