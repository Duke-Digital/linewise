package tech.dukedigital.linewise.speech

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

/**
 * How closely a spoken line must match the script before rehearsal moves on (the
 * threshold and strictness are settings). [cover] is the share of the line's weight that must be heard; [word] is
 * how alike a heard word and a script word must be to count.
 */
@Serializable
enum class Strictness(val cover: Double, val word: Double) {
    LOOSE(0.6, 0.55),
    NORMAL(0.75, 0.6),
    STRICT(0.9, 0.75),
}

/** One word of the line, where it sits in the text the matcher was given, and how much it counts. */
data class LineWord(val key: String, val range: IntRange, val weight: Double, val chunk: Int)

/** How much of the line has been heard. */
data class LineMatch(
    /** Per line word: heard. */
    val heard: List<Boolean>,
    /** Share of the line's weight heard, 0..1. */
    val cover: Double,
    /** Chunks (phrases between punctuation) counted as said, in order; the line "fills in" by these. */
    val chunksSaid: List<Boolean>,
    /** The user has reached the line's last words (for moving on, and for partners who interrupt). */
    val reachedEnd: Boolean,
    /** Enough is heard and the end is reached: rehearsal can move on. */
    val passed: Boolean,
) {
    /** The line is said up to here: the end of the last chunk said, as an index into the line's words. */
    fun saidThrough(words: List<LineWord>): Int = words.indexOfLast { w -> chunksSaid.getOrElse(w.chunk) { false } }
}

/**
 * Compares what the recogniser heard with one line of the script. Tolerant by design: heard words
 * only need to resemble the script's (the model writes rare words by sound, "broffals" for "brothels"), little
 * words such as "the" count for little, extra heard words (a false start, "um", a partner's tail) are skipped, and
 * two words may match one ("all right" and "alright"). The alignment keeps order, so words heard out of order count
 * once.
 */
class LineMatcher(text: String, private val strictness: Strictness = Strictness.NORMAL) {
    val words: List<LineWord> = Normalise.lineWords(text)
    private val total = words.sumOf { it.weight }
    private val chunkCount = (words.maxOfOrNull { it.chunk } ?: -1) + 1

    fun match(heard: Heard): LineMatch {
        val hyp = heard.words.flatMap { Normalise.keys(it.text) }
        val matched = align(hyp)
        val cover = if (total == 0.0) 1.0 else words.indices.filter { matched[it] }.sumOf { words[it].weight } / total
        val chunksSaid = (0 until chunkCount).map { c ->
            val ws = words.indices.filter { words[it].chunk == c }
            val w = ws.sumOf { words[it].weight }
            w == 0.0 || ws.filter { matched[it] }.sumOf { words[it].weight } / w >= CHUNK_SAID
        }
        val reachedEnd = words.isEmpty() || endWords().any { matched[it] }
        return LineMatch(matched, cover, chunksSaid, reachedEnd, reachedEnd && cover >= strictness.cover)
    }

    /**
     * The line's last word that carries weight and the little words after it. A line whose last word is misheard
     * every time can still pass when the user stops speaking (rehearsal's silence rule).
     */
    private fun endWords(): List<Int> {
        val lastContent = words.indexOfLast { it.weight >= 1.0 }.takeIf { it >= 0 } ?: 0
        return (lastContent until words.size).toList()
    }

    /** Weighted in-order alignment (a weighted longest common subsequence with 2:1 and 1:2 merges). */
    private fun align(hyp: List<String>): List<Boolean> {
        val n = words.size
        val m = hyp.size
        if (n == 0 || m == 0) return List(n) { false }
        // best[i][j]: best score aligning the first i line words with the first j heard words.
        val best = Array(n + 1) { DoubleArray(m + 1) }
        val move = Array(n + 1) { ByteArray(m + 1) }
        for (i in 1..n) for (j in 1..m) {
            var b = best[i - 1][j]; var mv: Byte = SKIP_LINE
            if (best[i][j - 1] > b) { b = best[i][j - 1]; mv = SKIP_HEARD }
            val one = gain(i - 1, hyp[j - 1])
            if (one > 0 && best[i - 1][j - 1] + one > b) { b = best[i - 1][j - 1] + one; mv = ONE_ONE }
            if (j >= 2) {
                val s = merged(words[i - 1].key, hyp[j - 2] + hyp[j - 1])
                val two = words[i - 1].weight * s
                if (two > 0 && best[i - 1][j - 2] + two > b) { b = best[i - 1][j - 2] + two; mv = ONE_TWO }
            }
            if (i >= 2) {
                val s = merged(words[i - 2].key + words[i - 1].key, hyp[j - 1])
                if (s > 0) {
                    val g = (words[i - 2].weight + words[i - 1].weight) * s
                    if (best[i - 2][j - 1] + g > b) { b = best[i - 2][j - 1] + g; mv = TWO_ONE }
                }
            }
            best[i][j] = b; move[i][j] = mv
        }
        val out = BooleanArray(n)
        var i = n; var j = m
        while (i > 0 && j > 0) when (move[i][j]) {
            SKIP_LINE -> i--
            SKIP_HEARD -> j--
            ONE_ONE -> { out[i - 1] = true; i--; j-- }
            ONE_TWO -> { out[i - 1] = true; i--; j -= 2 }
            else -> { out[i - 1] = true; out[i - 2] = true; i -= 2; j-- }
        }
        return out.toList()
    }

