package tech.dukedigital.linewise.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class ThemeSettingsTest {
    @Test fun roundTripsThroughStoredValues() {
        val s = ThemeSettings(ThemeMode.DARK, useDynamicColor = true, seed = SeedColor.LAGOON, amoledBlack = true, readerTextScale = 1.5f, highContrast = true)
        assertEquals(s, ThemeSettings.fromMap(s.toMap()))
    }

    @Test fun missingOrUnknownValuesFallBackToDefaults() {
        assertEquals(ThemeSettings(), ThemeSettings.fromMap(emptyMap()))
        val garbled = mapOf(
            ThemeSettings.KEY_MODE to "PURPLE",
            ThemeSettings.KEY_SEED to "NOPE",
            ThemeSettings.KEY_AMOLED to "maybe",
            ThemeSettings.KEY_DYNAMIC to "true",
            ThemeSettings.KEY_TEXT_SCALE to "1.4",
        )
        assertEquals(ThemeSettings(useDynamicColor = true), ThemeSettings.fromMap(garbled))
    }

    @Test fun curatedSeedCountIsWithinSpec() {
        // Eight to twelve curated seeds.
        check(SeedColor.entries.size in 8..12)
    }
}
