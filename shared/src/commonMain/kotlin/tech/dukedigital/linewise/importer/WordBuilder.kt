package tech.dukedigital.linewise.importer

/**
 * One glyph from a PDF text layer, in PDF points with y measured down from the top.
 * Platform extractors (PDFBox on the JVM, PdfBox-Android on the phone) map their glyphs to this,
 * so both build words in exactly the same way.
 */
data class Glyph(
    val text: String,
    val x: Float,
    /** Baseline, from the top of the page. */
    val baseline: Float,
    val width: Float,
    val height: Float,
    val fontName: String?,
    val italicFlag: Boolean,
    val boldFlag: Boolean,
    val sizePt: Float,
    val spaceWidth: Float,
    /** The element the glyph belongs to, from a marked source ([Mark]); null for PDFs. */
    val mark: Mark? = null,
)

object WordBuilder {
    /**
     * One text-layer page: its words without any score systems ([ScoreSystems]). A page that was only score,
     * apart from a running header or page number, is sheet music: kept as an image, as a scanned one would be.
     */
    fun page(id: String, index: Int, all: List<Glyph>, pageWidth: Float, pageHeight: Float): PageWords {
        val aspect = pageWidth / pageHeight
        val glyphs = withoutOverprint(all)
        val bands = ScoreSystems.bands(glyphs)
        // A stray glyph in a music font is never text either.
        val words = words(ScoreSystems.strip(glyphs, bands), pageWidth, pageHeight)
        if (bands.isEmpty()) return PageWords(id, index, if (words.isEmpty()) PageKind.BLANK else PageKind.TEXT, aspect, words)
        val rows = words.map { kotlin.math.round(it.y1 / 10f) }.distinct().size
        if (rows <= MAX_ROWS_BESIDE_SCORE) return PageWords(id, index, PageKind.MUSIC, aspect, emptyList())
        return PageWords(id, index, PageKind.TEXT, aspect, words)
    }

    /**
     * A display title printed twice over itself in two fonts, a few points apart (Newsies JR's song titles:
     * "CARRYING THE BANNER" in one font and "arrying the anner" in another). Sorted by position the two runs
     * interleave letter by letter ("CAaRrRrYyIiNnGg"). Where two runs on nearly the same baseline overlap and one's
     * letters all appear, in order, in the other's, the shorter run is dropped.
     */
    internal fun withoutOverprint(glyphs: List<Glyph>): List<Glyph> {
        val visible = glyphs.filter { it.text.isNotBlank() }
        val runs = visible.groupBy { it.fontName to kotlin.math.round(it.baseline) }.values.filter { it.size >= 4 }
        if (runs.size < 2) return glyphs
        val drop = HashSet<List<Glyph>>()
        for (a in runs) for (b in runs) {
            if (a === b || a in drop || b in drop || a.size > b.size) continue
            val h = maxOf(a.maxOf { it.height }, b.maxOf { it.height })
            if (kotlin.math.abs(a.first().baseline - b.first().baseline) > h * 0.5f) continue
            val ax0 = a.minOf { it.x }; val ax1 = a.maxOf { it.x + it.width }
            val bx0 = b.minOf { it.x }; val bx1 = b.maxOf { it.x + it.width }
            val overlap = minOf(ax1, bx1) - maxOf(ax0, bx0)
            if (overlap < (ax1 - ax0) * 0.8f) continue
            if (isSubsequence(a.sortedBy { it.x }.letters(), b.sortedBy { it.x }.letters())) drop += a
        }
        if (drop.isEmpty()) return glyphs
        val gone = drop.flatten().toHashSet()
        return glyphs.filter { it !in gone }
    }

    private fun List<Glyph>.letters() = joinToString("") { it.text }.filter { it.isLetterOrDigit() }.lowercase()

    private fun isSubsequence(short: String, long: String): Boolean {
        var i = 0
        for (c in long) if (i < short.length && short[i] == c) i++
        return i == short.length && short.length * 10 >= long.length * 7
    }

    /** A header, a page number and a title over the music. */
    private const val MAX_ROWS_BESIDE_SCORE = 3

    /** Groups glyphs into words at spaces and visible gaps, normalised to the 0..1000 page space. */
    fun words(glyphs: List<Glyph>, pageWidth: Float, pageHeight: Float): List<Word> {
        val out = mutableListOf<Word>()
        var cur = mutableListOf<Glyph>()
        fun flush() {
            if (cur.isNotEmpty()) out += toWord(cur, pageWidth, pageHeight)
            cur = mutableListOf()
        }
        for (g in glyphs) {
            if (g.text.isBlank()) { flush(); continue }
            val prev = cur.lastOrNull()
            if (prev != null && prev.mark != g.mark) flush()
            // Split where a gap separates glyphs even if no space character was emitted, or the line changed.
            if (prev != null && (g.x - (prev.x + prev.width) > prev.spaceWidth * 0.6f || kotlin.math.abs(g.baseline - prev.baseline) > prev.height * 0.5f)) flush()
            cur += g
        }
        flush()
        return out
    }

    private fun toWord(gs: List<Glyph>, w: Float, h: Float): Word {
        val x0 = gs.minOf { it.x }
        val x1 = gs.maxOf { it.x + it.width }
        val base = gs.maxOf { it.baseline }
        val height = gs.maxOf { it.height }.coerceAtLeast(1f)
        val name = (gs.first().fontName ?: "").lowercase()
        val italic = "italic" in name || "oblique" in name || gs.first().italicFlag
        val bold = "bold" in name || "black" in name || "heavy" in name || gs.first().boldFlag
        return Word(
            text = gs.joinToString("") { it.text },
            x0 = x0 / w * 1000f, x1 = x1 / w * 1000f,
            y0 = (base - height) / h * 1000f, y1 = base / h * 1000f,
            italic = italic, bold = bold,
            size = gs.first().sizePt / h * 1000f,
            mark = gs.first().mark,
        )
    }
}
