package tech.dukedigital.linewise.importer

/** How a cue was printed. Scripts often mix these, so each is scored per document. */
enum class CueStyle {
    /** `JOHN. I try not to.` or `JOHN: I try not to.` */
    INLINE,
    /** `GRUBER (cont'd) You did not –` (no separator after the name) */
    INLINE_CONTINUED,
    /** `MARIAN` alone on its line, the speech below it. */
    WHOLE_LINE,
    /** `(ALMA)` alone on its line: the previous speaker continues. */
    PAREN,
}

data class CueMatch(
    /** The label as printed, without the separator, for example "GRUBER (cont’d)". */
    val printed: String,
    /** Normalised name used for matching, for example "GRUBER". */
    val name: String,
    val style: CueStyle,
    val continued: Boolean,
    /** Spoken text after the cue on the same line. Empty for whole-line and paren cues. */
    val rest: String,
    /** Whether every word of the label is bold, or null when the source has no style information. */
    val bold: Boolean?,
)

object Cues {
    private val CONTD = Regex("""\s*\(\s*(?:cont['’`]?d\.?|continued|cont\.|contd|con['’`]?t\.?)\s*\)""", RegexOption.IGNORE_CASE)

    /** OCR specks around a name: "; FROG", ". FROG", "TOAD |", "_ Yes". A word made only of these is noise. */
    private val NOISE = Regex("""^[;:,_|~•·'`¦\-.]+$""")

    fun isNoise(word: String) = NOISE.matches(word)

    /** The line without leading and trailing noise words. */
    fun clean(text: String): String {
        val ws = text.trim().split(Regex("\\s+")).toMutableList()
        while (ws.size > 1 && isNoise(ws.first())) ws.removeAt(0)
        while (ws.size > 1 && isNoise(ws.last())) ws.removeAt(ws.lastIndex)
        return ws.joinToString(" ")
    }
    private val VOICE_SUFFIX = Regex("""\s*(?:['’]S VOICE|\((?:V\.?O\.?|O\.?S\.?|O\.?C\.?|OFF|ON PHONE)\)|\bVOICE\b)$""")
    private val NAME_CHARS = Regex("""^[A-Z0-9][A-Z0-9 .,&/'’#\-]*$""")
    private val TITLES = setOf("MR", "MRS", "MS", "DR", "ST", "MISS", "SIR", "LADY", "REV", "PROF", "CAPT", "GEN", "COL", "SGT", "LT")
    private val NOT_NAMES = setOf(
        "ACT", "SCENE", "CURTAIN", "BLACKOUT", "THE END", "END OF PLAY", "END OF ACT", "INTERMISSION", "MORE",
        "CONTINUED", "LIGHTS UP", "LIGHTS DOWN", "SETTING", "TIME", "PLACE", "AT RISE", "NOTE", "CAST", "CHARACTERS",
        "FADE IN", "FADE OUT", "CUT TO", "THE", "A", "I", "OK", "NO", "YES", "OH",
        // Title-page labels and section headings ("SET: Bare stage", "REVIEWS"), as in a collection of short plays.
        "SET", "BY", "REVIEWS", "SYNOPSIS", "COMEDY", "DRAMA", "PRODUCTION NOTES", "GLOSSARY",
    )

    /** Caps words that are never a character's name ("SETTING", "CAST"). */
    val notNames: Set<String> get() = NOT_NAMES

    /** Strips continuation and voice markers and normalises apostrophes: "EDITH’S VOICE" → "EDITH". */
    fun normaliseName(label: String): String {
        var t = CONTD.replace(label, "").trim()
        t = t.removeSurrounding("(", ")").trim()
        t = t.trimEnd(':', '.', ',', ' ')
        t = t.replace('’', '\'').replace('`', '\'')
        val voiceless = VOICE_SUFFIX.replace(t.replace('\'', '’'), "").replace('’', '\'').trim()
        // "8TH VOICE" is a role of its own: nothing but a number would be left.
        if (!Regex("""^(#?\d+(ST|ND|RD|TH)?|FIRST|SECOND|THIRD|FOURTH|FIFTH|SIXTH|SEVENTH|EIGHTH|NINTH|TENTH|ANOTHER|A)?$""", RegexOption.IGNORE_CASE).matches(voiceless)) t = voiceless
        return t.replace(Regex("\\s+"), " ").uppercase()
    }

