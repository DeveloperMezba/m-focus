package com.focusguard.phone

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Frosted glass that also works on Android 8-11 (no RenderEffect there).
 * The leaf background never moves, so it is painted once, blurred once, and every glass
 * surface just draws the matching piece of the blurred copy behind itself.
 */
private object Frost {
    var size by mutableStateOf(IntSize.Zero)
    var sharp by mutableStateOf<ImageBitmap?>(null)
    var blurred by mutableStateOf<ImageBitmap?>(null)
    var paintedFor = IntSize.Zero
}

@Composable
fun FrostedBackdrop(modifier: Modifier = Modifier) {
    val size = Frost.size
    LaunchedEffect(size) {
        if (size.width == 0 || size.height == 0 || size == Frost.paintedFor) return@LaunchedEffect
        val (sharp, blurred) = withContext(Dispatchers.Default) {
            val w = 540
            val h = (w.toFloat() * size.height / size.width).roundToInt().coerceIn(270, 1300)
            val picture = paintLeaves(w, h)
            picture to blur(picture)
        }
        Frost.sharp = sharp.asImageBitmap()
        Frost.blurred = blurred.asImageBitmap()
        Frost.paintedFor = size
    }
    Canvas(modifier.onSizeChanged { Frost.size = it }) {
        val image = Frost.sharp
        if (image == null) drawRect(Color(0xFF052A1B))
        else drawImage(image, dstSize = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt()))
    }
}

/** Small copy of the background for the theme picker. */
@Composable
fun FrostedPreview(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        Frost.sharp?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())) }
    }
}

/** Blurred background + light tint + thin bright edge. */
fun Modifier.frostedGlass(shape: Shape, tint: Color = Color(0x1FA8FFD0)): Modifier = composed {
    var position by remember { mutableStateOf(Offset.Zero) }
    this
        .onGloballyPositioned { position = it.positionInRoot() }
        .clip(shape)
        .drawBehind {
            val image = Frost.blurred
            val full = Frost.size
            if (image == null) drawRect(Color(0xFF17452F))
            else drawImage(
                image,
                dstOffset = IntOffset(-position.x.roundToInt(), -position.y.roundToInt()),
                dstSize = full,
            )
        }
        .background(tint)
        .background(Brush.verticalGradient(listOf(Color(0x24FFFFFF), Color(0x0AFFFFFF))))
        .border(1.dp, Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x1AFFFFFF))), shape)
}

// x, y = leaf stem as a fraction of the screen; length as a fraction of the width.
private class Leaf(val x: Float, val y: Float, val length: Float, val angle: Float, val alpha: Int)

private val farLeaves = listOf(
    Leaf(-0.05f, 0.20f, 0.55f, 60f, 190), Leaf(1.06f, 0.10f, 0.50f, -125f, 170),
    Leaf(1.08f, 0.44f, 0.62f, -70f, 200), Leaf(-0.08f, 0.52f, 0.58f, 105f, 170),
    Leaf(0.62f, -0.03f, 0.40f, 165f, 150), Leaf(0.55f, 0.72f, 0.45f, 35f, 110),
    Leaf(0.20f, 0.36f, 0.34f, -20f, 100), Leaf(0.80f, 0.27f, 0.32f, 40f, 110),
)

private val nearLeaves = listOf(
    Leaf(-0.04f, 0.02f, 0.34f, 118f, 235), Leaf(-0.05f, 0.07f, 0.27f, 72f, 210),
    Leaf(1.03f, 0.00f, 0.30f, -128f, 220), Leaf(1.05f, 0.30f, 0.24f, -58f, 200),
    Leaf(-0.05f, 0.74f, 0.33f, 52f, 225), Leaf(-0.02f, 1.02f, 0.62f, 12f, 245),
    Leaf(-0.06f, 0.97f, 0.48f, 55f, 230), Leaf(0.12f, 1.05f, 0.40f, -18f, 215),
    Leaf(1.02f, 1.03f, 0.66f, -20f, 245), Leaf(1.07f, 0.93f, 0.50f, -62f, 230),
    Leaf(0.86f, 1.06f, 0.38f, 16f, 215), Leaf(1.05f, 0.66f, 0.28f, -46f, 205),
)

