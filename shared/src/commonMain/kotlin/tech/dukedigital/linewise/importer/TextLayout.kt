package tech.dukedigital.linewise.importer

/**
 * Text files laid out as pages. A text script is placed on US Letter
 * pages in a monospaced type, as a typed script would be, so everything after extraction (layout, cue geometry,
 * structure, review, the source view) works as it does for a PDF. The same pages feed the importer, through
 * [WordBuilder] as a PDF's text layer would, and are drawn into a PDF for the source view.
 */
object TextLayout {
    const val PAGE_WIDTH = 612f
    const val PAGE_HEIGHT = 792f
    const val MARGIN = 54f

    /** Courier's advance is 0.6 of its size. */
    const val ADVANCE = 0.6f

    /** The usual size for typed scripts; smaller only when the file's lines are wider than the page. */
    const val SIZE = 12f

    /** The type face the source-view PDF is drawn in, and the font name the words carry. */
    const val FONT = "Courier"
}

/** One run of text in [TextLayout]'s monospaced type, placed in points from the page's top left. */
data class TextRun(
    val x: Float,
    val baseline: Float,
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    /** The element the run belongs to, from a marked source (Fountain). */
    val mark: Mark? = null,
)

data class TextPage(val runs: List<TextRun>)

/** A text file laid out as pages, in type of [size] points. */
class LaidOutText(val sourceName: String, val size: Float, val pages: List<TextPage>, val title: String? = null) {
    /** The pages as word boxes, built exactly as a PDF text layer's are. Page IDs are stable: "1", "2"… */
    fun words(): DocumentWords = DocumentWords(sourceName, pages.mapIndexed { i, page ->
        WordBuilder.page("${i + 1}", i, glyphs(page), TextLayout.PAGE_WIDTH, TextLayout.PAGE_HEIGHT)
    }, title)

    private fun glyphs(page: TextPage): List<Glyph> {
        val advance = size * TextLayout.ADVANCE
        val out = ArrayList<Glyph>()
        for ((k, run) in page.runs.withIndex()) {
            val font = TextLayout.FONT + when {
                run.bold && run.italic -> "-BoldOblique"
                run.bold -> "-Bold"
                run.italic -> "-Oblique"
                else -> ""
            }
            run.text.forEachIndexed { i, c ->
                out += Glyph(
                    text = c.toString(), x = run.x + i * advance, baseline = run.baseline, width = advance,
                    height = size * 0.7f, fontName = font, italicFlag = run.italic, boldFlag = run.bold,
                    sizePt = size, spaceWidth = advance, mark = run.mark,
                )
            }
            // A word break between runs, unless the next carries straight on (a change of style mid-word: "*late*.").
            val next = page.runs.getOrNull(k + 1)
            val touches = next != null && next.baseline == run.baseline && kotlin.math.abs(next.x - (run.x + run.text.length * advance)) < 0.01f &&
                !run.text.endsWith(" ") && !next.text.startsWith(" ")
            if (!touches) out += Glyph(" ", 0f, 0f, 0f, 0f, null, false, false, 0f, 0f)
        }
        return out
    }
}

enum class TextFormat { PLAIN, FOUNTAIN }

/** Reading a text file's bytes: the encoding, line endings and tabs, and which reader it needs. */
object TextFiles {
    /** File names the importer takes as text. */
    val EXTENSIONS = setOf("txt", "text", "fountain", "spmd")

    fun isText(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    /**
     * The bytes as text: UTF-8 or UTF-16 when a byte order mark says so, UTF-8 when the bytes are valid UTF-8,
     * otherwise Windows-1252 (which older Windows editors save, and which reads Latin-1 too).
     */
    fun decode(bytes: ByteArray): String {
        val text = when {
            bytes.startsWith(0xEF, 0xBB, 0xBF) -> bytes.copyOfRange(3, bytes.size).decodeToString()
            bytes.startsWith(0xFF, 0xFE) -> utf16(bytes, 2, littleEndian = true)
            bytes.startsWith(0xFE, 0xFF) -> utf16(bytes, 2, littleEndian = false)
            else -> runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrElse { windows1252(bytes) }
        }
        return text.replace("\r\n", "\n").replace('\r', '\n')
    }

    /** Tabs to spaces, at stops every [stop] columns. */
    fun expandTabs(line: String, stop: Int = 8): String {
        if ('\t' !in line) return line
        val sb = StringBuilder()
        for (c in line) {
            if (c == '\t') do sb.append(' ') while (sb.length % stop != 0) else sb.append(c)
        }
        return sb.toString()
    }

    private fun ByteArray.startsWith(vararg b: Int) = size >= b.size && b.indices.all { this[it].toInt() and 0xFF == b[it] }

    private fun utf16(bytes: ByteArray, from: Int, littleEndian: Boolean): String {
        val chars = CharArray((bytes.size - from) / 2) { i ->
            val a = bytes[from + 2 * i].toInt() and 0xFF
            val b = bytes[from + 2 * i + 1].toInt() and 0xFF
            (if (littleEndian) (b shl 8) or a else (a shl 8) or b).toChar()
        }
        return chars.concatToString()
    }

    /** The 0x80–0x9F block of Windows-1252; the rest of the bytes are Latin-1. Undefined bytes read as U+FFFD. */
    private const val CP1252_HIGH =
        "€�‚ƒ„…†‡ˆ‰Š‹Œ�Ž��‘’“”•–—˜™š›œ�žŸ"

    private fun windows1252(bytes: ByteArray): String = buildString(bytes.size) {
        for (byte in bytes) {
            val b = byte.toInt() and 0xFF
            append(if (b in 0x80..0x9F) CP1252_HIGH[b - 0x80] else b.toChar())
        }
    }
}

/**
 * Plain text: each character on a monospaced grid, so a typed screenplay's indents become the
 * cue and dialogue geometry the importer learns from PDFs, and a stage play's "NAME: speech" lines read as they do
 * from a PDF. Lines too long for the page wrap under their own indent. A form feed starts a new page.
 */
object PlainText {
    /** Lines up to this wide fit the page at the usual size. */
    private const val COLUMNS = 70

