package tech.dukedigital.linewise.importer

/**
 * Builds word-box pages from text for parser tests, so no copyrighted script is needed.
 * Each row is placed one line pitch below the previous; [Row.gapBefore] adds blank lines.
 */
data class Row(
    val text: String,
    val x: Float = 200f,
    val gapBefore: Int = 0,
    /** Number of leading words in bold (a cue), or -1 for all. */
    val boldWords: Int = 0,
    val italic: Boolean = false,
    /** Type size against the usual line: 2.5 for a display title. */
    val scale: Float = 1f,
)

class PageBuilder(private val id: String, private val index: Int, private val styled: Boolean) {
    private val words = mutableListOf<Word>()
    private var y = 110f

    fun row(r: Row) {
        y += r.gapBefore * 32f + 16f * (r.scale - 1f)
        var x = r.x
        r.text.split(' ').filter { it.isNotEmpty() }.forEachIndexed { i, w ->
            val width = w.length * 9f * r.scale
            words += Word(
                text = w, x0 = x, y0 = y - 16f * r.scale, x1 = x + width, y1 = y,
                italic = if (styled) r.italic else null,
                bold = if (styled) (r.boldWords < 0 || i < r.boldWords) else null,
            )
            x += width + 6f
        }
        y += 22.7f
    }

    fun build() = PageWords(id, index, if (words.isEmpty()) PageKind.BLANK else PageKind.TEXT, 0.77f, words)
}

fun document(styled: Boolean = true, vararg pages: List<Row>) = DocumentWords(
    "synthetic_play.pdf",
    pages.mapIndexed { i, rows -> PageBuilder("${i + 1}", i, styled).apply { rows.forEach(::row) }.build() },
)

/** Shorthand for a bold inline cue row: cue("DAN", "Hello.") prints "DAN. Hello." */
fun cue(name: String, text: String, gap: Int = 1, x: Float = 200f) =
    Row("$name. $text", x = x, gapBefore = gap, boldWords = name.split(' ').size)

fun dir(text: String, gap: Int = 1, x: Float = 274f) = Row(text, x = x, gapBefore = gap, italic = true)

fun cont(text: String, x: Float = 225f) = Row(text, x = x)