    fun isCapsName(name: String): Boolean {
        val n = name.trim()
        // A list cue ("TOAD, M. FROG, F. FROG & Y. FROG") may be longer, as long as each name in it is short.
        val parts = splitList(n) ?: listOf(n)
        if (n.length < 2 || n.length > 70 || parts.any { it.length > 40 || it.split(' ').size > 6 }) return false
        if (!NAME_CHARS.matches(n)) return false
        val letters = n.filter { it.isLetter() }
        if (letters.length < 2) return false
        if (letters.count { it.isUpperCase() }.toFloat() / letters.length < 0.95f) return false
        val norm = normaliseName(n)
        if (norm in NOT_NAMES || norm.removeSuffix(".") in TITLES) return false
        if (Regex("""^(ACT|SCENE)\b""").containsMatchIn(norm)) return false
        return true
    }

    /**
     * Reads a cue from the start of a paragraph's first line.
     * @param words the first line's words, for bold information
     */
    fun parse(firstLine: String, words: List<Word>, screenplay: Boolean = false): CueMatch? {
        val t = clean(firstLine)
        if (t.isEmpty()) return null
        @Suppress("NAME_SHADOWING") val words = words.dropWhile { isNoise(it.text) }
        if (screenplay) return screenplayCue(t, words)
        paren(t)?.let { return it }
        inline(t, words)?.let { return it }
        return wholeLine(t, words)
    }

    /**
     * In a screenplay a cue is always on its own line, and may carry extensions in capitals ("ANDY (AS WOODY)",
     * "JOR-EL (V.O.)"): the name is what is left without them. Scene headings and transitions are never cues.
     */
    private fun screenplayCue(t: String, words: List<Word>): CueMatch? {
        if (Screenplay.isSceneHeading(t) || Screenplay.isTransition(t.trimEnd())) return null
        if (t.endsWith("...") || t.endsWith("…")) return null
        if (t.any { it == '!' || it == '?' || it == '"' || it == '“' || it == '”' }) return null
        val noted = NOTE.replace(t.trimEnd(':'), "").trimEnd(':', ' ')
        val label = Screenplay.withoutExtensions(noted)
        if (!isCapsName(label)) return null
        val continued = CONTD.containsMatchIn(t)
        return CueMatch(t, normaliseName(label), CueStyle.WHOLE_LINE, continued, "", labelBold(label, words))
    }

    private fun paren(t: String): CueMatch? {
        val m = Regex("""^\(\s*([A-Z][A-Z0-9 .,&/'’#\-]*?)\s*\)$""").matchEntire(t) ?: return null
        val name = m.groupValues[1]
        // "(RING.)", "(KNOCK.)": a sentence in brackets is a sound or an action, not a name.
        if (name.endsWith(".") && name.trimEnd('.').split(' ').last().length > 2) return null
        if (!isCapsName(name)) return null
        return CueMatch(t, normaliseName(name), CueStyle.PAREN, continued = true, rest = "", bold = null)
    }

    private fun inline(t: String, words: List<Word>): CueMatch? {
        // Try each "." or ":" in the first 45 characters as the end of the label; the first that gives a valid name wins.
        // "MRS. PAROO. Hello" skips "MRS" because a bare title is not a name.
        val contd = CONTD.find(t)?.takeIf { it.range.first <= 40 }
        for ((i, c) in t.withIndex()) {
            if (i > 45) break
            if (c != '.' && c != ':') continue
            // "OR IF YOU ARE..." is a lyric trailing off, not a cue. (A single "…" after the period, as in
            // "ART.…bison", is still a cue followed by speech.)
            if (c == '.' && t.getOrNull(i + 1) == '.') return null
            val label = t.substring(0, i)
            if (contd != null && contd.range.first < i && label.substring(0, contd.range.first).isNotBlank()) {
                // "GRUBER (cont’d). text" — handled by the continued form below.
                break
            }
            // "PHIL, JUDY, MR. & MRS. SNORING MAN": a period after a title is an abbreviation, not the end of the cue.
            if (c == '.' && label.trim().split(Regex("[\\s,&]+")).last() in TITLES) continue
            if (!isCapsName(label)) continue
            // "TOAD, M. FROG": a period after a single letter is an initial, not the end of the cue.
            if (c == '.' && Regex("""(^|[\s,&])[A-Z]$""").containsMatchIn(label)) continue
            val rest = t.substring(i + 1).trimStart()
            // A cue is followed by speech; "WOW." alone on a line is not a cue in the inline convention.
            if (rest.isEmpty() && c == '.') return null
            return CueMatch(label, normaliseName(label), CueStyle.INLINE, false, rest, labelBold(label, words))
        }
        if (contd != null) {
            val label = t.substring(0, contd.range.first)
            if (label.isNotBlank() && isCapsName(label)) {
                val rest = t.substring(contd.range.last + 1).trimStart().removePrefix(".").removePrefix(":").trimStart()
                return CueMatch(
                    t.substring(0, contd.range.last + 1), normaliseName(label),
                    if (rest.isEmpty()) CueStyle.WHOLE_LINE else CueStyle.INLINE_CONTINUED,
                    continued = true, rest = rest, bold = labelBold(label, words),
                )
            }
        }
        return null
    }