    /** Files with wider lines are set smaller, up to this many columns; longer lines than that wrap. */
    private const val MAX_COLUMNS = 100

    fun layout(text: String, sourceName: String): LaidOutText {
        val raw = text.split('\n').map { TextFiles.expandTabs(it).trimEnd() }
        val columns = columnsFor(raw)
        val size = minOf(TextLayout.SIZE, (TextLayout.PAGE_WIDTH - 2 * TextLayout.MARGIN) / (columns * TextLayout.ADVANCE))
        val advance = size * TextLayout.ADVANCE
        val pitch = size
        val perPage = ((TextLayout.PAGE_HEIGHT - 2 * TextLayout.MARGIN) / pitch).toInt()

        val pages = mutableListOf<TextPage>()
        var runs = mutableListOf<TextRun>()
        var row = 0
        fun newPage() {
            if (runs.isNotEmpty()) pages += TextPage(runs)
            runs = mutableListOf()
            row = 0
        }
        for (line in raw) {
            if ('\u000C' in line) {
                // A form feed is a page break wherever it sits; text either side of it stays.
                val parts = line.split('\u000C')
                parts.forEachIndexed { i, part ->
                    if (i > 0) newPage()
                    if (part.isNotBlank()) for (piece in wrap(part, columns)) {
                        if (row >= perPage) newPage()
                        runs += run(piece, row++, advance, pitch)
                    }
                }
                continue
            }
            if (line.isBlank()) {
                // Blank rows at the top of a page are dropped, as a typist would not leave them.
                if (row > 0) row++
                if (row >= perPage) newPage()
                continue
            }
            for (piece in wrap(line, columns)) {
                if (row >= perPage) newPage()
                runs += run(piece, row++, advance, pitch)
            }
        }
        newPage()
        return LaidOutText(sourceName, size, pages)
    }

    private fun run(line: String, row: Int, advance: Float, pitch: Float): TextRun {
        val indent = line.length - line.trimStart().length
        return TextRun(
            x = TextLayout.MARGIN + indent * advance,
            baseline = TextLayout.MARGIN + (row + 1) * pitch,
            text = line.trimStart(),
        )
    }

    /** The page width in columns: the usual width, or wider for a file whose lines are mostly wider (up to a limit). */
    internal fun columnsFor(lines: List<String>): Int {
        val lengths = lines.filter { it.isNotBlank() }.map { it.length }.sorted()
        if (lengths.isEmpty()) return COLUMNS
        val wide = lengths[((lengths.size - 1) * 0.98).toInt()]
        return wide.coerceIn(COLUMNS, MAX_COLUMNS)
    }

    /** A line broken at spaces to fit [columns], each piece under the line's own indent. */
    internal fun wrap(line: String, columns: Int): List<String> {
        if (line.length <= columns) return listOf(line)
        val indent = line.length - line.trimStart().length
        // An indent that leaves too little room is dropped for the continuation rows.
        val lead = if (columns - indent >= 20) " ".repeat(indent) else ""
        val out = mutableListOf<String>()
        var cur = StringBuilder(line.substring(0, indent))
        var empty = true
        for (word in line.trimStart().split(' ').filter { it.isNotEmpty() }) {
            var w = word
            val room = columns - cur.length - (if (empty) 0 else 1)
            if (w.length > room && !empty) {
                out += cur.toString()
                cur = StringBuilder(lead)
                empty = true
            }
            // A single word longer than a whole row is cut.
            while (cur.length + w.length > columns && columns - cur.length > 0) {
                val take = columns - cur.length
                cur.append(w, 0, take)
                out += cur.toString()
                w = w.substring(take)
                cur = StringBuilder(lead)
                empty = true
            }
            if (!empty) cur.append(' ')
            cur.append(w)
            empty = false
        }
        if (cur.isNotBlank()) out += cur.toString()
        return out
    }
}

/** A text file's bytes to laid-out pages, with the reader its name and contents call for. */
object TextImport {
    fun format(name: String, text: String): TextFormat =
        when (name.substringAfterLast('.', "").lowercase()) {
            "fountain", "spmd" -> TextFormat.FOUNTAIN
            // Fountain is often saved as .txt: its title page or flush-left cues give it away.
            else -> if (Fountain.looksLike(text)) TextFormat.FOUNTAIN else TextFormat.PLAIN
        }

    fun layout(bytes: ByteArray, name: String): LaidOutText {
        val text = TextFiles.decode(bytes)
        return when (format(name, text)) {
            TextFormat.FOUNTAIN -> Fountain.layout(text, name)
            TextFormat.PLAIN -> PlainText.layout(text, name)
        }
    }
}
