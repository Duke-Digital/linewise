package tech.dukedigital.linewise.importer

import kotlinx.serialization.Serializable

/**
 * Checks file order against printed page numbers. Proposes an order;
 * never applies one. Continuity checks on running text come with the OCR path.
 */
@Serializable
data class PageOrderReport(
    /** Page IDs in the proposed reading order. Equal to file order when nothing looks wrong. */
    val proposed: List<String>,
    /** True when [proposed] differs from file order. */
    val reordered: Boolean,
    /** Printed page numbers that are missing between the first and last number seen. */
    val missingNumbers: List<Int>,
    /** Printed numbers that appear on more than one page. */
    val duplicateNumbers: List<Int>,
    /** The printed number read on each page (after single misreadings are corrected), by page ID. */
    val printed: Map<String, Int> = emptyMap(),
) {
    /** The page just before printed page [missing], to show where a gap is. */
    fun pageBefore(missing: Int): String? = printed.entries.filter { it.value < missing }.maxByOrNull { it.value }?.key
}

object PageOrder {
    /**
     * @param pageIds page IDs in file order
     * @param printed printed page number per page ID, where one was read
     */
    fun check(pageIds: List<String>, printed: Map<String, Int>): PageOrderReport {
        val numbered = pageIds.filter { it in printed }
        // Too few numbers to judge: trust the file.
        if (numbered.size < 3 || numbered.size < pageIds.size / 3) {
            return PageOrderReport(pageIds, false, emptyList(), emptyList(), printed)
        }
        val nums = corrected(numbered.map { printed.getValue(it) })
        val fixed = numbered.zip(nums).toMap()
        val duplicates = nums.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.sorted()
        // Unnumbered pages between two numbered ones, exactly as many as the numbers between them: those pages
        // carry the numbers, just unreadably (2, ?, ?, 5 has 3 and 4), so the numbers are not missing.
        val inferred = HashSet<Int>()
        val idx = pageIds.withIndex().associate { it.value to it.index }
        for ((a, b) in numbered.zip(numbered.drop(1))) {
            val na = fixed.getValue(a); val nb = fixed.getValue(b)
            val between = idx.getValue(b) - idx.getValue(a) - 1
            if (nb > na && between > 0 && nb - na - 1 == between) (na + 1 until nb).forEach { inferred += it }
        }
        val present = nums.toSet() + inferred
        val missing = (nums.min()..nums.max()).filter { it !in present }

        // Unnumbered pages travel with the numbered page before them (front matter stays at the front).
        val anchorOf = HashMap<String, Double>()
        var last = Double.NEGATIVE_INFINITY
        var offset = 0
        for (id in pageIds) {
            val n = fixed[id]
            if (n != null) { last = n.toDouble(); offset = 0; anchorOf[id] = last } else { offset++; anchorOf[id] = last + offset * 1e-3 }
        }
        val proposed = pageIds.withIndex()
            .sortedWith(compareBy({ anchorOf.getValue(it.value) }, { it.index }))
            .map { it.value }
        return PageOrderReport(proposed, proposed != pageIds, missing, duplicates, fixed)
    }

    /**
     * A single number that breaks an otherwise consecutive run is an OCR misreading, not a moved page:
     * 39, 49, 41 is really 39, 40, 41.
     */
    internal fun corrected(nums: List<Int>): List<Int> = nums.mapIndexed { i, n ->
        val prev = nums.getOrNull(i - 1)
        val next = nums.getOrNull(i + 1)
        if (prev != null && next != null && next == prev + 2 && n != prev + 1) prev + 1 else n
    }
}

/** Arranging pages by hand. */
object PageArrange {
    /**
     * Moves the [selected] pages, keeping their order among themselves, to just after [after], or to the start
     * when [after] is null. Moving a block after one of its own pages leaves it where the rest of the block lands.
     */
    fun move(order: List<String>, selected: Set<String>, after: String?): List<String> {
        if (selected.isEmpty()) return order
        val block = order.filter { it in selected }
        val rest = order.filter { it !in selected }
        // After a page that is itself being moved: put the block after the nearest unmoved page before it.
        val anchor = after?.let { a -> if (a !in selected) a else order.subList(0, order.indexOf(a)).lastOrNull { it !in selected } }
        val at = if (anchor == null) 0 else rest.indexOf(anchor) + 1
        return rest.subList(0, at) + block + rest.subList(at, rest.size)
    }

    /**
     * Gaps in the printed numbering along [order]: after which page, and the numbers missing there. Pages with
     * no printed number are skipped over.
     */
    fun gaps(order: List<String>, printed: Map<String, Int>): Map<String, IntRange> {
        val out = LinkedHashMap<String, IntRange>()
        var last: Pair<String, Int>? = null
        for (id in order) {
            val n = printed[id] ?: continue
            val p = last
            if (p != null && n > p.second + 1) out[p.first] = (p.second + 1) until n
            last = id to n
        }
        return out
    }
}
