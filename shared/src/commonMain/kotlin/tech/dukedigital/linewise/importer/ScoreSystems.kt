package tech.dukedigital.linewise.importer

/**
 * Score systems printed on text-layer pages. Engraved music keeps its notes in a music
 * font (Maestro, Petrucci, …) in the text layer, beside its bar numbers, part labels ("8 RACE:") and lyric syllables
 * ("Bot-tle Al-ley") in ordinary fonts. Junior actor's scripts (Newsies JR) print songs as systems in the middle of
 * script pages, so the page cannot be dropped whole: each system's band is, and the script around it stays.
 * Sheet music is never read for dialogue.
 */
internal object ScoreSystems {
    private val MUSIC_FONTS = listOf(
        "maestro", "petrucci", "opus", "sonata", "bravura", "engraver", "jazz", "leland", "emmentaler",
        "november", "golden age", "broadway copyist", "finale", "musescore", "lassus", "anastasia",
    )

    /** Fewer music glyphs than this together is a symbol in the text ("♪"), not a system. */
    private const val MIN_SYSTEM_GLYPHS = 8

    fun isMusicFont(name: String?): Boolean {
        // Embedded subsets carry a tag: "HSRAND+Maestro".
        val n = (name ?: return false).substringAfter('+').lowercase()
        return MUSIC_FONTS.any { n.startsWith(it) || n.startsWith(it.replace(" ", "")) }
    }

    /** A vertical stretch of the page in PDF points, measured down from the top. */
    data class Band(val top: Float, val bottom: Float) {
        operator fun contains(y: Float) = y in top..bottom
    }

    /**
     * The bands of [glyphs] taken by score systems: each run of music glyphs, a little above it for the bar number
     * and part label, and below it for the lyrics. The gap between systems is never wider than a lyric line or two,
     * so the bands of one song meet; script text above or below keeps its usual line spacing clear of them.
     */
    fun bands(glyphs: List<Glyph>): List<Band> {
        val music = glyphs.filter { it.text.isNotBlank() && isMusicFont(it.fontName) }
        if (music.size < MIN_SYSTEM_GLYPHS) return emptyList()
        val text = glyphs.filter { it.text.isNotBlank() && !isMusicFont(it.fontName) && it.sizePt > 0f }
        val pitch = (text.map { it.sizePt }.sorted().let { if (it.isEmpty()) 10f else it[it.size / 2] }) * 1.25f
        // Runs of music glyphs, a staff's height or so each.
        val ys = music.map { it.baseline }.sorted()
        val runs = mutableListOf<Pair<Float, Float>>()
        var start = ys.first(); var end = ys.first(); var count = 1
        fun close() { if (count >= MIN_SYSTEM_GLYPHS) runs += start to end }
        for (y in ys.drop(1)) {
            if (y - end > pitch * 1.5f) { close(); start = y; count = 0 }
            end = y; count++
        }
        close()
        // Part labels sit just above the staff (under a line's pitch); lyrics up to two lines below it.
        return runs.map { (t, b) -> Band(t - pitch * 0.85f, b + pitch * 2.2f) }
    }

    /** [glyphs] without the score: the music glyphs and anything printed in a system's band. */
    fun strip(glyphs: List<Glyph>, bands: List<Band>): List<Glyph> = glyphs.filter { g ->
        g.text.isBlank() || (!isMusicFont(g.fontName) && bands.none { g.baseline in it })
    }
}