    /** Two words against one ("all right", "alright"): spelled nearly the same, or not at all. */
    private fun merged(a: String, b: String): Double {
        val s = ratio(a, b)
        return if (s >= MERGE) s else 0.0
    }

    private fun gain(i: Int, heard: String): Double {
        val s = similarity(words[i].key, heard)
        return if (s >= strictness.word) words[i].weight * s else 0.0
    }

    companion object {
        /** A chunk counts as said when this share of its weight is heard. */
        const val CHUNK_SAID = 0.6
        /** How alike two words run together and one word must be spelled. */
        const val MERGE = 0.8
        private const val SKIP_LINE: Byte = 0
        private const val SKIP_HEARD: Byte = 1
        private const val ONE_ONE: Byte = 2
        private const val ONE_TWO: Byte = 3
        private const val TWO_ONE: Byte = 4

        /**
         * How alike two normalised words are, 0..1: the better of their spelling and their consonants, so vowel
         * and doubled-letter slips cost little. Words of three letters or fewer must be exact, but for a dropped h or
         * a two-letter word's vowel.
         */
        fun similarity(a: String, b: String): Double {
            if (a == b) return 1.0
            if (a.isEmpty() || b.isEmpty()) return 0.0
            // Words that sound the same: the model cannot tell them apart, so either spelling is the word said.
            HOMOPHONES[a]?.let { if (it == HOMOPHONES[b]) return 1.0 }
            val spelled = ratio(a, b)
            // Short words are recognised whole or replaced by another word ("not" heard for "now" is a different word),
            // except for the slips of unstressed speech: a dropped h ("his" for "is") and a two-letter word's vowel
            // ("is" for "as"; partial credit, below word for word).
            if (min(a.length, b.length) <= 3) return shortSlip(a, b)
            val ca = consonants(a); val cb = consonants(b)
            val sounded = if (ca.length >= 2 && cb.length >= 2) ratio(ca, cb) else 0.0
            return max(spelled, sounded)
        }

        private fun shortSlip(a: String, b: String): Double {
            // A dropped or silent h: "his" for "is", "john" for "jon".
            if (a.replace("h", "") == b.replace("h", "") && a.replace("h", "").isNotEmpty()) return 0.8
            val vowels = "aeiou"
            if (a.length == 2 && b.length == 2 && a[1] == b[1] && a[1] !in vowels && a[0] in vowels && b[0] in vowels) return 0.6
            return 0.0
        }

        /**
         * Sets of words that sound alike, by normalised key (no apostrophes). "Thanks. You too." was heard as "thanks
         * you two" on the phone (2026-12-01) and failed.
         */
        private val HOMOPHONES: Map<String, Int> = listOf(
            "to too two", "for four fore", "there their theyre", "your youre", "no know", "knew new",
            "here hear", "where wear ware", "whole hole", "one won", "eight ate", "by buy bye", "right write rite",
            "would wood", "see sea", "son sun", "wait weight", "peace piece", "meet meat", "eye aye i", "our hour",
            "whose whos", "weather whether", "which witch", "not knot", "knight night", "road rode rowed",
            "so sew sow", "through threw", "blue blew", "red read", "past passed", "allowed aloud",
            "dear deer", "male mail", "tail tale", "week weak", "be bee", "in inn", "we wee", "ill isle aisle",
            "heard herd", "seen scene", "sight site cite", "way weigh", "made maid", "plain plane", "rain reign rein",
        ).withIndex().flatMap { (k, set) -> set.split(' ').map { it to k } }.toMap()

        fun ratio(a: String, b: String) = 1.0 - levenshtein(a, b).toDouble() / max(a.length, b.length)

        private fun consonants(s: String): String {
            val sb = StringBuilder()
            for ((k, c) in s.withIndex()) {
                if (k > 0 && c in "aeiouy") continue
                if (sb.isNotEmpty() && sb.last() == c) continue
                sb.append(c)
            }
            return sb.toString()
        }

        fun levenshtein(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            var cur = IntArray(b.length + 1)
            for (i in 1..a.length) {
                cur[0] = i
                for (j in 1..b.length) {
                    cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                }
                val t = prev; prev = cur; cur = t
            }
            return prev[b.length]
        }
    }
}

