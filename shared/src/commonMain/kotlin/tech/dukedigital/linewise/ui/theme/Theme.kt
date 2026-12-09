package tech.dukedigital.linewise.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.materialkolor.rememberDynamicColorScheme
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings

/** Whether this platform can provide wallpaper-based (Material You) color. */
expect fun isDynamicColorSupported(): Boolean

/** The wallpaper-based scheme, or null where unsupported. */
@Composable
expect fun platformDynamicColorScheme(dark: Boolean): ColorScheme?

@Composable
fun ThemeSettings.isDark(): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun LinewiseTheme(settings: ThemeSettings, content: @Composable () -> Unit) {
    val dark = settings.isDark()
    val dynamic = if (settings.useDynamicColor) platformDynamicColorScheme(dark) else null
    val seeded = rememberDynamicColorScheme(
        seedColor = Color(settings.seed.argb),
        isDark = dark,
        isAmoled = settings.amoledBlack,
    )
    val base = dynamic?.let { if (dark && settings.amoledBlack) it.amoled() else it } ?: seeded
    val scheme = if (settings.highContrast) base.highContrast(dark) else base
    androidx.compose.runtime.CompositionLocalProvider(LocalHighContrast provides settings.highContrast) {
        MaterialTheme(colorScheme = scheme, typography = contentDirected, content = content)
    }
}

/** Whether high contrast is on: character highlights become marks instead of tinted cards ([rememberLooks]). */
val LocalHighContrast = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * High contrast: every surface plain white (light) or black (dark), text and outlines in the opposite, so text is
 * at the full 21:1 and cards are drawn by strong outlines rather than shades. The accent colours stay, for buttons
 * and marks.
 */
internal fun ColorScheme.highContrast(dark: Boolean): ColorScheme {
    val bg = if (dark) Color.Black else Color.White
    val fg = if (dark) Color.White else Color.Black
    return copy(
        background = bg, onBackground = fg, surface = bg, onSurface = fg, onSurfaceVariant = fg,
        surfaceVariant = bg, surfaceDim = bg, surfaceBright = bg,
        surfaceContainerLowest = bg, surfaceContainerLow = bg, surfaceContainer = bg,
        surfaceContainerHigh = bg, surfaceContainerHighest = bg,
        outline = fg, outlineVariant = fg,
        // No tint on raised bars and sheets: they stay plain, set apart by their edges.
        surfaceTint = bg,
    )
}

/** Pure black backgrounds for OLED screens, keeping containers slightly raised so they stay visible. */
internal fun ColorScheme.amoled(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0B0B0B),
    surfaceDim = Color.Black,
)

/**
 * Every text style takes its direction from its own words: a script line in English reads left
 * to right in a Hebrew or Arabic app, and the other way round, with its punctuation at the right end.
 */
private val contentDirected: androidx.compose.material3.Typography = androidx.compose.material3.Typography().let { t ->
    fun androidx.compose.ui.text.TextStyle.d() = copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content)
    t.copy(
        displayLarge = t.displayLarge.d(), displayMedium = t.displayMedium.d(), displaySmall = t.displaySmall.d(),
        headlineLarge = t.headlineLarge.d(), headlineMedium = t.headlineMedium.d(), headlineSmall = t.headlineSmall.d(),
        titleLarge = t.titleLarge.d(), titleMedium = t.titleMedium.d(), titleSmall = t.titleSmall.d(),
        bodyLarge = t.bodyLarge.d(), bodyMedium = t.bodyMedium.d(), bodySmall = t.bodySmall.d(),
        labelLarge = t.labelLarge.d(), labelMedium = t.labelMedium.d(), labelSmall = t.labelSmall.d(),
    )
}
