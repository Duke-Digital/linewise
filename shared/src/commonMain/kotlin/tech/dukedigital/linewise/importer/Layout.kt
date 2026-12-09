package tech.dukedigital.linewise.importer

import kotlin.math.abs
import kotlin.math.max

/** A run of words on one line separated from its neighbours by a wide gap (a column or a lane). */
data class Segment(val words: List<Word>) {
    val x0: Float = words.minOf { it.x0 }
    val x1: Float = words.maxOf { it.x1 }
    val text: String = words.joinToString(" ") { it.text }
}

/** One printed line on a page. */
data class TextLine(
    val page: PageWords,
    val words: List<Word>,
    val segments: List<Segment>,
) {
    val x0: Float = words.first().x0
    val x1: Float = words.maxOf { it.x1 }
    val y0: Float = words.minOf { it.y0 }
    val y1: Float = words.maxOf { it.y1 }
    val y: Float get() = (y0 + y1) / 2
    val height: Float get() = y1 - y0
    val text: String = words.joinToString(" ") { it.text }

    /** Share of letters in italic words, or null when the source has no style information. */
    val italicShare: Float? = styleShare { it.italic }
    val boldShare: Float? = styleShare { it.bold }

    private fun styleShare(pick: (Word) -> Boolean?): Float? {
        if (words.any { pick(it) == null }) return null
        val total = words.sumOf { it.text.length }.coerceAtLeast(1)
        return words.filter { pick(it) == true }.sumOf { it.text.length }.toFloat() / total
    }

    val box: tech.dukedigital.linewise.model.Box
        get() = tech.dukedigital.linewise.model.Box(x0, y0, x1, y1)
}

object Layout {
    /** Groups a page's words into lines by vertical centre, then splits lines at wide gaps. */
    fun lines(page: PageWords): List<TextLine> {
        val words = page.words.filter { it.text.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val medianHeight = words.map { it.height }.median().takeIf { it > 0f } ?: 10f

        val rows = mutableListOf<MutableList<Word>>()
        var centre = 0f
        for (w in words.sortedBy { it.cy }) {
            val row = rows.lastOrNull()
            if (row != null && abs(w.cy - centre) < 0.55f * medianHeight) {
                row += w
                centre = row.map { it.cy }.average().toFloat()
            } else {
                rows += mutableListOf(w)
                centre = w.cy
            }
        }

        val sortedRows = rows.map { r -> r.sortedBy { it.x0 } }
        val gaps = sortedRows.flatMap { r -> r.zipWithNext { a, b -> b.x0 - a.x1 } }.filter { it >= 0 }
        val threshold = max(30f, 3.2f * (gaps.median().takeIf { it > 0f } ?: 8f))
        return sortedRows.map { r ->
            val segs = mutableListOf(mutableListOf(r.first()))
            r.zipWithNext { a, b -> if (b.x0 - a.x1 > threshold) segs += mutableListOf(b) else segs.last() += b }
            TextLine(page, r, segs.map { Segment(it) })
        }
    }
}

internal fun List<Float>.median(): Float {
    if (isEmpty()) return 0f
    val s = sorted()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}
