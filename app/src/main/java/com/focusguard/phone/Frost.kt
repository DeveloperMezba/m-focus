package com.focusguard.phone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** Black to green and back to black. The lock screen uses the same colours. */
val FrostedColors = listOf(Color(0xFF010503), Color(0xFF0A4A2E), Color(0xFF052417), Color(0xFF010402))

/** Size of the full-screen background, so glass surfaces can repaint the part behind them. */
private var backdropSize by mutableStateOf(IntSize.Zero)

private fun DrawScope.drawFrostedGradient(full: Size) {
    drawRect(
        Brush.linearGradient(FrostedColors, start = Offset.Zero, end = Offset(full.width * 0.55f, full.height)),
        size = full,
    )
}

@Composable
fun FrostedBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier.onSizeChanged { backdropSize = it }) { drawFrostedGradient(size) }
}

/** Small copy of the background for the theme picker. */
@Composable
fun FrostedPreview(modifier: Modifier = Modifier) {
    Canvas(modifier) { drawFrostedGradient(size) }
}

/** The background behind the surface, a light tint and a thin bright edge. */
fun Modifier.frostedGlass(shape: Shape): Modifier = composed {
    var position by remember { mutableStateOf(Offset.Zero) }
    this
        .onGloballyPositioned { position = it.positionInRoot() }
        .clip(shape)
        .drawBehind {
            val full = Size(backdropSize.width.toFloat(), backdropSize.height.toFloat())
            translate(-position.x, -position.y) { drawFrostedGradient(full) }
        }
        .background(Brush.verticalGradient(listOf(Color(0x2EC8FFE0), Color(0x16C8FFE0))))
        .border(1.dp, Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x1FFFFFFF))), shape)
}

/** The same glass look for cards that sit directly on the background. */
fun Modifier.glassTint(shape: Shape): Modifier = this
    .clip(shape)
    .background(Brush.verticalGradient(listOf(Color(0x2EC8FFE0), Color(0x16C8FFE0))))
    .border(1.dp, Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x1FFFFFFF))), shape)
