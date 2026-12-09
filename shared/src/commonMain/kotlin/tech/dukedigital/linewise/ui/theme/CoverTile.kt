package tech.dukedigital.linewise.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A small copy of the script's generated cover (CoverDesign) for library cards: the same colour and gradient with the
 * mark centred. The title is left out, since it is printed beside the tile and would be unreadable this small.
 * The cover's colours are fixed deep tones, like album art, so they read the same in the light and dark themes.
 */
@Composable
fun CoverTile(title: String, size: Dp = 56.dp, modifier: Modifier = Modifier) {
    val base = CoverDesign.colour(title)
    val top = CoverDesign.lighter(base, CoverDesign.GRADIENT_LIFT)
    val paths = rememberMarkPaths()
    Canvas(modifier.size(size).clip(RoundedCornerShape(size * 0.18f))) {
        drawRect(Brush.linearGradient(listOf(Color(top), Color(base)), Offset.Zero, Offset(this.size.width, this.size.height)))
        drawMark(paths, Color.White, 0.55f)
    }
}
