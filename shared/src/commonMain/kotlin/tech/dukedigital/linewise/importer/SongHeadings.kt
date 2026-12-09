package tech.dukedigital.linewise.importer

/**
 * Numbered song headings ("14. Underwater Ballet (Tacet)") as OCR leaves them, whether Linewise read the scan
 * or the PDF's text layer came from someone else's OCR. Librettos often print these reversed out of a dark bar,
 * which OCR reads badly: the number gets garbled ("S." for 5, "6:." for 6) and the title picks up stray marks.
 *
 * Recovery uses the running song number (after 5 comes 6), so a garbled number is only trusted where the
 * sequence expects it. Clean-up fixes the title's punctuation and checks unknown words against the words used
 * elsewhere in the script. Nothing here rewrites dialogue: only heading titles.
 */
internal object SongHeadings {
    /** A song number OCR may have garbled, punctuation, then the title. */
    private val LOOSE = Regex("""^#?([0-9SsIlLiOo|]{1,3}[A-H]?)\s*[.,:;]+\s*(\S.{2,70})$""")
    /** A clean song number, for the sequence. */
    private val NUMBER = Regex("""^(?:#?(\d{1,3})([A-H]?)[.,:;)]|#\s?(\d{1,3})([A-H]?)(?:\s*[-–—]|\s+(?=[A-Z])))""")

    /** Letters OCR returns for digits, in a token that should be a number. */
    private fun digit(c: Char): Char = when (c) {
        'S', 's' -> '5'
        'I', 'l', 'L', 'i', '|' -> '1'
        'O', 'o' -> '0'
        else -> c
    }

    /** The number and letter of a clean song heading ("12A. Title" is 12 and "A"). */
    fun number(t: String): Pair<Int, String>? = NUMBER.find(t.trim())?.let { m -> digits(m).toInt() to letter(m) }

    /** The number and letter of either form of [NUMBER] ("12A." or "# 12A –"). */
    private fun digits(m: MatchResult) = m.groupValues[1].ifEmpty { m.groupValues[3] }
    private fun letter(m: MatchResult) = m.groupValues[2].ifEmpty { m.groupValues[4] }

    /**
     * A heading whose number OCR garbled, accepted only as the next song or the one after (one may have been
     * missed entirely), or a lettered part of the current one ("12A"). Returns the tidy "N. Title".
     */
    fun recover(t: String, lastSong: Int): Pair<Int, String>? {
        val m = LOOSE.matchEntire(t.trim()) ?: return null
        val token = m.groupValues[1]
        val title = m.groupValues[2].trim()
        val letter = token.last().takeIf { it in 'A'..'H' && token.length > 1 && token.dropLast(1).all { c -> c.isDigit() } }
        val digits = (if (letter != null) token.dropLast(1) else token).map(::digit)
        if (!digits.all { it.isDigit() }) return null
        val n = digits.joinToString("").toInt()
        val fits = n == lastSong + 1 || n == lastSong + 2 || (letter != null && n == lastSong)
        if (!fits) return null
        // A title, not a sentence: starts with a capital, ends without sentence punctuation, short.
        if (!title.first().isUpperCase() || Regex("""[.!?,;]$""").containsMatchIn(title) || title.split(' ').size > 12) return null
        return n to "$n${letter ?: ""}. $title"
    }

    private val FUNCTION_WORDS = setOf("and", "the", "to", "of", "a", "an", "with", "in", "for", "at", "by", "or", "on", "from")
    /** Words that take a number after them: "Part 1", "#1". */
    private val NUMBERED = Regex("""\b(Part|No\.?|Number|Act|Scene)\s*([\]|lI]|S)(?=\s|$|\))""")

