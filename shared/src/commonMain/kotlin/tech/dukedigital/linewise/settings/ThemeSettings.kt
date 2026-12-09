package tech.dukedigital.linewise.settings

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Curated seed colors. ARGB. */
enum class SeedColor(val argb: Long) {
    CURTAIN(0xFF9C2A3A),   // theater-curtain red, the default
    SPOTLIGHT(0xFFC28A00),
    STAGE_GREEN(0xFF3C7A4A),
    LAGOON(0xFF00838F),
    INDIGO(0xFF3F51B5),
    VIOLET(0xFF6B4FA0),
    ORCHID(0xFFA43F8F),
    EMBER(0xFFC25A2B),
    SLATE(0xFF4F6272),
    SAND(0xFF8D7B5F),
}

data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    /** Material You wallpaper colors, where the platform supports them. Falls back to [seed]. */
    val useDynamicColor: Boolean = false,
    val seed: SeedColor = SeedColor.CURTAIN,
    /** Pure black surfaces in dark mode. */
    val amoledBlack: Boolean = false,
    /** In stage directions, highlighted characters' names are bold and in their colour. */
    val markDirections: Boolean = true,
    /**
     * The script's text size in the reader and rehearsal, on top of the system's font size: one
     * of [TEXT_SCALES]. The rest of the app follows the system setting alone.
     */
    val readerTextScale: Float = 1f,
    /**
     * Plain black and white surfaces and text, strong outlines, and characters' colours as marks (the stripe down a
     * line's edge, the name) rather than tinted cards.
     */
    val highContrast: Boolean = false,
) {
    fun toMap(): Map<String, String> = mapOf(
        KEY_MODE to mode.name,
        KEY_DYNAMIC to useDynamicColor.toString(),
        KEY_SEED to seed.name,
        KEY_AMOLED to amoledBlack.toString(),
        KEY_MARK_DIRECTIONS to markDirections.toString(),
        KEY_TEXT_SCALE to readerTextScale.toString(),
        KEY_HIGH_CONTRAST to highContrast.toString(),
    )

    companion object {
        const val KEY_MODE = "theme.mode"
        const val KEY_DYNAMIC = "theme.dynamic"
        const val KEY_SEED = "theme.seed"
        const val KEY_AMOLED = "theme.amoled"
        const val KEY_MARK_DIRECTIONS = "reader.markDirections"
        const val KEY_TEXT_SCALE = "reader.textScale"
        const val KEY_HIGH_CONTRAST = "theme.highContrast"
        /** The reader text sizes offered, from a little smaller to twice the size. */
        val TEXT_SCALES = listOf(0.85f, 1f, 1.15f, 1.3f, 1.5f, 1.75f, 2f)

        /** Reads stored values, falling back to defaults for anything missing or unrecognised. */
        fun fromMap(values: Map<String, String>): ThemeSettings {
            val d = ThemeSettings()
            return ThemeSettings(
                mode = values[KEY_MODE]?.let { v -> ThemeMode.entries.firstOrNull { it.name == v } } ?: d.mode,
                useDynamicColor = values[KEY_DYNAMIC]?.toBooleanStrictOrNull() ?: d.useDynamicColor,
                seed = values[KEY_SEED]?.let { v -> SeedColor.entries.firstOrNull { it.name == v } } ?: d.seed,
                amoledBlack = values[KEY_AMOLED]?.toBooleanStrictOrNull() ?: d.amoledBlack,
                markDirections = values[KEY_MARK_DIRECTIONS]?.toBooleanStrictOrNull() ?: d.markDirections,
                readerTextScale = values[KEY_TEXT_SCALE]?.toFloatOrNull()?.takeIf { it in TEXT_SCALES } ?: d.readerTextScale,
                highContrast = values[KEY_HIGH_CONTRAST]?.toBooleanStrictOrNull() ?: d.highContrast,
            )
        }
    }
}
