package pl.northstar.lists.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * App-specific colours that the Material colour scheme does not cover.
 * The colours follow the Northstar brand guide: cobalt for actions (ice blue on dark),
 * night navy for text and for the dark theme. Gold is reserved for the star in the logo.
 * Apart from the accent the app stays calm, with no coloured title bar.
 */
data class Palette(
    val accent: Color,
    val onAccent: Color,
    /** Card of a list and of an unchecked item. */
    val card: Color,
    /** Card of a checked item: pushed into the background. */
    val cardDone: Color,
    val cardBorder: Color,
    /** Tile with the first letter of the list name. */
    val monogram: Color,
    val onMonogram: Color,
    /** The field for adding items. */
    val field: Color,
    val handle: Color,
    val done: Color,
)

private val LightPalette = Palette(
    accent = Color(0xFF2F5BD8),
    onAccent = Color.White,
    card = Color.White,
    cardDone = Color(0xFFEFEFEA),
    cardBorder = Color(0xFFE3E3DC),
    monogram = Color(0xFFE6ECFB),
    onMonogram = Color(0xFF23408F),
    field = Color.White,
    handle = Color(0xFFB4B6BC),
    done = Color(0xFF9A9CA3),
)

private val DarkPalette = Palette(
    accent = Color(0xFF8EA9FF),
    onAccent = Color(0xFF101C37),
    card = Color(0xFF1A2748),
    cardDone = Color(0xFF142040),
    cardBorder = Color(0xFF2A3860),
    monogram = Color(0xFF263A78),
    onMonogram = Color(0xFFD5DEFF),
    field = Color(0xFF1A2748),
    handle = Color(0xFF5A6690),
    done = Color(0xFF7480A3),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

private val LightScheme = lightColorScheme(
    primary = Color(0xFF2F5BD8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6ECFB),
    onPrimaryContainer = Color(0xFF23408F),
    secondary = Color(0xFF4F5B78),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6ECFB),
    onSecondaryContainer = Color(0xFF23408F),
    background = Color(0xFFF5F5F1),
    onBackground = Color(0xFF101C37),
    surface = Color(0xFFF5F5F1),
    onSurface = Color(0xFF101C37),
    surfaceVariant = Color(0xFFEBEBE5),
    onSurfaceVariant = Color(0xFF61646C),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5F5F1),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFEBEBE5),
    outline = Color(0xFF9A9CA3),
    outlineVariant = Color(0xFFE3E3DC),
    error = Color(0xFFC0392B),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF8EA9FF),
    onPrimary = Color(0xFF101C37),
    primaryContainer = Color(0xFF263A78),
    onPrimaryContainer = Color(0xFFD5DEFF),
    secondary = Color(0xFFB7C3E4),
    onSecondary = Color(0xFF101C37),
    secondaryContainer = Color(0xFF263A78),
    onSecondaryContainer = Color(0xFFD5DEFF),
    background = Color(0xFF101C37),
    onBackground = Color(0xFFE8ECF8),
    surface = Color(0xFF101C37),
    onSurface = Color(0xFFE8ECF8),
    surfaceVariant = Color(0xFF1A2748),
    onSurfaceVariant = Color(0xFFA3ADC8),
    surfaceContainerLowest = Color(0xFF0C162D),
    surfaceContainerLow = Color(0xFF142040),
    surfaceContainer = Color(0xFF1A2748),
    surfaceContainerHigh = Color(0xFF213058),
    surfaceContainerHighest = Color(0xFF2A3A66),
    outline = Color(0xFF7480A3),
    outlineVariant = Color(0xFF2A3860),
    error = Color(0xFFFF7B6E),
)

/** The app theme; light or dark following the system setting. */
@Composable
fun NorthstarTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    CompositionLocalProvider(LocalPalette provides if (dark) DarkPalette else LightPalette) {
        MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, content = content)
    }
}
