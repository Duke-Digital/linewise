package tech.dukedigital.linewise.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.contrast.Contrast
import com.materialkolor.hct.Hct
import kotlin.math.min

/**
 * Character colours: readable on light and dark surfaces (at least 4.5:1, checked by
 * CharacterColorsTest) and spread in hue so neighbours differ for common colour-vision differences.
 * Colour is never the only signal: the name is always written out.
 *
 * A user's own choice is stored as a seed. Only its hue and colourfulness are kept; the lightness is chosen
 * for the theme, so a colour picked in light mode still reads in dark mode and theming keeps working.
 */
object CharacterColors {
    private val light = listOf(
        0xFF0B57D0, 0xFFB3261E, 0xFF146C2E, 0xFF6F43C0, 0xFF006A6A,
        0xFF9C4400, 0xFFA0136B, 0xFF3949AB, 0xFF5B6300, 0xFF7D5260,
    )
    private val dark = listOf(
        0xFFA8C7FA, 0xFFF2B8B5, 0xFF6DD58C, 0xFFCFBCFF, 0xFF4CDADA,
        0xFFFFB68A, 0xFFFFAFD3, 0xFFBAC3FF, 0xFFC5CC6A, 0xFFEFB8C8,
    )

    val size: Int get() = light.size

    /** The swatches offered in the cast screen, as seeds. They are the palette, so picking one gives its exact colours. */
    val swatches: List<Long> get() = light

    /** The palette colour for the character at [index] in the cast list. */
    fun forIndex(index: Int, dark: Boolean): Color = Color((if (dark) this.dark else light)[wrap(index)])

    internal fun all(dark: Boolean) = (if (dark) this.dark else light).map { Color(it) }

    /** The palette slot for a character: their chosen swatch if they picked one, else their place in the cast. */
    private fun slot(seed: Long?, index: Int): Int? = if (seed == null) wrap(index) else light.indexOf(seed).takeIf { it >= 0 }

    /** The colour of a character's name, for [seed] (null: the palette colour at [index]). */
    fun text(seed: Long?, index: Int, dark: Boolean): Color {
        slot(seed, index)?.let { return forIndex(it, dark) }
        val hct = Hct.fromInt(seed!!.toInt())
        // Pick the tone that keeps 4.5:1 against the lightest (or darkest) surface a theme can use under text.
        // A margin above 4.5: theme surfaces are tinted, so their real contrast is a little lower than their tone suggests.
        val tone = if (dark) Contrast.lighter(DARK_SURFACE_TONE, 5.0).takeIf { it >= 0 } ?: 80.0
        else Contrast.darker(LIGHT_SURFACE_TONE, 5.0).takeIf { it >= 0 }?.let { min(it, 45.0) } ?: 35.0
        return Color(Hct.from(hct.hue, hct.chroma, tone).toInt())
    }

    /** The highlight behind a character's line, and the text colour on it. */
    fun container(seed: Long?, index: Int, dark: Boolean): Pair<Color, Color> {
        val base = slot(seed, index)?.let { light[it] } ?: seed!!
        val hct = Hct.fromInt(base.toInt())
        // Soft and only a little colourful, so long passages stay easy to read.
        val chroma = min(hct.chroma, 36.0)
        val bg = Hct.from(hct.hue, chroma, if (dark) 30.0 else 90.0)
        val fg = Hct.from(hct.hue, min(chroma, 12.0), if (dark) 92.0 else 10.0)
        return Color(bg.toInt()) to Color(fg.toInt())
    }

    /** A seed for a hue picked on the custom slider (0..360), colourful enough to tell apart. */
    fun seedForHue(hue: Float): Long = Hct.from(hue.toDouble(), 48.0, 50.0).toInt().toLong() and 0xFFFFFFFFL

    /** The hue of a seed, for placing the custom slider. */
    fun hueOf(seed: Long): Float = Hct.fromInt(seed.toInt()).hue.toFloat()

    /** Turns a Compose colour into a stored seed. */
    fun seedOf(color: Color): Long = color.toArgb().toLong() and 0xFFFFFFFFL

    /** Names of the palette colours, in palette order, so they can be said and not only seen. */
    private val paletteNames = listOf(
        ColourName.BLUE, ColourName.RED, ColourName.GREEN, ColourName.PURPLE, ColourName.TEAL,
        ColourName.ORANGE, ColourName.MAGENTA, ColourName.INDIGO, ColourName.OLIVE, ColourName.MAUVE,
    )

    /** The name of the colour a character gets for [seed] (null: the palette colour at [index]). */
    fun nameOf(seed: Long?, index: Int): ColourName = slot(seed, index)?.let { paletteNames[it] } ?: nameOfHue(seed!!)

    /** A plain name for any colour, from its hue (ordinary hue wheel, as people name colours). */
    fun nameOfHue(argb: Long): ColourName {
        val r = ((argb shr 16) and 0xFF) / 255f; val g = ((argb shr 8) and 0xFF) / 255f; val b = (argb and 0xFF) / 255f
        val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
        if (max == 0f || d / max < 0.15f) return ColourName.GREY
        val h = when (max) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }.let { if (it < 0) it + 360f else it }
        // Muted oranges and yellows read as brown (Sand, for example).
        if (h in 15f..65f && d / max < 0.45f) return ColourName.BROWN
        return when {
            h < 15f -> ColourName.RED
            h < 40f -> ColourName.ORANGE
            h < 65f -> ColourName.YELLOW
            h < 90f -> ColourName.OLIVE
            h < 155f -> ColourName.GREEN
            h < 185f -> ColourName.TEAL
            h < 205f -> ColourName.CYAN
            h < 225f -> ColourName.BLUE
            h < 250f -> ColourName.INDIGO
            h < 290f -> ColourName.PURPLE
            h < 330f -> ColourName.MAGENTA
            h < 350f -> ColourName.PINK
            else -> ColourName.RED
        }
    }

    /** "#146C2E", for a colour as drawn. */
    fun hex(color: Color): String = "#" + (color.toArgb().toLong() and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

    private fun wrap(index: Int) = ((index % size) + size) % size

    /** Tones of the lightest surface under text in light themes and the lightest container in dark ones. */
    private const val LIGHT_SURFACE_TONE = 94.0
    private const val DARK_SURFACE_TONE = 24.0
}

/** Plain colour names, shown with swatches so nobody has to tell colours apart by sight alone. */
enum class ColourName { RED, ORANGE, BROWN, YELLOW, OLIVE, GREEN, TEAL, CYAN, BLUE, INDIGO, PURPLE, MAGENTA, PINK, MAUVE, GREY }
