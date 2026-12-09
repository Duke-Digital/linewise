package tech.dukedigital.linewise.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/**
 * Lets text grow only to [max] times its size inside [content]. For Material's date and time pickers, whose cells and
 * clock face are a fixed size: at 200% font their numbers are cut short (seen 2026-12-04). Screen readers still read
 * every value in full.
 */
@Composable
fun CappedFontScale(max: Float = 1.3f, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(max)), content = content)
}