    /**
     * Tidies a song heading's title. [vocab] counts the words of the whole script (lower case); [headingWords]
     * counts words across all song headings, which share a small vocabulary ("Part", "Tacet", "Reprise");
     * [names] are the lower-case words of character names.
     */
    fun clean(heading: String, vocab: Map<String, Int>, headingWords: Map<String, Int>, names: Set<String> = emptySet()): String {
        val num = NUMBER.find(heading.trim())
        val prefix = num?.let { "${digits(it)}${letter(it)}." } ?: ""
        var t = if (num != null) heading.trim().substring(num.range.last + 1) else heading.trim()
        t = t.trim().trimStart('.', ',', ':', ';').trim()
        // "1" read as "]", "|", "l" or "I", or "5" as "S", after a word that takes a number; glued or not.
        t = t.replace(Regex("""\b(Part|No\.?|Number)([\]|]|\d)"""), "$1 $2")
        t = NUMBERED.replace(t) { m -> "${m.groupValues[1]} ${if (m.groupValues[2] == "S") "5" else "1"}" }
        // A dash lost between two parts: "(Tacet)A Year" was "(Tacet) – A Year".
        t = t.replace(Regex("""\)(?=[A-Z])"""), ") – ")
        t = t.replace(Regex("""\)(?=[a-z])"""), ") ")
        // A dash with its space lost: "(Tacet) -Seeds Part 1".
        t = t.replace(Regex("""\s[-–—](?=\p{L})"""), " – ")
        // "'ll" read as one wrong letter after a pronoun: "He'U", "He'l", "She'H".
        t = t.replace(Regex("""\b(I|He|She|We|You|They|It|That|There)['’][lUHI1|]{1,2}\b""")) { "${it.groupValues[1]}'ll" }
        // A lone mark between two parts was a dash: "(Tacet) = A Year", "(Tacet) ~ A Year".
        t = t.replace(Regex("""\s[=~»«_]+\s"""), " – ")
        // Stray punctuation after a small word mid-title: "Frog and: Toad", "Toad To. the Rescue".
        t = t.replace(Regex("""\b([A-Za-z]+)[.,:;](?=\s+\S)""")) { m ->
            if (m.groupValues[1].lowercase() in FUNCTION_WORDS) m.groupValues[1] else m.value
        }
        // A quote mark stuck to the end of a word that is not a dropped g ("Know'" but not "Goin'"), nor a
        // short contraction cut off by OCR ("He'" for "He'll", which [agree] can restore).
        t = t.replace(Regex("""(?<=[A-Za-z])['’](?=\s|\)|$)""")) { m ->
            val before = t.substring(0, m.range.first)
            val word = before.takeLastWhile { it.isLetter() }
            if (before.endsWith("in", ignoreCase = true) || word.length <= 2) m.value else ""
        }
        // A space before a bracket ("Music(Tacet)"), and no stray stop after a number ("Part 5. (Tacet)").
        t = t.replace(Regex("""(?<=[\p{L}\d])\("""), " (").replace(Regex("""(?<=\d)\.(?=\s*\()"""), "")
        // Junk after the end: "(Tacet)’*", "Part 3 >".
        t = t.replace(Regex("""[^\p{L}\p{N})!?]+$"""), "")
        // An opening quote with no closing one.
        if (t.count { it == '‘' } > t.count { it == '’' }) t = t.replace("‘", "")
        t = t.split(' ').joinToString(" ") { w -> fixWord(w, vocab, headingWords, names) }
        t = t.replace(Regex("""\s+"""), " ").trim()
        return if (prefix.isEmpty()) t else "$prefix $t"
    }

