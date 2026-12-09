package tech.dukedigital.linewise.voices

import tech.dukedigital.linewise.model.Item

/** One entry of a script's pronunciation list: a word as written and how to say it. */
@kotlinx.serialization.Serializable
data class Pronunciation(val word: String, val respelling: String)

/**
 * Respellings for the natural voices: "Jekyll" said as
 * "Jeck-ul". Plain letters, not phonetic symbols: the model reads text, and checked on the S24 Ultra it follows a
 * respelling, hyphens included. Respellings are kept in lower case, since a run of capitals can be read out letter by
 * letter ("JEK-ul" came out as "G kill").
 */
object Respell {
    /** How a respelling is stored: single spaces, lower case. */
    fun normalise(respelling: String): String = respelling.trim().replace(Regex("\\s+"), " ").lowercase()

    /** How a word is stored: as written, single spaces, without surrounding punctuation. */
    fun normaliseWord(word: String): String = word.trim().replace(Regex("\\s+"), " ").trim { !it.isLetterOrDigit() }

    /**
     * [text] with every listed word replaced by its respelling: whole words, any case ("JEKYLL", "Jekyll's"), longer
     * entries first so "Dr. Jekyll" wins over "Jekyll". Capital first letters are kept where the
     * script has them.
     */
    fun apply(text: String, entries: List<Pronunciation>): String = compile(entries)(text)

    /** [apply] for one list, its patterns compiled once: for respelling many lines in a row. */
    fun compile(entries: List<Pronunciation>): (String) -> String {
        if (entries.isEmpty()) return { it }
        val rules = rules(entries)
        return { text -> rules.fold(text) { t, (re, say) -> re.replace(t) { m -> matchCase(m.value, say) } } }
    }

