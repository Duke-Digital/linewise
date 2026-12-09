package tech.dukedigital.linewise.importer

/**
 * Fountain (https://fountain.io/syntax): plain-text screenplay markup that says what each
 * line is. Read into elements, then laid out as a screenplay page would be, with every word marked with its
 * element ([Mark]) so the importer follows the file rather than guessing.
 */
object Fountain {
    enum class LineRole { PARENTHETICAL, DIALOGUE, LYRIC }

    data class SpeechLine(val text: String, val role: LineRole)

    sealed interface Element { val notes: List<String> }

    data class TitlePage(val fields: List<Pair<String, String>>, override val notes: List<String> = emptyList()) : Element
    data class Scene(val text: String, override val notes: List<String> = emptyList()) : Element
    data class Action(val lines: List<String>, val centered: Boolean = false, override val notes: List<String> = emptyList()) : Element
    data class Transition(val text: String, override val notes: List<String> = emptyList()) : Element
    data class Speech(val character: String, val lines: List<SpeechLine>, val dual: Boolean, override val notes: List<String> = emptyList()) : Element
    data class Lyrics(val lines: List<String>, override val notes: List<String> = emptyList()) : Element
    data class Section(val depth: Int, val text: String, override val notes: List<String> = emptyList()) : Element
    data object PageBreak : Element { override val notes: List<String> get() = emptyList() }