    /** One word of a title: odd capitals, "l" for "I", and close misspellings of words the script uses. */
    private fun fixWord(raw: String, vocab: Map<String, Int>, headingWords: Map<String, Int>, names: Set<String>): String {
        val lead = raw.takeWhile { !it.isLetterOrDigit() }
        val tail = raw.takeLastWhile { !it.isLetterOrDigit() && it != '\'' && it != '’' }
        if (lead.length + tail.length >= raw.length) return raw
        var w = raw.substring(lead.length, raw.length - tail.length)
        // A possessive keeps its "'s": "Eulalie's Ballet" is not a misspelling of "Eulalie".
        Regex("""^(.{3,})(['’]s)$""").matchEntire(w)?.let { m ->
            return lead + fixWord(m.groupValues[1], vocab, headingWords, names) + m.groupValues[2] + tail
        }
        // "l'm", "l" for I.
        if (w == "l" || Regex("""^[lT]['’](m|ll|ve|d)$""").matches(w)) w = "I" + w.substring(1)
        // A capital I read as "l" at the start of a word: "lce Cream", when the script uses "ice" far more than "lce".
        if (w.length >= 3 && w[0] == 'l' && w[1].isLowerCase()) {
            val asI = vocab["i" + w.substring(1).lowercase()] ?: 0
            if (asI >= 3 && asI >= 3 * (vocab[w.lowercase()] ?: 0)) w = "I" + w.substring(1)
        }
        // "CoOkies", "DoWn": a capital after small letters inside a title-case word (not "McNeil").
        if (Regex("""^[A-Z][a-z]+[A-Z][a-z]*$""").matches(w) && !w.startsWith("Mc") && !w.startsWith("Mac")) {
            w = w.first() + w.substring(1).lowercase()
        }
        val key = plain(w.lowercase())
        if (key.length >= 4 && key.all { it.isLetter() || it == '\'' || it == '’' }) {
            // The vocabulary already includes the headings' own words.
            val seen = vocab[key] ?: headingWords[key] ?: 0
            // Corrections come only from words that are safe to trust: the headings' own small vocabulary
            // ("Part", "Tacet") and character names ("Toad"), or, for long words, common words of the script.
            // A short rare word ("Hill") is never turned into a common one ("Will").
            fun weight(v: String) = maxOf(
                // A word the headings share counts everywhere it appears (unrecognised headings too).
                // Only words most titles share (Tacet, Part): "Know" in two titles must not turn "Snow" into "Know".
                if ((headingWords[v] ?: 0) >= 3) maxOf(headingWords.getValue(v), vocab[v] ?: 0) else 0, if (v in names) maxOf(3, vocab[v] ?: 0) else 0,
                if (key.length >= 7 && seen <= 1 && (vocab[v] ?: 0) >= 2) maxOf(3, vocab[v] ?: 0) else 0)
            val maxDist = if (key.length >= 8) 2 else 1
            val best = (headingWords.keys + names + vocab.keys).asSequence().distinct()
                .filter { it != key && kotlin.math.abs(it.length - key.length) <= maxDist && weight(it) >= 3 && weight(it) >= 4 * seen }
                .map { it to editDistance(key, it) }
                .filter { (_, d) -> d in 1..maxDist }
                .sortedWith(compareBy({ it.second }, { -weight(it.first) }))
                .firstOrNull()?.first
                // Only an accent was wrong ("Séeds").
                ?: key.takeIf { w.any { c -> c.code > 127 } && (vocab[it] ?: 0) + (headingWords[it] ?: 0) >= 2 }
            if (best != null) w = matchCase(best, w)
        }
        return lead + w + tail
    }

    /** Lower-case words of [text] for the vocabulary, with apostrophes kept and accents removed. */
    fun words(text: String): List<String> =
        Regex("""[\p{L}'’]+""").findAll(text).map { plain(it.value.lowercase().trim('\'', '’')) }.filter { it.length >= 2 }.toList()

    /** Removes the common accents OCR adds to plain letters ("Séeds", "Tácet"). */
    private fun plain(s: String): String = buildString {
        for (c in s) append(
            when (c) {
                'á', 'à', 'â', 'ä', 'ã', 'å' -> 'a'
                'é', 'è', 'ê', 'ë' -> 'e'
                'í', 'ì', 'î', 'ï' -> 'i'
                'ó', 'ò', 'ô', 'ö', 'õ' -> 'o'
                'ú', 'ù', 'û', 'ü' -> 'u'
                else -> c
            },
        )
    }

    private fun matchCase(word: String, like: String): String = when {
        like.all { !it.isLetter() || it.isUpperCase() } && like.count { it.isLetter() } > 1 -> word.uppercase()
        like.first().isUpperCase() -> word.replaceFirstChar { it.uppercase() }
        else -> word
    }

    internal fun editDistance(a: String, b: String): Int {
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            cur.copyInto(prev)
        }
        return prev[b.length]
    }

    /**
     * A title that is a near copy of another heading's ("He' Never Know" and "He'll Never Know (Reprise)") takes
     * the other's wording when its own has a word the script never uses and the other's does not.
     */
    fun agree(titles: List<String>, vocab: Map<String, Int>): List<String> {
        fun base(t: String) = t.replace(NUMBER, "").replace(Regex("""\s*\([^)]*\)\s*$"""), "").trim()
        // A word cut short at an apostrophe ("He'") is not a known word, however common "he" is.
        fun known(t: String) = !Regex("""\b\p{L}{1,2}['’](?=\s|$)""").containsMatchIn(t) && words(t).all { (vocab[it] ?: 0) >= 2 }
        return titles.map { t ->
            val b = base(t)
            if (b.length < 8 || known(b)) return@map t
            val other = titles.map(::base).firstOrNull { o -> o != b && known(o) && editDistance(o.lowercase(), b.lowercase()) <= 2 }
            if (other == null) t else t.replace(b, other)
        }
    }
}
