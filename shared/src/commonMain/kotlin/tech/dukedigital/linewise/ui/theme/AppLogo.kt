package tech.dukedigital.linewise.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Draws the "L as margin" mark centred in the canvas, filling [fill] of its side, in [color]. */
internal fun DrawScope.drawMark(paths: List<Pair<androidx.compose.ui.graphics.Path, Float>>, color: Color, fill: Float) {
    val s = size.minDimension * fill / CoverDesign.MARK_EXTENT
    val left = (size.width - CoverDesign.MARK_EXTENT * s) / 2 - CoverDesign.MARK_LEFT * s
    val top = (size.height - CoverDesign.MARK_EXTENT * s) / 2 - CoverDesign.MARK_TOP * s
    translate(left, top) { scale(s, s, pivot = Offset.Zero) { for ((p, a) in paths) drawPath(p, color.copy(alpha = color.alpha * a)) } }
}

@Composable
internal fun rememberMarkPaths() = remember { CoverDesign.markPaths.map { (d, a) -> PathParser().parsePathString(d).toPath() to a } }

/**
 * The app's mark as Android draws a themed icon (asked 2026-12-02): the monochrome glyph in the theme's
 * on-primary-container colour on a primary-container tile, so it follows the chosen theme and Material You.
 */
@Composable
fun AppLogo(size: Dp = 32.dp, modifier: Modifier = Modifier) {
    val paths = rememberMarkPaths()
    val fg = MaterialTheme.colorScheme.onPrimaryContainer
    Box(modifier.size(size).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(size * 0.28f))) {
        Canvas(Modifier.size(size)) { drawMark(paths, fg, 0.62f) }
    }
}
