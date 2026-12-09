package tech.dukedigital.linewise.importer

/** Removed running headers, footers and page numbers, kept for the Script info screen. */
data class FurnitureResult(
    /** Lines per page, furniture removed, same order as the input. */
    val pages: List<List<TextLine>>,
    /** Normalised furniture text to the number of pages it was removed from. */
    val removed: Map<String, Int>,
    /** Printed page number per page, where one was found. */
    val printedNumbers: Map<String, Int>,
)

object Furniture {
    private const val TOP_BAND = 95f
    private const val BOTTOM_BAND = 925f
    // OCR turns the dashes around page numbers into all sorts of punctuation: "-—- 26 +", "~ 17—".
    private val PAGE_NUMBER = Regex("""^[\s\-–—~=_.»«:+|']*(?:page\s*)?(\d{1,3})[\s\-–—~=_.:+|']*$""", RegexOption.IGNORE_CASE)
    private val ROMAN_PAGE = Regex("""^[ivxl]{1,6}$""", RegexOption.IGNORE_CASE)

    /** Text with digits generalised, so "Act I — 23" and "Act I — 24" count as the same header. */
    fun key(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9 ]"), "").replace(Regex("\\d+"), "#").trim()

    /**
     * The top and bottom bands of one page. Normally the fixed margins, but photographed pages sit anywhere in
     * the frame, so the band also covers the page's own first and last lines when they lie further in.
     */
    private fun bands(lines: List<TextLine>): Pair<Float, Float> {
        if (lines.isEmpty()) return TOP_BAND to BOTTOM_BAND
        val first = lines.minOf { it.y }; val last = lines.maxOf { it.y }
        // Only when the text sits well inside the frame: on an ordinary page the last line is dialogue or a
        // heading, never furniture, so the fixed band stays.
        val top = if (first > TOP_BAND) minOf(first + 12f, 160f) else TOP_BAND
        val bottom = if (last < BOTTOM_BAND - 45f) maxOf(last - 12f, 820f) else BOTTOM_BAND
        return top to bottom
    }

    /**
     * A segment as a page number would read once OCR noise is undone: digits spaced apart ("3 3"), and letters
     * misread for digits inside a number ("I7", "1O").
     */
    internal fun numberText(t: String): String {
        // "Page" misread by one letter before a number: "Puge 47", "Paqe 12", "Pagc 3".
        var s = Regex("""^(\W*)([A-Za-z]{3,5})(?=\s*[0-9IlO|]{1,3}\W*$)""").replace(t) { m ->
            val w = m.groupValues[2]
            if (w.equals("page", true) || (w.length in 3..5 && SongHeadings.editDistance(w.lowercase(), "page") == 1)) m.groupValues[1] + "Page" else m.value
        }
        s = s.replace(Regex("""(?<=\d) (?=\d)"""), "")
        s = s.replace(Regex("""(?<![A-Za-z])[0-9IlO|]{1,3}(?![A-Za-z])""")) { m ->
            if (m.value.any { it.isDigit() }) m.value.map { c -> when (c) { 'I', 'l', '|' -> '1'; 'O' -> '0'; else -> c } }.joinToString("") else m.value
        }
        return s
    }

