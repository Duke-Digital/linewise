package tech.dukedigital.linewise.ui.theme

/**
 * The generated cover for a script (asked 2026-12-02): artwork for the rehearsal notification, the lock screen and,
 * later, Android Auto. A deep colour picked from the title, so a show looks the same on every phone in the cast, a
 * gentle diagonal gradient, the "L as margin" mark at the top and the title in white at the bottom, shrunk to fit.
 * Platforms draw it from these numbers; sizes are fractions of the square's side.
 */
object CoverDesign {
    /** Deep tones that keep white text above 7:1. */
    val palette: List<Long> = listOf(
        0xFF283593, 0xFF00695C, 0xFF6A1B9A, 0xFFAD1457, 0xFFBF360C,
        0xFF2E7D32, 0xFF4E342E, 0xFF37474F, 0xFF1565C0, 0xFF8E2430,
    )

    /** Pixels on a side. Media sessions scale it; 512 is sharp on a car display and small in memory (about 40 KB as PNG). */
    const val SIZE = 512
    const val MARGIN = 0.09f
    /** The mark's height; it sits at the top left. */
    const val MARK = 0.20f
    const val TITLE_MAX = 0.13f
    const val TITLE_MIN = 0.06f
    const val TITLE_MAX_LINES = 4
    /** How much lighter the top-left corner is than the bottom-right (0 to 1, mixed toward white). */
    const val GRADIENT_LIFT = 0.18f

    /** The cover's colour for [title]: stable across phones and app versions (FNV-1a over the trimmed, lower-cased title). */
    fun colour(title: String): Long {
        var h = 0x811C9DC5.toInt()
        for (c in title.trim().lowercase()) { h = h xor c.code; h *= 0x01000193 }
        return palette[((h % palette.size) + palette.size) % palette.size]
    }

    /** [argb] mixed toward white by [amount]. */
    fun lighter(argb: Long, amount: Float): Long {
        fun ch(shift: Int): Long { val v = (argb shr shift) and 0xFF; return (v + ((255 - v) * amount)).toLong().coerceIn(0, 255) }
        return (0xFFL shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** The mark's paths in a 108-unit square (the launcher icon's monochrome layer), with the alpha of each. */
    val markPaths: List<Pair<String, Float>> = listOf(
        "M36,30a4,4 0,0 1,8 0v38h30a4,4 0,0 1,0 8H40a4,4 0,0 1,-4 -4z" to 1f,
        "M52.5,44h17a2.5,2.5 0,0 1,0 5h-17a2.5,2.5 0,0 1,0 -5z" to 0.5f,
        "M52.5,55h11a2.5,2.5 0,0 1,0 5h-11a2.5,2.5 0,0 1,0 -5z" to 1f,
    )
    /** The part of the 108-unit square the mark fills, so it can be drawn flush with the margin. */
    const val MARK_LEFT = 36f
    const val MARK_TOP = 26f
    const val MARK_EXTENT = 50f
}
