package com.focusguard.phone

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Palette indices 0-4 are the original themes and must remain stable for saved preferences.
 * The two new appearances are appended so old installations keep their selected palette.
 */
data class Palette(
    val name: String,
    val top: Int, val mid: Int, val bottom: Int,
    val lockTop: Int, val lockMid: Int, val lockBottom: Int,
    val glass: Int, val accent: Int,
)

private fun original(
    name: String,
    top: Int, mid: Int, bottom: Int,
    lockTop: Int = top, lockMid: Int = mid, lockBottom: Int = bottom,
) = Palette(
    name, top, mid, bottom, lockTop, lockMid, lockBottom,
    0x33FFFFFF.toInt(), 0xFFFFFFFF.toInt(),
)

const val AMOLED_BLACK_INDEX = 5
const val FROSTED_GREEN_INDEX = 6

val Palettes = listOf(
    original("Charcoal purple", 0xFF1B1A21.toInt(), 0xFF252330.toInt(), 0xFF2E2A3B.toInt()),
    original("Charcoal", 0xFF1F2024.toInt(), 0xFF25262B.toInt(), 0xFF2A2B30.toInt()),
    original("Gray", 0xFF2A2B30.toInt(), 0xFF34353B.toInt(), 0xFF3E3F46.toInt()),
    original(
        "Ocean", 0xFF0B3A4A.toInt(), 0xFF11566B.toInt(), 0xFF1B7A8C.toInt(),
        0xFF101A1D.toInt(), 0xFF152227.toInt(), 0xFF1B2D33.toInt(),
    ),
    original(
        "Ember", 0xFF3A1A22.toInt(), 0xFF692C38.toInt(), 0xFFA8503C.toInt(),
        0xFF1D1417.toInt(), 0xFF261A1D.toInt(), 0xFF302024.toInt(),
    ),
    Palette(
        "AMOLED Black",
        0xFF000000.toInt(), 0xFF050505.toInt(), 0xFF000000.toInt(),
        0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(),
        0xFF171717.toInt(), 0xFFB8B8B8.toInt(),
    ),
    Palette(
        "Frosted Green",
        0xFF031B12.toInt(), 0xFF064329.toInt(), 0xFF02150E.toInt(),
        0xFF03170F.toInt(), 0xFF042D1C.toInt(), 0xFF010D08.toInt(),
        0x804A936B.toInt(), 0xFF63E6A0.toInt(),
    ),
)

fun gradientFor(idx: Int): Brush {
    val p = Palettes[idx.coerceIn(0, Palettes.lastIndex)]
    return Brush.verticalGradient(listOf(Color(p.top), Color(p.mid), Color(p.bottom)))
}

fun glassColorFor(idx: Int): Color = Color(Palettes[idx.coerceIn(0, Palettes.lastIndex)].glass)
fun accentColorFor(idx: Int): Color = Color(Palettes[idx.coerceIn(0, Palettes.lastIndex)].accent)

/**
 * Lightweight botanical backdrop for the Frosted Green theme.
 * Uses only a vertical gradient and two soft radial glows — no paths, no per-frame allocation.
 */
@Composable
fun FrostedBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFF03170F), Color(0xFF075033), Color(0xFF02140D)),
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color(0x4632D889), Color.Transparent),
                center = Offset(w * 0.15f, h * 0.25f),
                radius = w * 0.7f,
            ),
            radius = w * 0.7f,
            center = Offset(w * 0.15f, h * 0.25f),
        )
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color(0x3A39C87E), Color.Transparent),
                center = Offset(w * 0.85f, h * 0.75f),
                radius = w * 0.6f,
            ),
            radius = w * 0.6f,
            center = Offset(w * 0.85f, h * 0.75f),
        )
    }
}

@Composable
fun FocusTheme(themeIndex: Int, content: @Composable () -> Unit) {
    val palette = Palettes[themeIndex.coerceIn(0, Palettes.lastIndex)]
    val accent = Color(palette.accent)
    val glass = Color(palette.glass)
    val scheme = darkColorScheme(
        primary = accent, onPrimary = Color(0xFF06170F),
        primaryContainer = glass, onPrimaryContainer = Color.White,
        secondaryContainer = glass, onSecondaryContainer = Color.White,
        background = Color(palette.top), onBackground = Color.White,
        surface = glass, onSurface = Color.White,
        surfaceVariant = glass, onSurfaceVariant = Color(0xB3FFFFFF),
        outline = accent.copy(alpha = 0.45f),
        surfaceContainerHigh = Color(palette.mid),
    )
    MaterialTheme(colorScheme = scheme, content = content)
}
