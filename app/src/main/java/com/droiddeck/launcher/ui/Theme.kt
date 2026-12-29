package com.droiddeck.launcher.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.droiddeck.launcher.R
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import com.droiddeck.launcher.core.AppUiPrefs

data class Palette(
    val background: Color, val surface: Color, val surfaceVariant: Color, val line: Color, val line2: Color,
    val onBackground: Color, val onSurfaceVariant: Color,
    val primary: Color, val onPrimary: Color, val signal: Color,
    /** What a main button is filled with, from one corner to the other: [primary], dark enough for [onPrimary] to be read on it. */
    val fill: Color, val fill2: Color,
    val good: Color, val error: Color = Color(0xFFFF8A80), val warning: Color = Color(0xFFFFB547),
    /** The ring around what the controller is on. */
    val focus: Color = Color.White,
)

object Themes {
    val steam = Palette(
        background = Color(0xFF0E141B), surface = Color(0xFF1A2029), surfaceVariant = Color(0xFF252C37), line = Color(0xFF2B333F), line2 = Color(0xFF3D4754),
        onBackground = Color(0xFFF1F3F5), onSurfaceVariant = Color(0xFF9BA5B0),
        primary = Color(0xFF1A9FFF), onPrimary = Color.White, signal = Color(0xFF1A9FFF), fill = Color(0xFF1375CC), fill2 = Color(0xFF1068B8),
        good = Color(0xFF59BF40),
    )
}

val LocalPalette = staticCompositionLocalOf { Themes.steam }

@Composable
fun DroidDeckTheme(appScale: Int = AppUiPrefs.DEFAULT_SCALE, content: @Composable () -> Unit) {
    val p = Themes.steam
    val baseDensity = LocalDensity.current
    val baseConfiguration = LocalConfiguration.current
    val density = remember(baseDensity, appScale) { scaledAppDensity(baseDensity, appScale) }
    val configuration = remember(baseConfiguration, appScale) { scaledAppConfiguration(baseConfiguration, appScale) }
    CompositionLocalProvider(
        LocalPalette provides p,
        LocalDensity provides density,
        LocalConfiguration provides configuration,
    ) {
        MaterialTheme(colorScheme = p.scheme(), typography = ContentDirected, shapes = Square) {
            FocusGlideHost { ProvideTextStyle(TextStyle(textDirection = TextDirection.Content, fontFamily = Figtree), content) }
        }
    }
}

private fun Palette.scheme() = darkColorScheme(
    primary = primary, onPrimary = onPrimary, secondary = onSurfaceVariant,
    background = background, onBackground = onBackground,
    surface = surface, onSurface = onBackground,
    surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
    surfaceContainerLow = surface, surfaceContainer = surface, surfaceContainerHigh = surfaceVariant, surfaceContainerHighest = surfaceVariant,
    outline = line2, outlineVariant = line,
    error = error,
)

private val Square = androidx.compose.material3.Shapes(Shape12, Shape12, Shape12, Shape12, Shape12)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val Figtree = androidx.compose.ui.text.font.FontFamily(listOf(400, 500, 600, 700, 800, 900).map { w ->
    androidx.compose.ui.text.font.Font(com.droiddeck.launcher.R.font.figtree, androidx.compose.ui.text.font.FontWeight(w),
        variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)))
})

private val ContentDirected = Typography().run {
    fun TextStyle.byContent() = copy(textDirection = TextDirection.Content, fontFamily = Figtree)
    Typography(
        displayLarge.byContent(), displayMedium.byContent(), displaySmall.byContent(),
        headlineLarge.byContent(), headlineMedium.byContent(), headlineSmall.byContent(),
        titleLarge.byContent(), titleMedium.byContent(), titleSmall.byContent(),
        bodyLarge.byContent(), bodyMedium.byContent(), bodySmall.byContent(),
        labelLarge.byContent(), labelMedium.byContent(), labelSmall.byContent(),
    )
}