    private fun rules(entries: List<Pronunciation>) = entries.sortedByDescending { it.word.length }.mapNotNull { e ->
        val word = normaliseWord(e.word)
        val say = normalise(e.respelling)
        if (word.isEmpty() || say.isEmpty()) null
        else Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(word) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE) to say
    }

    /**
     * [apply], with each character of the result mapped to a position in [text] (a respelling's letters to the word
     * it replaces), so a voice that reports where it is in what it says can still highlight the printed word: the
     * phone's own voice.
     */
    fun applyMapped(text: String, entries: List<Pronunciation>): Pair<String, IntArray> {
        var t = text
        var map = IntArray(text.length) { it }
        for ((re, say) in rules(entries)) {
            val sb = StringBuilder()
            val next = ArrayList<Int>(t.length)
            var at = 0
            for (m in re.findAll(t)) {
                for (k in at until m.range.first) { sb.append(t[k]); next += map[k] }
                val r = matchCase(m.value, say)
                val len = m.value.length
                for (j in r.indices) { sb.append(r[j]); next += map[m.range.first + (j * len / r.length).coerceAtMost(len - 1)] }
                at = m.range.last + 1
            }
            if (at == 0 && sb.isEmpty()) continue
            for (k in at until t.length) { sb.append(t[k]); next += map[k] }
            t = sb.toString()
            map = next.toIntArray()
        }
        return t to map
    }

    /** [say] with capital first letters where [written] has them, word by word when both have as many words. */
    private fun matchCase(written: String, say: String): String {
        fun cap(w: String, like: String) = if (like.firstOrNull()?.isUpperCase() == true) w.replaceFirstChar { it.uppercase() } else w
        val a = written.split(' ')
        val b = say.split(' ')
        return if (a.size == b.size) b.indices.joinToString(" ") { cap(b[it], a[it]) } else cap(say, written)
    }

    /**
     * The words of a line in order, each once (ignoring case), for picking one to respell: letters with inner
     * apostrophes or hyphens, possessives dropped ("Jekyll's" is "Jekyll"); numbers left out.
     */
    fun wordsOf(text: String): List<String> =
        Regex("""\p{L}[\p{L}'’-]*""").findAll(text).map { stem(it.value.trimEnd('-', '\'', '’')) }
            .filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.toList()

    /** Whether [text] uses any of [entries]: a line to make again when they change. */
    fun uses(text: String, entries: List<Pronunciation>): Boolean = apply(text, entries) != text

    /** A word without a possessive or trailing apostrophe: "Jekyll's" is "Jekyll". */
    private fun stem(w: String) = w.trim('\'', '’').removeSuffix("'s").removeSuffix("’s").removeSuffix("'S").removeSuffix("’S")

    private val COMMON = setOf(
        "the", "and", "but", "for", "you", "your", "yes", "not", "now", "what", "when", "where", "who", "why", "how",
        "this", "that", "there", "then", "they", "she", "her", "his", "him", "all", "are", "was", "were", "with", "from",
        "have", "has", "had", "will", "would", "can", "could", "should", "just", "well", "oh", "ah", "god", "lord", "sir",
        "mister", "missus", "miss", "doctor", "mr", "mrs", "ms", "dr", "please", "thank", "thanks", "okay", "hey", "hello",
        "good", "come", "look", "listen", "wait", "stop", "here", "one", "two", "three", "monday", "tuesday", "wednesday",
        "thursday", "friday", "saturday", "sunday", "january", "february", "march", "april", "may", "june", "july",
        "august", "september", "october", "november", "december", "christmas", "english", "america", "american",
        // Words cast lists use for roles rather than names.
        "voice", "voices", "ensemble", "chorus", "captain", "conductor", "driver", "stranger", "farmer", "secretary",
        "townspeople", "quartet", "trio", "constable", "passenger", "passengers", "dancer", "dancers", "male", "female",
        "offstage", "onstage", "narrator", "officer", "servant", "guard", "soldier", "messenger", "all", "both", "others",
    )

    /**
     * Words worth checking in a script, most frequent first: the characters' names, then words capitalised in the middle
     * of a sentence (names of people and places), which are what a voice most often gets wrong. Leaves out words
     * already in [known], contractions, common role words, and words the script also prints in lower case in its lines or directions
     * ("MOVING MAN" is not a name).
     */
    fun candidates(names: List<String>, items: List<Item>, known: List<Pronunciation>, max: Int = 30): List<String> {
        val have = known.map { normaliseWord(it.word).lowercase() }.toSet()
        val lines = items.flatMap { i ->
            when (i) {
                is Item.Line -> listOf(i.text)
                is Item.ParallelBlock -> i.lanes.flatMap { l -> l.lines.map { it.text } }
                else -> emptyList()
            }
        }
        val word = Regex("[\\p{L}][\\p{L}'’]*")
        // A word the script also prints in lower case is an ordinary word ("man", "chorus", "nature"), not a name.
        val directions = items.filterIsInstance<Item.Direction>().map { it.text }
        val ordinary = (lines + directions).flatMap { t -> word.findAll(t).map { it.value }.filter { w -> w.all { !it.isLetter() || it.isLowerCase() } }.toList() }.toSet()
        val counts = LinkedHashMap<String, Int>()
        fun count(w: String, n: Int = 1) {
            val key = w.lowercase()
            if (key.length < 3 || key in COMMON || key in have || key in ordinary || key.any { it.isDigit() || it == '\'' || it == '’' }) return
            counts[key] = (counts[key] ?: 0) + n
        }
        // Names count heavily: every one is spoken in someone's cue sooner or later.
        names.flatMap { it.split(Regex("[^\\p{L}'’]+")) }.forEach { count(stem(it), 100) }
        for (text in lines) {
            val words = word.findAll(text).toList()
            for ((k, m) in words.withIndex()) {
                if (k == 0) continue
                val before = text.substring(words[k - 1].range.last + 1, m.range.first)
                // Capitalised after a sentence break is just the start of a sentence.
                if (before.any { it in ".!?:;\"“" }) continue
                val w = stem(m.value)
                if (w.isNotEmpty() && w.first().isUpperCase() && w.drop(1).any { it.isLowerCase() }) count(w)
            }
        }
        // Shown the way lines print the word when they print it in mixed case ("Jekyll"), else capitalised.
        val shown = HashMap<String, String>()
        for (text in lines) word.findAll(text).forEach { m ->
            val w = stem(m.value)
            if (w.lowercase() in counts && w.first().isUpperCase() && w.drop(1).any { it.isLowerCase() } && w.lowercase() !in shown) shown[w.lowercase()] = w
        }
        return counts.entries.sortedByDescending { it.value }.take(max)
            .map { (k, _) -> shown[k] ?: k.replaceFirstChar { it.uppercase() } }
    }
}
