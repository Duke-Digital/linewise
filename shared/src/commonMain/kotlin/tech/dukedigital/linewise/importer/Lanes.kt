package tech.dukedigital.linewise.importer

import kotlin.math.abs

/**
 * Side-by-side lanes ("parallel blocks"): a header row of two to four
 * cue names printed across the page, each lane's speech below its own name. White Christmas indents each
 * lane's speech under its name ("MARTHA | PASSENGERS"); Jekyll and Hyde starts it right at the name, with four
 * lanes on its printed page 41.
 */
class LaneBlock(val lanes: List<LaneText>, val rows: List<TextLine>)

/** One lane: its printed label (the header cue) and its speech, split into chunks at blank-line gaps. */
class LaneText(val label: String, val x: Float, val chunks: List<LaneChunk>)

/**
 * A run of printed rows in one lane. [row] is the index of its first row in the block, for alignment across lanes.
 * [label] is a cue printed inside the lane above this run ("EMMA" taking over DANVERS's column), or null when the
 * lane's own header still applies.
 */
class LaneChunk(val row: Int, val rows: List<List<Word>>, val label: String? = null) {
    val text: List<String> get() = rows.map { r -> r.joinToString(" ") { it.text } }
}

object Lanes {
    /** Words this far left of a lane's start still belong to it (scans wobble). */
    private const val SLACK = 15f

    /**
     * Splits one page's lines into ordinary lines and lane blocks, in page order.
     * @param pitch the document's normal line spacing; a wider gap separates stanzas or speeches
     */
    fun carve(lines: List<TextLine>, pitch: Float, names: Set<String> = emptySet()): List<Any> {
        if (lines.size < 2) return lines
        // Header names start at the cue position, the leftmost text on the page. (Not a percentile: on a page that
        // is mostly lyrics that sits at the lyric indent, where two caps lyric lines side by side look like names.)
        val margin = lines.minOf { it.x0 }
        val out = mutableListOf<Any>()
        var i = 0
        while (i < lines.size) {
            val afterGap = i == 0 || lines[i].y1 - lines[i - 1].y1 > pitch * 1.3f
            val flush = header(lines[i], margin)
            val starts = flush ?: if (afterGap) centred(lines, i, pitch, margin) else null
            val block = starts?.let { take(lines, i, it, pitch, margin, names, centredHead = flush == null) }
            if (block == null) { out += lines[i]; i++; continue }
            out += block
            i += block.rows.size
        }
        return out
    }

    /**
     * Lane starts under a header row whose names are centred over their columns (Jekyll and Hyde, MTI edition:
     * "UTTERSON" over a column that starts well left of it). Only after a blank line, like any header. Each
     * column's start is the leftmost word below whose centre is nearer that name than the others, through the
     * first stanza.
     */
    private fun centred(lines: List<TextLine>, i: Int, pitch: Float, margin: Float): List<Float>? {
        val segs = lines[i].segments
        if (segs.size !in 2..tech.dukedigital.linewise.model.Item.ParallelBlock.MAX_LANES) return null
        if (segs.zipWithNext().any { (a, b) -> b.x0 - a.x1 < 30f }) return null
        // Bare names: a lyric pair ("BLUE DAYS, | OOO-") keeps its punctuation.
        if (!segs.all { isName(it.text) && !Regex("""[,.!?;:&-]$""").containsMatchIn(it.text.trim()) }) return null
        if (segs.map { Cues.normaliseName(it.text) }.distinct().size < segs.size) return null
        val centres = segs.map { (it.x0 + it.x1) / 2 }
        val bounds = centres.zipWithNext { a, b -> (a + b) / 2 }
        fun laneOf(x: Float) = bounds.count { x >= it }
        val lowest = segs.map { it.x0 }.toMutableList()
        val filled = BooleanArray(segs.size)
        var prev = lines[i]
        for (l in lines.drop(i + 1)) {
            if (l.y1 - prev.y1 > pitch * 1.3f) break
            for (w in l.words) {
                val k = laneOf((w.x0 + w.x1) / 2)
                lowest[k] = minOf(lowest[k], w.x0)
                filled[k] = true
            }
            prev = l
        }
        if (filled.count { it } < 2) return null
        if (lowest.first() < margin - SLACK || lowest.zipWithNext().any { (a, b) -> b <= a + 30f }) return null
        return lowest
    }

