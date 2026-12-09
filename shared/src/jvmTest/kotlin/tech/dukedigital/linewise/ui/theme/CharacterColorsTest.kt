package tech.dukedigital.linewise.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.materialkolor.dynamicColorScheme
import tech.dukedigital.linewise.settings.SeedColor
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertTrue

class CharacterColorsTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05; val lb = b.luminance() + 0.05
        return max(la, lb).toDouble() / min(la, lb)
    }

    @Test fun readableOnEverySeedSurface() {
        val bad = mutableListOf<String>()
        for (seed in SeedColor.entries) for (dark in listOf(false, true)) {
            val scheme = dynamicColorScheme(Color(seed.argb), isDark = dark, isAmoled = false)
            for (bg in listOf(scheme.surface, scheme.surfaceContainerHigh, if (dark) Color.Black else Color.White)) {
                CharacterColors.all(dark).forEachIndexed { i, c ->
                    val r = contrast(c, bg)
                    if (r < 4.5) bad += "$seed dark=$dark colour $i: ${"%.2f".format(r)}"
                }
            }
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    /** Custom colours keep their hue but get a lightness that stays readable in every theme. */
    @Test fun customColoursReadableOnEverySeedSurface() {
        val bad = mutableListOf<String>()
        val seeds = (0 until 360 step 15).map { CharacterColors.seedForHue(it.toFloat()) } +
            listOf(0xFFFFFF00, 0xFF00FFFF, 0xFFFFFFFF, 0xFF000000, 0xFF808080)
        for (theme in SeedColor.entries) for (dark in listOf(false, true)) {
            val scheme = dynamicColorScheme(Color(theme.argb), isDark = dark, isAmoled = false)
            for (bg in listOf(scheme.surface, scheme.surfaceContainerLow, scheme.surfaceContainerHigh)) for (seed in seeds) {
                val r = contrast(CharacterColors.text(seed, 0, dark), bg)
                if (r < 4.5) bad += "$theme dark=$dark seed ${seed.toString(16)}: ${"%.2f".format(r)}"
            }
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    /** Text on a highlighted line is readable whatever colour the highlight is. */
    @Test fun highlightTextReadable() {
        val bad = mutableListOf<String>()
        val seeds = (0 until 360 step 15).map { CharacterColors.seedForHue(it.toFloat()) } + CharacterColors.swatches + listOf<Long?>(null)
        for (dark in listOf(false, true)) for (seed in seeds) for (i in 0 until CharacterColors.size) {
            val (bg, fg) = CharacterColors.container(seed, i, dark)
            val r = contrast(fg, bg)
            if (r < 7.0) bad += "dark=$dark seed ${seed?.toString(16)} index $i: ${"%.2f".format(r)}"
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    /** Picking a swatch gives exactly the curated palette colour, in both themes. */
    @Test fun swatchesAreThePalette() {
        CharacterColors.swatches.forEachIndexed { i, seed ->
            for (dark in listOf(false, true)) kotlin.test.assertEquals(CharacterColors.forIndex(i, dark), CharacterColors.text(seed, 5, dark))
        }
    }

    @Test fun coloursHavePlainNames() {
        kotlin.test.assertEquals(ColourName.RED, CharacterColors.nameOfHue(0xFFFF0000))
        kotlin.test.assertEquals(ColourName.GREEN, CharacterColors.nameOfHue(0xFF00A000))
        kotlin.test.assertEquals(ColourName.BLUE, CharacterColors.nameOfHue(0xFF0050FF))
        kotlin.test.assertEquals(ColourName.GREY, CharacterColors.nameOfHue(0xFF808080))
        kotlin.test.assertEquals("#146C2E", CharacterColors.hex(Color(0xFF146C2E)))
        // The palette's own names agree with what its hue says, apart from the two named for their tint.
        val byHue = CharacterColors.swatches.mapIndexed { i, seed -> CharacterColors.nameOf(seed, i) to CharacterColors.nameOfHue(seed) }
        val differ = byHue.filter { (named, hue) -> named != hue && named != ColourName.MAUVE && named != ColourName.OLIVE }
        assertTrue(differ.isEmpty(), differ.toString())
    }
}
