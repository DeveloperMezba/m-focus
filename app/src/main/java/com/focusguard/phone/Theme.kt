package com.focusguard.phone

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** Appearance choices. Index 0 is the legacy AMOLED Black setting; index 1 is Frosted Green. */
data class Palette(
    val name: String,
    val top: Int, val mid: Int, val bottom: Int,
    val lockTop: Int, val lockMid: Int, val lockBottom: Int,
    val glass: Int, val accent: Int,
)

val Palettes = listOf(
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
        0x663D936C.toInt(), 0xFF63E6A0.toInt(),
    ),
)

fun gradientFor(idx: Int): Brush {
    val p = Palettes[idx.coerceIn(0, Palettes.lastIndex)]
    return Brush.verticalGradient(listOf(Color(p.top), Color(p.mid), Color(p.bottom)))
}

fun glassColorFor(idx: Int): Color = Color(Palettes[idx.coerceIn(0, Palettes.lastIndex)].glass)
fun accentColorFor(idx: Int): Color = Color(Palettes[idx.coerceIn(0, Palettes.lastIndex)].accent)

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
