package tech.dukedigital.linewise.ui.reader

import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.ui.TextFold

/**
 * Search within a script: every place [query] appears in a line, direction, heading or a line
 * inside side-by-side columns, case and accents ignored, in script order. With [wholeWords], only where it stands as
 * whole words: "late" finds "late." but not "later" or "chocolate".
 */
object ReaderSearch {
    /** One match: the item whose text holds it, and where in that text. */
    data class Hit(val item: ItemId, val range: IntRange)

    fun find(doc: ScriptDocument, query: String, wholeWords: Boolean = false): List<Hit> {
        val q = TextFold.of(query.trim())
        if (q.isEmpty()) return emptyList()
        val hits = mutableListOf<Hit>()
        fun scan(id: ItemId, text: String) {
            val t = TextFold.of(text)
            var at = t.indexOf(q)
            while (at >= 0) {
                if (!wholeWords || (!wordAt(t, at - 1) && !wordAt(t, at + q.length)))
                    hits += Hit(id, at until at + q.length)
                at = t.indexOf(q, at + q.length)
            }
        }
        for (p in doc.items) when (val item = p.item) {
            is Item.Line -> scan(item.id, item.text)
            is Item.Direction -> scan(item.id, item.text)
            is Item.Heading -> scan(item.id, item.title)
            is Item.Unclassified -> scan(item.id, item.text)
            is Item.ParallelBlock -> {
                // Column by column, as they are stacked on a phone.
                for (lane in item.lanes) for (line in lane.lines) scan(line.id, line.text)
            }
        }
        return hits
    }

    /**
     * Whether [i] in folded text [t] is part of a word: a letter or digit, or an apostrophe between letters (so "cafe"
     * is not a whole word in "cafe's", but is inside quotation marks).
     */
    private fun wordAt(t: String, i: Int): Boolean {
        val c = t.getOrNull(i) ?: return false
        return c.isLetterOrDigit() || (c == '\'' && t.getOrNull(i + 1)?.isLetter() == true && t.getOrNull(i - 1)?.isLetter() == true)
    }

    /** [hits] grouped by item, each with whether it is the [current] one, for drawing. */
    fun byItem(hits: List<Hit>, current: Int): Map<ItemId, List<Pair<IntRange, Boolean>>> =
        hits.withIndex().groupBy({ it.value.item }, { it.value.range to (it.index == current) })
}
