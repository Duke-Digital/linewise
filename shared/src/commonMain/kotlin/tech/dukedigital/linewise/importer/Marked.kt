package tech.dukedigital.linewise.importer

/**
 * Marked sources (Fountain): every word says which element it belongs to ([Mark]), so
 * paragraphs are the elements themselves rather than guesses from gaps and indents, a cue is a CHARACTER line, and
 * the body is everything after the title page.
 */
internal object Marked {
    fun isMarked(pages: List<PageWords>): Boolean = pages.any { p -> p.words.any { it.mark != null } }

    /** The paragraph's element mark: its first word's. */
    fun mark(p: Paragraph): Mark? = p.lines.firstOrNull()?.words?.firstOrNull()?.mark

    /** One paragraph per element, in order; dual dialogue as a lane block; notes kept apart from the text. */
    fun paragraphs(pages: List<PageWords>): List<Paragraph> {
        val byElement = LinkedHashMap<Int, MutableList<Pair<PageWords, Word>>>()
        for (page in pages) for (w in page.words) {
            val m = w.mark ?: continue
            byElement.getOrPut(m.element) { mutableListOf() } += page to w
        }
        return byElement.values.mapNotNull { placed ->
            val (noteWords, textWords) = placed.partition { it.second.mark?.role == Role.NOTE }
            val notes = notes(lines(noteWords))
            if (textWords.isEmpty()) return@mapNotNull null
            val lines = lines(textWords)
            if (textWords.none { (it.second.mark?.lane ?: 0) > 0 }) return@mapNotNull Paragraph(lines, firstOnPage = false, notes = notes)
            // Dual dialogue: each lane's cue is its label and the rest its speech.
            val lanes = (1..2).mapNotNull { lane ->
                val ls = lines.filter { l -> l.words.first().mark?.lane == lane }
                val cue = ls.firstOrNull { it.words.first().mark?.role == Role.CHARACTER } ?: return@mapNotNull null
                val rest = ls.filter { it !== cue }
                LaneText(cue.text, cue.x0, if (rest.isEmpty()) emptyList() else listOf(LaneChunk(0, rest.map { it.words })))
            }
            Paragraph(lines, firstOnPage = false, lanes = LaneBlock(lanes, lines).takeIf { lanes.size == 2 }, notes = notes)
        }
    }

    /** Words grouped into lines by page, lane and row, in reading order. */
    private fun lines(words: List<Pair<PageWords, Word>>): List<TextLine> =
        words.groupBy { (page, w) -> Triple(page.fileIndex, w.mark?.lane ?: 0, kotlin.math.round(w.y1 * 2)) }
            .entries.sortedWith(compareBy({ it.key.first }, { it.key.third }, { it.key.second }))
            .map { (_, ws) ->
                val sorted = ws.map { it.second }.sortedBy { it.x0 }
                TextLine(ws.first().first, sorted, listOf(Segment(sorted)))
            }

    /** Notes drawn as "[[text]]", perhaps over several lines, back to their texts. */
    private fun notes(lines: List<TextLine>): List<String> {
        if (lines.isEmpty()) return emptyList()
        val all = lines.joinToString(" ") { it.text }
        return Regex("""\[\[(.*?)]]""").findAll(all).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
    }

    /** A CHARACTER line is a cue: the name without its extensions, the dual-dialogue mark or a forcing "@". */
    fun cue(p: Paragraph): CueMatch? {
        val first = p.lines.first()
        if (first.words.first().mark?.role != Role.CHARACTER) return null
        val printed = first.text.trim().removeSuffix("^").trim()
        val label = Screenplay.withoutExtensions(Regex("""\s*\([^()]*\)\s*$""").replace(printed, "").ifEmpty { printed })
        val continued = Regex("""\(\s*cont['’]?d\.?\s*\)""", RegexOption.IGNORE_CASE).containsMatchIn(printed)
        return CueMatch(printed, Cues.normaliseName(label), CueStyle.WHOLE_LINE, continued, "", null)
    }

    /** The body: everything after the title page. */
    fun bounds(paragraphs: List<Paragraph>): IntRange? {
        val start = paragraphs.indexOfFirst { mark(it)?.role != Role.TITLE }
        return if (start < 0) null else start until paragraphs.size
    }
}