    /** A lowercase note in brackets at the end of a cue line: "(offstage)", "(to Lucy)". */
    private val NOTE = Regex("""\s*\(\s*[a-z][^()]*\)\s*:?$""")

    private fun wholeLine(t: String, words: List<Word>): CueMatch? {
        if (t.endsWith("...") || t.endsWith("…")) return null
        if (t.any { it == '!' || it == '?' || it == '"' || it == '“' || it == '”' }) return null
        // A delivery note after the name stays printed but is not part of it: "MAN (offstage)", "LUCY (singing):".
        val label = NOTE.replace(t.trimEnd(':'), "").trimEnd(':', ' ')
        if (!isCapsName(label)) return null
        return CueMatch(t, normaliseName(label), CueStyle.WHOLE_LINE, false, "", labelBold(label, words))
    }

    private fun labelBold(label: String, words: List<Word>): Boolean? {
        val n = label.trim().split(Regex("\\s+")).size
        val head = words.take(n)
        if (head.any { it.bold == null }) return null
        return head.all { it.bold == true }
    }

    /**
     * Collective words: resolved to whoever is on stage, never made into characters.
     * ("GROUP" in The Man from Earth is everyone present.)
     */
    val ON_STAGE_WORDS = setOf("ALL", "EVERYONE", "EVERYBODY", "TOGETHER", "GROUP", "OTHERS", "THE OTHERS", "CROWD")

    /**
     * Ensemble words. With no cast list saying who is in them, each is a role of its own:
     * an ensemble member picks ENSEMBLE or WOMEN as their part, and principals are not made to
     * sing its lines. "Change to…" can still make one a group of named characters.
     */
    val GROUP_WORDS = setOf(
        "ENSEMBLE", "CHORUS", "COMPANY", "TOWNSPEOPLE", "TOWNSFOLK", "WOMEN", "MEN", "GIRLS", "BOYS", "LADIES",
        "GENTLEMEN", "CHILDREN", "KIDS",
    )

    /** An ensemble role: a group word, alone or qualified ("FEMALE ENSEMBLE", "OFFSTAGE MEN", "CHORUS KIDS"). */
    fun isEnsemble(name: String) = name.split(' ').let { w -> w.last() in GROUP_WORDS || w.first() in GROUP_WORDS }

    private val NUMBER_WORDS = mapOf(
        "TWO" to 2, "THREE" to 3, "FOUR" to 4, "FIVE" to 5, "SIX" to 6, "SEVEN" to 7, "EIGHT" to 8, "NINE" to 9,
        "TEN" to 10, "ELEVEN" to 11, "TWELVE" to 12,
    )

    /** Count for "BOTH", "ALL THREE", "THE TWO", "ALL SEVEN"; null otherwise. */
    fun countOf(name: String): Int? {
        if (name == "BOTH" || name == "THE TWO") return 2
        val m = Regex("""^(?:ALL|THE) ([A-Z]+|\d+)$""").matchEntire(name) ?: return null
        return NUMBER_WORDS[m.groupValues[1]] ?: m.groupValues[1].toIntOrNull()
    }

    /** "ALL THE PASSENGERS" is the PASSENGERS, "ALL PERFORMERS" the PERFORMERS: the name after "ALL (THE)", or null. */
    fun allThe(name: String): String? {
        if (countOf(name) != null) return null
        val rest = Regex("""^ALL (?:THE )?(.+)$""").matchEntire(name)?.groupValues?.get(1) ?: return null
        return rest.takeIf { countOf("ALL $it") == null && it !in ON_STAGE_WORDS && splitList(it) == null }
    }

    /** Splits a list cue: "FARMER, WIFE", "MARCELLUS & WINTHROP", "HARRY/SAM", "JOHN AND SANDY". */
    fun splitList(name: String): List<String>? {
        val raw = name.split(Regex("""\s*(?:,|&|/|\+|\bAND\b|\bWITH\b)\s*""")).map { it.trim() }.filter { it.isNotEmpty() }
        // "MR. & MRS. SNORING MAN" is MR. SNORING MAN and MRS. SNORING MAN: a bare title takes the next name's surname.
        val parts = raw.mapIndexed { i, p ->
            val next = raw.getOrNull(i + 1)?.split(' ')
            if (p.trimEnd('.') in TITLES && next != null && next.size >= 2 && next.first().trimEnd('.') in TITLES) {
                p + " " + next.drop(1).joinToString(" ")
            } else p
        }
        return parts.takeIf { it.size >= 2 }
    }

    /** Resolved without becoming a character of its own: on-stage words, counted cues and "ALL THE …". */
    fun isCollective(name: String) = name in ON_STAGE_WORDS || countOf(name) != null || allThe(name) != null
}