private fun paintLeaves(w: Int, h: Int): Bitmap {
    val base = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(base)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(
        0f, 0f, w * 0.4f, h.toFloat(),
        intArrayOf(0xFF04190F.toInt(), 0xFF0B3F28.toInt(), 0xFF02120C.toInt()), null, Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    // Soft light patches, like sun coming through the leaves.
    listOf(Triple(0.10f, 0.22f, 0.70f), Triple(0.92f, 0.62f, 0.65f), Triple(0.45f, 0.90f, 0.50f)).forEach { (x, y, r) ->
        paint.shader = RadialGradient(w * x, h * y, w * r, 0x7038D889, 0x0038D889, Shader.TileMode.CLAMP)
        canvas.drawCircle(w * x, h * y, w * r, paint)
    }
    paint.shader = null

    // Far leaves are drawn on the background and then softened, which gives depth.
    farLeaves.forEach { drawLeaf(canvas, it, w, h, veins = false) }
    val soft = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(base, w / 6, h / 6, true), w, h, true)
    val result = soft.copy(Bitmap.Config.ARGB_8888, true)
    val front = AndroidCanvas(result)
    nearLeaves.forEach { drawLeaf(front, it, w, h, veins = true) }
    return result
}

private fun drawLeaf(canvas: AndroidCanvas, leaf: Leaf, w: Int, h: Int, veins: Boolean) {
    val len = leaf.length * w
    val half = len * 0.27f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.save()
    canvas.translate(leaf.x * w, leaf.y * h)
    canvas.rotate(leaf.angle)   // 0 degrees points up

    fun side(direction: Float) = Path().apply {
        moveTo(0f, 0f)
        cubicTo(direction * half * 1.25f, -len * 0.20f, direction * half * 0.95f, -len * 0.70f, len * 0.04f, -len)
        cubicTo(len * 0.05f, -len * 0.65f, -len * 0.02f, -len * 0.30f, 0f, 0f)
        close()
    }
    // Two halves with different shades make the leaf look folded, not flat.
    listOf(-1f to (0xFF1F8F55 to 0xFF0B4A2C), 1f to (0xFF34B872 to 0xFF11643B)).forEach { (direction, colors) ->
        paint.shader = LinearGradient(
            0f, 0f, direction * half, -len,
            colors.second.toInt(), colors.first.toInt(), Shader.TileMode.CLAMP,
        )
        paint.alpha = leaf.alpha
        canvas.drawPath(side(direction), paint)
    }
    paint.shader = null
    if (veins) {
        paint.style = Paint.Style.STROKE
        paint.color = 0xFF9BF0BF.toInt()
        paint.alpha = leaf.alpha / 3
        paint.strokeWidth = 2.2f
        canvas.drawPath(Path().apply { moveTo(0f, 0f); quadTo(len * 0.03f, -len * 0.5f, len * 0.04f, -len * 0.96f) }, paint)
        paint.strokeWidth = 1.1f
        for (i in 1..6) {
            val y = -len * (0.10f + i * 0.11f)
            val reach = half * (0.75f - 0.07f * i)
            for (direction in listOf(-1f, 1f)) {
                canvas.drawPath(Path().apply {
                    moveTo(len * 0.02f, y)
                    quadTo(direction * reach * 0.5f, y - len * 0.04f, direction * reach, y - len * 0.11f)
                }, paint)
            }
        }
    }
    canvas.restore()
}

/** Shrink, three box-blur passes; drawing it scaled up again finishes the smoothing. */
private fun blur(source: Bitmap): Bitmap {
    val w = source.width / 6
    val h = source.height / 6
    val small = Bitmap.createScaledBitmap(source, w, h, true)
    var input = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    val radius = 3
    repeat(3) {
        for (horizontal in listOf(true, false)) {
            val output = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                for (k in -radius..radius) {
                    val px = if (horizontal) (x + k).coerceIn(0, w - 1) else x
                    val py = if (horizontal) y else (y + k).coerceIn(0, h - 1)
                    val c = input[py * w + px]
                    r += (c shr 16) and 0xFF
                    g += (c shr 8) and 0xFF
                    b += c and 0xFF
                }
                val n = radius * 2 + 1
                output[y * w + x] = (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
            }
            input = output
        }
    }
    return Bitmap.createBitmap(input, w, h, Bitmap.Config.ARGB_8888)
}