    fun remove(pages: List<List<TextLine>>): FurnitureResult {
        val pageBands = pages.map { bands(it) }
        class Group(val rep: String, val top: Boolean) {
            val pages = mutableSetOf<Int>()
            val ys = mutableListOf<Float>()
            val keys = mutableSetOf(rep)
            var usualY = 0f
        }
        val groups = mutableListOf<Group>()
        val groupOf = HashMap<TextLine, Group>()
        pages.forEachIndexed { pi, lines ->
            val (topBand, bottomBand) = pageBands[pi]
            for (l in lines) {
                if (l.y > topBand && l.y < bottomBand) continue
                val k = key(l.text)
                if (k.isEmpty() || k == "#") continue
                // 0.7: OCR garbles running headers ("A YEAR WitH FROG AND Toapd TYA") differently on every page.
                // Compared with every spelling seen so far, since each copy of the header is garbled differently.
                // Top and bottom are grouped apart: a lyric near the foot of a page can repeat the title header.
                val top = l.y <= topBand
                val g = groups.firstOrNull { gr -> gr.top == top && (k in gr.keys || gr.keys.any { similarity(it, k) >= 0.7 }) }
                    ?: Group(k, top).also { groups += it }
                g.keys += k
                g.pages += pi
                g.ys += l.y
                groupOf[l] = g
            }
        }
        val minPages = maxOf(4, (0.35 * pages.size).toInt())
        // Furniture repeats at one height. Only the copies near that height count (and are removed), so a
        // stray match elsewhere in the band does not disqualify the whole header.
        val furniture = groups.filter { g ->
            g.usualY = g.ys.median()
            g.ys.count { kotlin.math.abs(it - g.usualY) <= 30f } >= minPages && g.pages.size >= minPages
        }.toSet()

        val removed = HashMap<String, Int>()
        val numbers = HashMap<String, Pair<Int, Float>>() // page -> (number, line y)
        val kept = pages.mapIndexed { pi, lines ->
            val (topBand, bottomBand) = pageBands[pi]
            lines.filter { l ->
                val inBand = l.y <= topBand || l.y >= bottomBand
                val number = if (inBand) pageNumberIn(l) else null
                if (number != null) numbers[l.page.id] = number to l.y
                val group = groupOf[l]
                val repeated = group in furniture && kotlin.math.abs(l.y - group!!.usualY) <= 30f
                val isFurniture = repeated || (inBand && (number != null || l.segments.all { isBareNumber(it.text) }))
                if (isFurniture) {
                    // A header that also carries the page number ("ACT ONE   23") still gives us the number.
                    if (number == null) l.segments.firstNotNullOfOrNull { PAGE_NUMBER.matchEntire(numberText(it.text)) }
                        ?.let { numbers[l.page.id] = it.groupValues[1].toInt() to l.y }
                    removed[key(l.text)] = (removed[key(l.text)] ?: 0) + 1
                }
                !isFurniture
            }
        }
        // Page numbers sit at one height. A number elsewhere in the band (a price list, a phone number) is not one.
        // Photographed pages wander a little in the frame, so the tolerance follows how much the numbers do.
        val ys = numbers.values.map { it.second }
        val usualY = ys.median()
        val spread = ys.map { kotlin.math.abs(it - usualY) }.median()
        val printed = numbers.filterValues { kotlin.math.abs(it.second - usualY) <= maxOf(15f, 3 * spread) }.mapValues { it.value.first }
        return FurnitureResult(kept, removed, printed)
    }

    private fun pageNumberIn(l: TextLine): Int? =
        PAGE_NUMBER.matchEntire(numberText(l.text))?.groupValues?.get(1)?.toInt()
            ?: l.segments.singleOrNull { PAGE_NUMBER.matches(numberText(it.text)) }
                ?.takeIf { l.segments.size > 1 }?.let { PAGE_NUMBER.matchEntire(numberText(it.text))!!.groupValues[1].toInt() }

    private fun isBareNumber(t: String) = PAGE_NUMBER.matches(numberText(t)) || ROMAN_PAGE.matches(t.trim())
}

/** Ratcliff-Obershelp style similarity (as Python's difflib), 0..1. */
fun similarity(a: String, b: String): Float {
    if (a.isEmpty() && b.isEmpty()) return 1f
    fun matches(a: String, b: String): Int {
        if (a.isEmpty() || b.isEmpty()) return 0
        var bestI = 0; var bestJ = 0; var bestLen = 0
        val prev = IntArray(b.length + 1)
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                cur[j] = if (a[i - 1] == b[j - 1]) prev[j - 1] + 1 else 0
                if (cur[j] > bestLen) { bestLen = cur[j]; bestI = i - bestLen; bestJ = j - bestLen }
            }
            cur.copyInto(prev)
            cur.fill(0)
        }
        if (bestLen == 0) return 0
        return bestLen + matches(a.substring(0, bestI), b.substring(0, bestJ)) +
            matches(a.substring(bestI + bestLen), b.substring(bestJ + bestLen))
    }
    return 2f * matches(a, b) / (a.length + b.length)
}

private fun List<Float>.stdDev(): Float {
    if (size < 2) return 0f
    val m = average()
    return kotlin.math.sqrt(sumOf { (it - m) * (it - m) } / size).toFloat()
}
