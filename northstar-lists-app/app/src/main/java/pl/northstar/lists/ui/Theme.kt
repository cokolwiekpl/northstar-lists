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
 * The blue accent is shared with Northstar Boards; apart from it the app stays calm:
 * light cards on a warm neutral background, with no coloured title bar.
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
    accent = Color(0xFF7D9BFF),
    onAccent = Color(0xFF0E1220),
    card = Color(0xFF1D2027),
    cardDone = Color(0xFF17191F),
    cardBorder = Color(0xFF2A2E37),
    monogram = Color(0xFF26304D),
    onMonogram = Color(0xFFC9D5FF),
    field = Color(0xFF1D2027),
    handle = Color(0xFF5D6270),
    done = Color(0xFF6E7380),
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
    onBackground = Color(0xFF1B1D22),
    surface = Color(0xFFF5F5F1),
    onSurface = Color(0xFF1B1D22),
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
    primary = Color(0xFF7D9BFF),
    onPrimary = Color(0xFF0E1220),
    primaryContainer = Color(0xFF26304D),
    onPrimaryContainer = Color(0xFFC9D5FF),
    secondary = Color(0xFFB4BED8),
    onSecondary = Color(0xFF1E2638),
    secondaryContainer = Color(0xFF26304D),
    onSecondaryContainer = Color(0xFFC9D5FF),
    background = Color(0xFF121418),
    onBackground = Color(0xFFE6E7EA),
    surface = Color(0xFF121418),
    onSurface = Color(0xFFE6E7EA),
    surfaceVariant = Color(0xFF1D2027),
    onSurfaceVariant = Color(0xFF9DA2AE),
    surfaceContainerLowest = Color(0xFF0E1013),
    surfaceContainerLow = Color(0xFF17191F),
    surfaceContainer = Color(0xFF1D2027),
    surfaceContainerHigh = Color(0xFF242832),
    surfaceContainerHighest = Color(0xFF2E333E),
    outline = Color(0xFF6E7380),
    outlineVariant = Color(0xFF2A2E37),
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