/** Script text and heard text brought to the same form: lower case letters, numbers spelled out, no apostrophes. */
object Normalise {
    /** Little words: dropping one should not fail a line, so they count for less. */
    private val LITTLE = setOf(
        "a", "an", "the", "and", "or", "but", "of", "to", "in", "on", "at", "for", "with", "is", "it", "its", "be",
        "oh", "ah", "um", "uh", "well", "so", "that", "this", "just", "i", "im", "you", "me", "my", "we", "he", "she",
        "as", "are", "was", "were", "been", "has", "had", "have", "his", "her", "him", "them", "they", "our", "your",
        "us", "if", "by", "from", "do", "did", "id", "ive", "youre", "theyre", "its", "there", "than", "then",
    )
    private const val LITTLE_WEIGHT = 0.3

    private val ABBREVIATIONS = mapOf(
        "mr" to listOf("mister"), "mrs" to listOf("missus"), "ms" to listOf("miz"), "dr" to listOf("doctor"),
        "st" to listOf("saint"), "ok" to listOf("okay"), "&" to listOf("and"),
    )

    /** The line's words with their places in [text]; chunks break at sentence and clause punctuation. */
    fun lineWords(text: String): List<LineWord> {
        val out = ArrayList<LineWord>()
        var chunk = 0
        var chunkHasWords = false
        val token = Regex("[\\p{L}\\p{N}&'’]+|[.,;:!?—–()\\[\\]\"]|-{2,}")
        for (m in token.findAll(text)) {
            val t = m.value
            if (t.length == 1 && t[0] in ".,;:!?—–()[]\"" || t.startsWith("--")) {
                if (chunkHasWords && t != "\"") { chunk++; chunkHasWords = false }
                continue
            }
            for (k in keys(t)) {
                out += LineWord(k, m.range, if (k in LITTLE) LITTLE_WEIGHT else 1.0, chunk)
                chunkHasWords = true
            }
        }
        return out
    }

    /** One written word as one or more spoken word keys: "3" is "three", "Mr" is "mister", "don't" is "dont". */
    fun keys(word: String): List<String> {
        val w = word.lowercase().replace("’", "'")
        ABBREVIATIONS[w.trimEnd('.')]?.let { return it }
        if (w.all { it.isDigit() }) return numberWords(w)
        val parts = w.split('-').filter { it.isNotEmpty() }
        return parts.flatMap { p ->
            val k = p.filter { it.isLetterOrDigit() }
            when {
                k.isEmpty() -> emptyList()
                k.all { it.isDigit() } -> numberWords(k)
                else -> listOf(k)
            }
        }
    }

    private val ONES = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    private val TENS = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

    /** Whole numbers as words, the way they are usually said ("1912" as "nineteen twelve"). */
    fun numberWords(digits: String): List<String> {
        val n = digits.toLongOrNull() ?: return listOf(digits)
        if (digits.length == 4 && n in 1100..1999 && n % 100 != 0L) return below100((n / 100).toInt()) + below100((n % 100).toInt())
        return spell(n)
    }

    private fun below100(n: Int): List<String> = when {
        n < 20 -> listOf(ONES[n])
        n % 10 == 0 -> listOf(TENS[n / 10])
        else -> listOf(TENS[n / 10], ONES[n % 10])
    }

    private fun spell(n: Long): List<String> = when {
        n < 100 -> below100(n.toInt())
        n < 1000 -> listOf(ONES[(n / 100).toInt()], "hundred") + (if (n % 100 != 0L) below100((n % 100).toInt()) else emptyList())
        n < 1_000_000 -> spell(n / 1000) + "thousand" + (if (n % 1000 != 0L) spell(n % 1000) else emptyList())
        else -> listOf(n.toString())
    }
}
