package tech.dukedigital.linewise.model

/** Rules for notes and highlights, kept free of storage and UI so they can be tested. */
object Annotations {
    /** The text a note or highlight attaches to: a line's or a direction's words; headings and blocks have none. */
    fun textOf(item: Item?): String? = when (item) {
        is Item.Line -> item.text
        is Item.Direction -> item.text
        is Item.Unclassified -> item.text
        else -> null
    }

    /**
     * Where [h] falls in [text] now: its own range while that still holds its quote; otherwise the occurrence of the
     * quote nearest the old start (the line was reworded around it); null when the quote is gone.
     */
    fun place(h: Highlight, text: String): IntRange? {
        if (h.quote.isEmpty()) return null
        if (h.start >= 0 && h.end <= text.length && h.start < h.end && text.substring(h.start, h.end) == h.quote) return h.start until h.end
        // Only whole-word occurrences: "no" must not land inside "not".
        fun wordAt(at: Int) = (at == 0 || !text[at - 1].isLetterOrDigit() || !h.quote.first().isLetterOrDigit()) &&
            (at + h.quote.length == text.length || !text[at + h.quote.length].isLetterOrDigit() || !h.quote.last().isLetterOrDigit())
        var best = -1
        var at = text.indexOf(h.quote)
        while (at >= 0) {
            if (wordAt(at) && (best < 0 || kotlin.math.abs(at - h.start) < kotlin.math.abs(best - h.start))) best = at
            at = text.indexOf(h.quote, at + 1)
        }
        return if (best < 0) null else best until best + h.quote.length
    }

    /** The highlights of one item placed in its current text, in order; ones that no longer fit are left out. */
    fun placed(highlights: List<Highlight>, text: String): List<Pair<IntRange, HighlightColor>> =
        highlights.mapNotNull { h -> place(h, text)?.let { it to h.color } }.sortedBy { it.first.first }

    /**
     * An item's highlights after marking [range] of [text] in [color]: the range is widened to whole words, and any
     * existing highlight it overlaps loses the overlapped part (a highlight split in two keeps both pieces).
     * A null [color] clears the range instead.
     */
    fun mark(existing: List<Highlight>, item: ItemId, text: String, range: IntRange, color: HighlightColor?): List<Highlight> {
        val r = toWords(text, range) ?: return existing
        val kept = existing.flatMap { h ->
            val at = place(h, text) ?: return@flatMap emptyList()
            if (at.last < r.first || at.first > r.last) listOf(at to h.color)
            else listOfNotNull(
                (at.first until r.first).takeIf { !it.isEmpty() }?.let { it to h.color },
                (r.last + 1..at.last).takeIf { !it.isEmpty() }?.let { it to h.color },
            )
        }
        val all = kept + listOfNotNull(color?.let { r to it })
        return all.mapNotNull { (rg, c) -> trimmed(text, rg)?.let { t -> Highlight(item, t.first, t.last + 1, c, text.substring(t.first, t.last + 1)) } }
            .sortedBy { it.start }
    }

    /** [range] widened to the words it touches, without spaces at either end; null if it holds no word. */
    fun toWords(text: String, range: IntRange): IntRange? {
        if (text.isEmpty()) return null
        var a = range.first.coerceIn(0, text.length - 1)
        var b = range.last.coerceIn(0, text.length - 1)
        while (a > 0 && !text[a - 1].isWhitespace()) a--
        while (b < text.length - 1 && !text[b + 1].isWhitespace()) b++
        return trimmed(text, a..b)
    }

    private fun trimmed(text: String, r: IntRange): IntRange? {
        var a = r.first; var b = r.last
        while (a <= b && text[a].isWhitespace()) a++
        while (b >= a && text[b].isWhitespace()) b--
        return if (a > b) null else a..b
    }

    /** The words of [text] with their character ranges, for picking a highlight by word. */
    fun words(text: String): List<IntRange> = Regex("\\S+").findAll(text).map { it.range }.toList()
}