    private val SCENE = Regex("""^(?:INT|EXT|EST|INT\.?/EXT|INT\./EXT|EXT\.?/INT|I/E)[.\s]""", RegexOption.IGNORE_CASE)
    private val SCENE_NUMBER = Regex("""\s*#[\w.\-]+#\s*$""")
    private val TITLE_KEY = Regex("""^([A-Za-z][A-Za-z ]{0,30}):(.*)$""")
    private val PAGE_BREAK = Regex("""^\s*={3,}\s*$""")
    private val NOTE = Regex("""\[\[(.*?)]]""", RegexOption.DOT_MATCHES_ALL)
    private val BONEYARD = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)

    /** Marks a note's place in the text while lines are read: \u0001 index \u0002. */
    private val NOTE_MARK = Regex("""\u0001(\d+)\u0002""")

    /** Does this look like Fountain? For `.txt` files: a title page, or flush-left cues over dialogue. */
    fun looksLike(text: String): Boolean {
        val lines = text.split('\n')
        val first = lines.firstOrNull { it.isNotBlank() }?.trim() ?: return false
        if (TITLE_KEY.matchEntire(first)?.groupValues?.get(1)?.lowercase() in setOf("title", "credit", "author", "authors", "source", "draft date")) return true
        // A typed screenplay indents its cues; Fountain's sit at the margin.
        var flushCues = 0
        var indentedCues = 0
        for (i in 1 until lines.size - 1) {
            val l = lines[i]
            if (lines[i - 1].isNotBlank() || lines[i + 1].isBlank() || l.isBlank()) continue
            val t = l.trim()
            if (!isCharacter(t)) continue
            if (l.startsWith(" ") || l.startsWith("\t")) indentedCues++ else flushCues++
        }
        if (flushCues < 3 || flushCues <= indentedCues * 3) return false
        // A typed stage play sets its cues the same way ("ANNA" over "Where were you?"). Read as Fountain it would
        // lose its ACT and SCENE headings and its "TOM: …" speeches, so something only Fountain or a screenplay has
        // must be there too (found on the phone, 2026-12-08).
        val inlineCues = lines.count { INLINE_CUE.containsMatchIn(it) && !SCENE.containsMatchIn(it) }
        if (inlineCues >= flushCues) return false
        return lines.any { l ->
            val t = l.trim()
            SCENE.containsMatchIn(t) || t.endsWith(" TO:") || PAGE_BREAK.matches(t) || NOTE.containsMatchIn(t) || BONEYARD.containsMatchIn(t) ||
                FORCED.containsMatchIn(t) || (t.startsWith(">") && t.endsWith("<"))
        }
    }

    /** "TOM: Two hundred…", "DAN. So you're leaving…": a typed play's inline cue, which Fountain has no use for. */
    private val INLINE_CUE = Regex("""^[A-Z][A-Z .'’-]{1,30}[:.]\s+[A-Za-z(]""")
    /** Lines only Fountain writes: sections, synopses, forced scene headings, action, characters, lyrics, transitions. */
    private val FORCED = Regex("""^(?:#{1,6}\s|=[^=]|\.[A-Za-z]|![A-Za-z]|@[A-Za-z]|~|>[^<]*$)""")

    fun parse(source: String): List<Element> {
        val notes = mutableListOf<String>()
        var text = BONEYARD.replace(source.replace("\r\n", "\n").replace('\r', '\n'), "")
        text = NOTE.replace(text) { m -> notes += m.groupValues[1].trim().replace(Regex("\\s*\n\\s*"), " "); "\u0001${notes.size - 1}\u0002" }
        val lines = text.split('\n').map { TextFiles.expandTabs(it, 4) }
        val out = mutableListOf<Element>()
        var i = 0

        // The title page: key: value pairs at the very start, values carried on indented lines, ended by a blank line.
        if (lines.isNotEmpty() && TITLE_KEY.matches(lines[0].trim()) && !SCENE.containsMatchIn(lines[0].trim())) {
            val fields = mutableListOf<Pair<String, String>>()
            while (i < lines.size && lines[i].isNotBlank()) {
                val l = lines[i]
                val m = TITLE_KEY.matchEntire(l.trim())
                if (m != null && !(l.startsWith("   ") || l.startsWith("\t"))) {
                    fields += m.groupValues[1].trim() to m.groupValues[2].trim()
                } else if (fields.isNotEmpty()) {
                    val (k, v) = fields.removeAt(fields.lastIndex)
                    fields += k to listOf(v, l.trim()).filter { it.isNotEmpty() }.joinToString("\n")
                }
                i++
            }
            out += TitlePage(fields.map { (k, v) -> k to stripNotes(v, notes).first })
        }

        fun blankBefore(j: Int) = j == 0 || lines[j - 1].isBlank()
        fun blankAfter(j: Int) = j + 1 >= lines.size || lines[j + 1].isBlank()

        while (i < lines.size) {
            val raw = lines[i]
            val t = raw.trim()
            if (t.isEmpty()) { i++; continue }
            // A line that was only a note belongs with the element before it.
            if (NOTE_MARK.replace(t, "").isBlank()) {
                val ids = NOTE_MARK.findAll(t).map { notes[it.groupValues[1].toInt()] }.toList()
                if (out.isNotEmpty()) out[out.lastIndex] = withNotes(out.last(), ids)
                i++
                continue
            }
            val (clean, lineNotes) = stripNotes(t, notes)
            when {
                PAGE_BREAK.matches(t) -> { out += PageBreak; i++ }
                t.startsWith("#") -> {
                    val depth = t.takeWhile { it == '#' }.length
                    out += Section(depth, clean.drop(depth).trim(), lineNotes); i++
                }
                t.startsWith("=") -> {
                    // A synopsis: kept as a note on the heading or section before it.
                    val synopsis = clean.drop(1).trim()
                    if (out.isNotEmpty() && synopsis.isNotEmpty()) out[out.lastIndex] = withNotes(out.last(), listOf(synopsis) + lineNotes)
                    i++
                }
                t.startsWith(".") && !t.startsWith("..") && blankBefore(i) -> {
                    out += Scene(SCENE_NUMBER.replace(clean.drop(1).trim(), ""), lineNotes); i++
                }
                SCENE.containsMatchIn(t) && blankBefore(i) -> {
                    out += Scene(SCENE_NUMBER.replace(clean, ""), lineNotes); i++
                }
                t.startsWith(">") && t.endsWith("<") -> {
                    // Centred text: consecutive centred lines are one element.
                    val group = mutableListOf<String>()
                    val ns = mutableListOf<String>()
                    while (i < lines.size && lines[i].trim().let { it.startsWith(">") && it.endsWith("<") }) {
                        val (c, n) = stripNotes(lines[i].trim(), notes)
                        group += c.removePrefix(">").removeSuffix("<").trim(); ns += n; i++
                    }
                    out += Action(group, centered = true, notes = ns)
                }
                t.startsWith(">") -> { out += Transition(clean.drop(1).trim(), lineNotes); i++ }
                t.uppercase() == t && t.endsWith("TO:") && blankBefore(i) && blankAfter(i) && t.any { it.isLetter() } -> {
                    out += Transition(clean, lineNotes); i++
                }
                t.startsWith("~") -> {
                    val group = mutableListOf<String>()
                    val ns = mutableListOf<String>()
                    while (i < lines.size && lines[i].trim().startsWith("~")) {
                        val (c, n) = stripNotes(lines[i].trim(), notes)
                        group += c.drop(1).trim(); ns += n; i++
                    }
                    out += Lyrics(group, ns)
                }
                (t.startsWith("@") || isCharacter(clean)) && blankBefore(i) && !blankAfter(i) && !t.startsWith("!") -> {
                    var name = clean.removePrefix("@").trim()
                    val dual = name.endsWith("^")
                    name = name.removeSuffix("^").trim()
                    val ns = lineNotes.toMutableList()
                    val speech = mutableListOf<SpeechLine>()
                    i++
                    // Dialogue runs to a blank line; a line of two spaces keeps it going.
                    while (i < lines.size && (lines[i].isNotBlank() || lines[i] == "  ")) {
                        val (c, n) = stripNotes(lines[i].trim(), notes)
                        ns += n
                        i++
                        if (c.isEmpty()) continue
                        speech += when {
                            c.startsWith("(") && c.endsWith(")") -> SpeechLine(c, LineRole.PARENTHETICAL)
                            c.startsWith("~") -> SpeechLine(c.drop(1).trim(), LineRole.LYRIC)
                            else -> SpeechLine(c, LineRole.DIALOGUE)
                        }
                    }
                    out += Speech(name, speech, dual, ns)
                }
                else -> {
                    // Action: consecutive lines up to a blank line, "!" forcing a line that would read as something else.
                    val group = mutableListOf<String>()
                    val ns = mutableListOf<String>()
                    while (i < lines.size && lines[i].isNotBlank()) {
                        val l = lines[i]
                        if (group.isNotEmpty() && l.trim().let { it.startsWith("~") || it.startsWith("#") || it.startsWith("=") || PAGE_BREAK.matches(it) }) break
                        val (c, n) = stripNotes(l.trimEnd(), notes)
                        val line = if (c.trimStart().startsWith("!")) c.trimStart().drop(1) else c
                        if (line.isNotBlank()) group += line
                        ns += n
                        i++
                    }
                    if (group.isNotEmpty()) out += Action(group, notes = ns)
                    else if (ns.isNotEmpty() && out.isNotEmpty()) out[out.lastIndex] = withNotes(out.last(), ns)
                }
            }
        }
        return out
    }

    /** A cue: capitals throughout (an extension in brackets may be in any case), with a letter in it. */
    internal fun isCharacter(t: String): Boolean {
        val name = t.removeSuffix("^").trim().replace(Regex("""\([^()]*\)"""), "").trim()
        if (name.isEmpty() || name.none { it.isLetter() }) return false
        if (SCENE.containsMatchIn(name) || name.endsWith("TO:")) return false
        return name == name.uppercase() && !name.startsWith("!") && !name.startsWith("~")
    }

    private fun stripNotes(t: String, notes: List<String>): Pair<String, List<String>> {
        val found = NOTE_MARK.findAll(t).map { notes[it.groupValues[1].toInt()] }.toList()
        return NOTE_MARK.replace(t, "").replace(Regex(" {2,}"), " ").trim() to found
    }

    private fun withNotes(e: Element, more: List<String>): Element {
        if (more.isEmpty()) return e
        return when (e) {
            is TitlePage -> e.copy(notes = e.notes + more)
            is Scene -> e.copy(notes = e.notes + more)
            is Action -> e.copy(notes = e.notes + more)
            is Transition -> e.copy(notes = e.notes + more)
            is Speech -> e.copy(notes = e.notes + more)
            is Lyrics -> e.copy(notes = e.notes + more)
            is Section -> e.copy(notes = e.notes + more)
            PageBreak -> e
        }
    }

    /** The title page's title, without emphasis marks. */
    fun title(elements: List<Element>): String? =
        (elements.firstOrNull() as? TitlePage)?.fields?.firstOrNull { it.first.equals("Title", ignoreCase = true) }
            ?.second?.let { v -> plain(v).split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ") }
            ?.takeIf { it.isNotBlank() }

    /** Text without emphasis marks or escapes. */
    fun plain(t: String): String = spans(t).joinToString("") { it.text }

    data class Span(val text: String, val bold: Boolean, val italic: Boolean)

    /** `***bold italic***`, `**bold**`, `*italic*` and `_underline_` (underline is dropped); `\*` is a star. */
    fun spans(t: String): List<Span> {
        val out = mutableListOf<Span>()
        var bold = false
        var italic = false
        var underline = false
        val cur = StringBuilder()
        fun flush() { if (cur.isNotEmpty()) { out += Span(cur.toString(), bold, italic); cur.setLength(0) } }
        var i = 0
        while (i < t.length) {
            val c = t[i]
            when {
                c == '\\' && i + 1 < t.length -> { cur.append(t[i + 1]); i += 2; continue }
                c == '*' -> {
                    val n = t.drop(i).takeWhile { it == '*' }.length
                    // A star only toggles when its pair is still to come, or it closes an open style.
                    val rest = t.substring(i + n)
                    val opens = n in 1..3 && rest.contains("*".repeat(n))
                    val closes = (n >= 3 && bold && italic) || (n == 2 && bold) || (n == 1 && italic)
                    if (opens || closes) {
                        flush()
                        when (n) {
                            1 -> italic = !italic
                            2 -> bold = !bold
                            else -> { bold = !bold; italic = !italic }
                        }
                    } else cur.append("*".repeat(n))
                    i += n
                    continue
                }
                // Underline is not kept: its marks are dropped in pairs.
                c == '_' && (underline || t.indexOf('_', i + 1) > i + 1) -> { underline = !underline; i++; continue }
                else -> cur.append(c)
            }
            i++
        }
        flush()
        return out
    }

    // Page geometry, in points: a US Letter screenplay page in 12 pt Courier.
    private const val TOP = 72f
    private const val LINES = 54
    private const val ACTION_X = 108f
    private const val DIALOGUE_X = 180f
    private const val PAREN_X = 223f
    private const val CHARACTER_X = 266f
    private const val RIGHT = 540f
    private const val ACTION_COLS = 60
    private const val DIALOGUE_COLS = 35
    private const val PAREN_COLS = 26

    /** Dual dialogue: two narrower columns side by side. */
    private const val LANE_COLS = 28
    private val LANE_X = floatArrayOf(108f, 330f)

    fun layout(text: String, sourceName: String): LaidOutText {
        val elements = parse(text)
        val size = TextLayout.SIZE
        val advance = size * TextLayout.ADVANCE
        val pages = mutableListOf<TextPage>()
        var runs = mutableListOf<TextRun>()
        var row = 0
        fun newPage() {
            if (runs.isNotEmpty()) pages += TextPage(runs)
            runs = mutableListOf()
            row = 0
        }
        fun baseline(r: Int) = TOP + (r + 1) * size
        /** Places one line of marked-up text as runs, styled as the emphasis says. */
        fun put(line: String, x: Float, r: Int, mark: Mark, italic: Boolean = false) {
            var at = x
            for (s in spans(line)) {
                if (s.text.isEmpty()) continue
                runs += TextRun(at, baseline(r), s.text, bold = s.bold, italic = s.italic || italic, mark = mark)
                at += s.text.length * advance
            }
        }
        fun room(rows: Int) { if (row > 0 && row + rows > LINES) newPage() }
        fun gap() { if (row > 0) row++; if (row >= LINES) newPage() }
        fun wrapped(t: String, cols: Int) = PlainText.wrap(t, cols)
        // Notes of an element that is not laid out (a `###` section that is no song) go to the next one.
        var carried = emptyList<String>()
        fun putNotes(notes: List<String>, x: Float, element: Int) {
            val all = carried + notes
            carried = emptyList()
            for (n in all) for (piece in wrapped("[[$n]]", ACTION_COLS)) {
                room(1)
                put(piece, x, row++, Mark(Role.NOTE, element), italic = true)
            }
        }

        var element = 0
        // A `###` section is a song only when lyrics follow before the next section or scene.
        fun songFollows(from: Int): Boolean {
            for (j in from + 1 until elements.size) {
                when (val e = elements[j]) {
                    is Section, is Scene -> return false
                    is Lyrics -> return true
                    is Speech -> if (e.lines.any { it.role == LineRole.LYRIC }) return true
                    else -> {}
                }
            }
            return false
        }

        var k = 0
        while (k < elements.size) {
            val e = elements[k]
            element++
            when (e) {
                is TitlePage -> {
                    for ((key, value) in e.fields) {
                        val lines = value.split('\n').filter { it.isNotBlank() }
                        val shown = if (key.equals("Title", true) || key.equals("Credit", true) || key.equals("Author", true) || key.equals("Authors", true) || key.equals("Source", true)) lines else listOf("$key: ${lines.firstOrNull().orEmpty()}") + lines.drop(1)
                        for (l in shown) {
                            val p = plain(l)
                            room(1)
                            put(l, ((ACTION_X + RIGHT) / 2 - p.length * advance / 2).coerceAtLeast(ACTION_X), row++, Mark(Role.TITLE, element))
                        }
                        gap()
                    }
                    newPage()
                }
                is Scene -> {
                    gap(); room(3)
                    for (piece in wrapped(e.text.uppercase(), ACTION_COLS)) put(piece, ACTION_X, row++, Mark(Role.SCENE, element))
                    putNotes(e.notes, ACTION_X, element)
                }
                is Section -> {
                    val role = when (e.depth) { 1 -> Role.ACT; 2 -> Role.SECTION_SCENE; else -> if (songFollows(k)) Role.SONG else null }
                    if (role != null) {
                        gap(); room(3)
                        for (piece in wrapped(e.text, ACTION_COLS)) put(piece, ACTION_X, row++, Mark(role, element))
                        putNotes(e.notes, ACTION_X, element)
                    } else carried = carried + e.notes
                }
                is Action -> {
                    gap()
                    for (l in e.lines) for (piece in wrapped(l, ACTION_COLS)) {
                        room(1)
                        val x = if (e.centered) ((ACTION_X + RIGHT) / 2 - plain(piece).length * advance / 2) else ACTION_X + (piece.length - piece.trimStart().length) * advance
                        put(piece.trimStart(), x, row++, Mark(if (e.centered) Role.CENTERED else Role.ACTION, element))
                    }
                    putNotes(e.notes, ACTION_X, element)
                }
                is Transition -> {
                    gap(); room(1)
                    put(e.text.uppercase(), RIGHT - plain(e.text).length * advance, row++, Mark(Role.TRANSITION, element))
                    putNotes(e.notes, ACTION_X, element)
                }
                is Lyrics -> {
                    gap()
                    for (l in e.lines) for (piece in wrapped(l, DIALOGUE_COLS)) { room(1); put(piece, DIALOGUE_X, row++, Mark(Role.LYRIC, element), italic = true) }
                    putNotes(e.notes, ACTION_X, element)
                }
                is Speech -> {
                    val next = elements.getOrNull(k + 1)
                    if (next is Speech && next.dual) {
                        // Dual dialogue: this speech and the next side by side, one element in two lanes.
                        gap()
                        val lanes = listOf(e, next).map { s -> speechRows(s, LANE_COLS, LANE_COLS - 4) }
                        room(minOf(lanes.maxOf { it.size }, 4))
                        val start = row
                        lanes.forEachIndexed { li, rows ->
                            row = start
                            for ((text, role, indent) in rows) {
                                if (row >= LINES) break // a dual block longer than a page is cut at its end; rare
                                put(text, LANE_X[li] + indent * advance, row++, Mark(role, element, lane = li + 1))
                            }
                        }
                        row = start + lanes.maxOf { it.size }.coerceAtMost(LINES - start)
                        putNotes(e.notes + next.notes, ACTION_X, element)
                        k += 2
                        continue
                    }
                    gap()
                    val rows = speechRows(e, DIALOGUE_COLS, PAREN_COLS)
                    // Keep the cue with at least the first line of its speech.
                    room(minOf(rows.size, 2))
                    for ((text, role, _) in rows) {
                        room(1)
                        val x = when (role) { Role.CHARACTER -> CHARACTER_X; Role.PARENTHETICAL -> PAREN_X; else -> DIALOGUE_X }
                        put(text, x, row++, Mark(role, element), italic = role == Role.LYRIC)
                    }
                    putNotes(e.notes, DIALOGUE_X, element)
                }
                PageBreak -> newPage()
            }
            k++
        }
        newPage()
        return LaidOutText(sourceName, size, pages, title(elements))
    }

    /** A speech's rows: the cue, then parentheticals and dialogue wrapped to their widths, with an indent in columns. */
    private fun speechRows(s: Speech, cols: Int, parenCols: Int): List<Triple<String, Role, Int>> = buildList {
        add(Triple(s.character, Role.CHARACTER, if (cols == LANE_COLS) 6 else 0))
        for (l in s.lines) {
            val role = when (l.role) { LineRole.PARENTHETICAL -> Role.PARENTHETICAL; LineRole.LYRIC -> Role.LYRIC; LineRole.DIALOGUE -> Role.DIALOGUE }
            val width = if (role == Role.PARENTHETICAL) parenCols else cols
            val indent = if (role == Role.PARENTHETICAL && cols == LANE_COLS) 3 else 0
            for (piece in PlainText.wrap(l.text, width)) add(Triple(piece, role, indent))
        }
    }
}
