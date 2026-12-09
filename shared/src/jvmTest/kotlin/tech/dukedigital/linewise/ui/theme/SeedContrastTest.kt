package tech.dukedigital.linewise.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.materialkolor.dynamicColorScheme
import tech.dukedigital.linewise.settings.SeedColor
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertTrue

/** Every curated seed must give readable text in light, dark and AMOLED schemes (WCAG AA, 4.5:1). */
class SeedContrastTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble() + 0.05
        val lb = b.luminance().toDouble() + 0.05
        return max(la, lb) / min(la, lb)
    }

    @Test fun curatedSeedsMeetTextContrast() {
        val failures = mutableListOf<String>()
        for (seed in SeedColor.entries) for (dark in listOf(false, true)) for (amoled in listOf(false, true)) {
            if (amoled && !dark) continue
            val s = dynamicColorScheme(seedColor = Color(seed.argb), isDark = dark, isAmoled = amoled)
            val pairs = mapOf(
                "onSurface/surface" to (s.onSurface to s.surface),
                "onSurfaceVariant/surface" to (s.onSurfaceVariant to s.surface),
                "onPrimary/primary" to (s.onPrimary to s.primary),
                "onPrimaryContainer/primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
            )
            for ((name, p) in pairs) {
                val c = contrast(p.first, p.second)
                if (c < 4.5) failures += "$seed dark=$dark amoled=$amoled $name = ${"%.2f".format(c)}"
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
