package tech.dukedigital.linewise.model

import kotlinx.serialization.Serializable
import tech.dukedigital.linewise.edit.ScriptDocument

/**
 * A user-defined section: a named range of items, independent of acts and scenes. It may span
 * scenes and overlap other sections. The ends are any kind of item, referenced by ID (never positions);
 * the positions they had are kept only as a fallback for when an end item is deleted.
 */
@Serializable
data class Section(
    val id: SectionId,
    val name: String,
    val start: ItemId,
    val end: ItemId,
    val startPosition: Double,
    val endPosition: Double,
)

object Sections {
    /**
     * The indices in [doc] that [section] covers, first to last, or null when nothing of it is left. An end item
     * that no longer exists falls back to the nearest item inside where it was. Ends given the wrong way round
     * are swapped.
     */
    fun range(doc: ScriptDocument, section: Section): IntRange? {
        if (doc.items.isEmpty()) return null
        var a = doc.indexOf(section.start).takeIf { it >= 0 }
            ?: doc.items.indexOfFirst { it.position >= section.startPosition }.takeIf { it >= 0 }
            ?: return null
        var b = doc.indexOf(section.end).takeIf { it >= 0 }
            ?: doc.items.indexOfLast { it.position <= section.endPosition }.takeIf { it >= 0 }
            ?: return null
        if (a > b) { val t = a; a = b; b = t }
        return a..b
    }

    /** A new section from two items, either way round. */
    fun between(doc: ScriptDocument, id: SectionId, name: String, x: ItemId, y: ItemId): Section? {
        val i = doc.indexOf(x); val j = doc.indexOf(y)
        if (i < 0 || j < 0) return null
        val (a, b) = if (i <= j) i to j else j to i
        return Section(id, name, doc.items[a].item.id, doc.items[b].item.id, doc.items[a].position, doc.items[b].position)
    }

    /** The same section with one end moved to [item]; the ends are reordered if they cross. */
    fun withEnd(doc: ScriptDocument, s: Section, item: ItemId, start: Boolean): Section? {
        val r = range(doc, s) ?: return null
        val other = doc.items[if (start) r.last else r.first].item.id
        return between(doc, s.id, s.name, item, other)
    }

    /** The items an act, scene or song heading covers: to the next heading of the same or a higher level. */
    fun headingRange(doc: ScriptDocument, heading: ItemId): IntRange? {
        val start = doc.indexOf(heading).takeIf { it >= 0 } ?: return null
        val level = (doc.items[start].item as? Item.Heading)?.level ?: return null
        val end = (start + 1 until doc.items.size).firstOrNull { i ->
            val h = doc.items[i].item as? Item.Heading
            h != null && rank(h.level) <= rank(level)
        } ?: doc.items.size
        return start until end
    }

    /** A name to offer for a section starting at [index]: the nearest heading at or above it. */
    fun suggestName(doc: ScriptDocument, index: Int): String? =
        (index downTo 0).firstNotNullOfOrNull { (doc.items.getOrNull(it)?.item as? Item.Heading)?.title }

    private fun rank(l: HeadingLevel) = when (l) { HeadingLevel.ACT -> 0; HeadingLevel.SCENE -> 1; HeadingLevel.SONG -> 2 }
}