    /** Lane start positions when [l] is a header row: caps names spread across the page, the first where cues sit. */
    private fun header(l: TextLine, margin: Float): List<Float>? {
        val segs = l.segments
        if (segs.size !in 2..tech.dukedigital.linewise.model.Item.ParallelBlock.MAX_LANES) return null
        if (segs.first().x0 > margin + SLACK) return null
        // Two lanes singing the same words ("DARE TO MAKE A STOP | DARE TO MAKE A STOP") are not two singers.
        if (segs.map { Cues.normaliseName(it.text) }.distinct().size < segs.size) return null
        if (segs.zipWithNext().any { (a, b) -> b.x0 - a.x1 < 30f }) return null
        if (!segs.all { isName(it.text) }) return null
        return segs.map { it.x0 }
    }

    /** A cue name in a header: "PASSENGERS", "BOB & PHIL", or the first half of a wrapped list ("BOB, PHIL, SHELDRAKE &"). */
    private fun isName(t: String): Boolean {
        val s = t.trim()
        if (s.endsWith(".")) return false
        val core = s.trimEnd('&', ',', ' ')
        return core.isNotEmpty() && Cues.isCapsName(core)
    }

    private fun take(lines: List<TextLine>, start: Int, starts: List<Float>, pitch: Float, margin: Float, names: Set<String>, centredHead: Boolean): LaneBlock? {
        val head = lines[start]
        val labels = head.segments.map { it.text.trim() }.toMutableList()
        val rows = mutableListOf(head)
        // Words per lane per row, rows indexed from the header (row 0).
        val content = mutableListOf<List<List<Word>>>()
        // A cue printed inside a lane ("EMMA" under DANVERS's run), by row and lane.
        val relabel = mutableListOf<Map<Int, String>>()
        var j = start + 1
        while (j < lines.size) {
            val l = lines[j]
            val gap = l.y1 - rows.last().y1
            val byLane = assign(l, starts)
            // Names over some of the lanes, straight after their text, hand those lanes to new singers;
            // anything else that looks like a header starts a new block.
            val cues = byLane?.let { inLaneCues(it, names) }.orEmpty()
            // A name sits a little further above its lyrics than a line does (26.7 against a pitch of 20.4); a stanza break is wider.
            // A name alone over the first lane is the next ordinary speech ("EMMA" after the block), unless the lanes
            // carry on below it.
            val handover = cues.isNotEmpty() && gap <= pitch * 1.8f && byLane!!.withIndex().all { (k, ws) -> ws.isEmpty() || k in cues } &&
                (cues.size > 1 || 0 !in cues || (lines.getOrNull(j + 1)?.let { n -> assign(n, starts)?.count { it.isNotEmpty() } } ?: 0) >= 2)
            // Under centred names, lane text starts at the cue position, so lyrics in capitals look like a header
            // ("THERE WAS A TIME | HAVE"): straight after lane text, such a row is a new header only when its names
            // are known cues or it does not sit on the lanes. Flush-left blocks (White Christmas) can follow one
            // another with no gap, so there any header row starts a new block.
            val newHeader = !handover && when {
                gap > pitch * 1.3f -> header(l, margin) != null ||
                    // A new centred header names different singers ("BLUE SKIES | BLUE SKIES" is both lanes singing),
                    // either a new number of them or known cues.
                    (centred(lines, j, pitch, margin) != null && (l.segments.size != starts.size || l.segments.all { it.text.trim() in names }))
                header(l, margin) == null -> false
                !centredHead -> true
                else -> l.segments.all { it.text.trim() in names } || l.segments.any { seg -> starts.none { abs(it - seg.x0) <= SLACK } }
            }
            if (newHeader) break
            if (byLane == null) break
            // After a blank line, the block goes on only while more than the first lane has something to say:
            // "MARTHA" alone at the margin is the next ordinary speech.
            // Unless the next row carries on in several lanes: OCR often drops a lone "I" from the other lanes.
            if (!handover && gap > pitch * 1.3f && byLane.count { it.isNotEmpty() } == 1 && byLane[0].isNotEmpty()) {
                val next = lines.getOrNull(j + 1)
                val carriesOn = next != null && next.y1 - l.y1 <= pitch * 1.3f && l.text.trim() !in names &&
                    (assign(next, starts)?.count { it.isNotEmpty() } ?: 0) >= 2
                if (!carriesOn) break
            }
            // A list cue wrapped onto a second row: "BOB, PHIL, SHELDRAKE &" then "OFFSTAGE MEN" under it.
            val wrapped = labels.indices.filter { k ->
                labels[k].endsWith("&") || labels[k].endsWith(",")
            }.filter { k ->
                val ws = byLane[k]
                ws.isNotEmpty() && abs(ws.first().x0 - starts[k]) <= 8f && isName(ws.joinToString(" ") { it.text })
            }
            for (k in wrapped) labels[k] = labels[k] + " " + byLane[k].joinToString(" ") { it.text }
            rows += l
            content += byLane.mapIndexed { k, ws -> if (k in wrapped || k in cues) emptyList() else ws }
            relabel += cues
            j++
        }
        // At least two lanes have something to say, together or taking turns (WOMEN sings, then MEN answers).
        if (starts.indices.count { k -> content.any { it[k].isNotEmpty() } } < 2) return null

        val lanes = starts.indices.map { k ->
            val chunks = mutableListOf<LaneChunk>()
            var cur = mutableListOf<List<Word>>()
            var curRow = -1
            var curLabel: String? = null
            var nextLabel: String? = null
            var lastY = Float.NaN
            content.forEachIndexed { r, byLane ->
                relabel[r][k]?.let { name ->
                    if (cur.isNotEmpty()) { chunks += LaneChunk(curRow, cur, curLabel); cur = mutableListOf() }
                    nextLabel = name
                }
                val ws = byLane[k]
                if (ws.isEmpty()) return@forEachIndexed
                val y = ws.maxOf { it.y1 }
                if (cur.isNotEmpty() && y - lastY > pitch * 1.3f) { chunks += LaneChunk(curRow, cur, curLabel); cur = mutableListOf() }
                if (cur.isEmpty()) { curRow = r + 1; curLabel = nextLabel ?: curLabel }
                nextLabel = null
                cur += ws
                lastY = y
            }
            if (cur.isNotEmpty()) chunks += LaneChunk(curRow, cur, curLabel)
            LaneText(labels[k].trimEnd('&', ',', ' '), starts[k], chunks)
        }
        return LaneBlock(lanes, rows)
    }

    /** Lanes whose whole text on this row is a known cue name: a new singer taking over that lane. */
    private fun inLaneCues(byLane: List<List<Word>>, names: Set<String>): Map<Int, String> {
        if (names.isEmpty()) return emptyMap()
        return byLane.withIndex().mapNotNull { (k, ws) ->
            val t = ws.joinToString(" ") { it.text }.trim()
            if (ws.isNotEmpty() && t in names) k to t else null
        }.toMap()
    }

    /**
     * The row's words by lane, or null when the row is not lane text: it starts left of the first lane, or its
     * words run on across a lane boundary as full-width speech does.
     */
    private fun assign(l: TextLine, starts: List<Float>): List<List<Word>>? {
        if (l.x0 < starts.first() - SLACK) return null
        val lanes = List(starts.size) { mutableListOf<Word>() }
        var prev: Word? = null
        var prevLane = -1
        for (w in l.words.sortedBy { it.x0 }) {
            val k = starts.indices.last { w.x0 >= starts[it] - SLACK }
            val p = prev
            if (p != null && k != prevLane && w.x0 - p.x1 < 20f) return null
            lanes[k] += w
            prev = w; prevLane = k
        }
        return lanes
    }
}
