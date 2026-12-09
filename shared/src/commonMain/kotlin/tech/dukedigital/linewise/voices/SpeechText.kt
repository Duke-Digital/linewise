package tech.dukedigital.linewise.voices

import tech.dukedigital.linewise.speech.Normalise

/**
 * Script text made ready for a generating voice (numbers, abbreviations and OCR noise are
 * normalised before synthesis). A neural model reads what it is given: "1492" or "Mr." or a stray "|" from a scan would come out
 * wrong or garbled. Numbers are spelled the way the line matcher expects to hear them.
 */
object SpeechText {
    private val TITLES = mapOf(
        "mr" to "Mister", "mrs" to "Missus", "ms" to "Miz", "dr" to "Doctor", "st" to "Saint", "jr" to "Junior",
        "sr" to "Senior", "vs" to "versus", "etc" to "et cetera", "prof" to "Professor", "capt" to "Captain",
        "lt" to "Lieutenant", "sgt" to "Sergeant", "col" to "Colonel", "gen" to "General", "rev" to "Reverend",
    )
    private val ORDINAL_ONES = mapOf(
        "one" to "first", "two" to "second", "three" to "third", "five" to "fifth", "eight" to "eighth",
        "nine" to "ninth", "twelve" to "twelfth",
    )

    // Compiled once: prepare runs for every line when a run's voices are estimated or made.
    private val DASH = Regex("\\s*(—|–|--+)\\s*")
    private val TITLE = Regex("\\b(Mr|Mrs|Ms|Dr|St|Jr|Sr|vs|etc|Prof|Capt|Lt|Sgt|Col|Gen|Rev)\\.?(?=\\s|$|[,;:!?])", RegexOption.IGNORE_CASE)
    private val MONEY = Regex("\\$(\\d[\\d,]*)")
    private val PERCENT = Regex("(\\d[\\d,]*)\\s?%")
    private val TIME = Regex("\\b(\\d{1,2}):(\\d{2})\\b")
    private val ORDINAL = Regex("\\b(\\d+)(st|nd|rd|th)\\b", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("\\b\\d{1,3}(,\\d{3})+\\b|\\b\\d+\\b")
    private val SHOUT = Regex("\\b[A-Z]{4,}\\b")
    private val STRAY = Regex("[|_*#~^<>{}\\[\\]•·¶§]")
    private val SPACE_BEFORE_MARK = Regex("\\s+([,.;:!?])")
    private val SPACES = Regex("\\s{2,}")

    fun prepare(text: String): String {
        var t = text
            .replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"')
            .replace("…", "...")
            // Dashes are pauses.
            .replace(DASH, ", ")
        // Abbreviated titles and words, with or without their full stop.
        t = TITLE
            .replace(t) { m -> TITLES.getValue(m.groupValues[1].lowercase()) }
        t = t.replace("&", " and ")
        // Money, percentages, times, ordinals, then plain numbers (with or without thousands separators).
        t = MONEY.replace(t) { m -> spell(m.groupValues[1]) + if (m.groupValues[1] == "1") " dollar" else " dollars" }
        t = PERCENT.replace(t) { m -> spell(m.groupValues[1]) + " percent" }
        t = TIME.replace(t) { m ->
            val h = spell(m.groupValues[1]); val mm = m.groupValues[2]
            when {
                mm == "00" -> "$h o'clock"
                mm.startsWith("0") -> "$h oh ${spell(mm.drop(1))}"
                else -> "$h ${spell(mm)}"
            }
        }
        t = ORDINAL.replace(t) { m -> ordinal(spell(m.groupValues[1])) }
        t = NUMBER.replace(t) { m -> spell(m.value) }
        // Shouting in capitals ("NO!") is read as a word, not spelled out letter by letter.
        t = SHOUT.replace(t) { m -> m.value.lowercase().replaceFirstChar { it.uppercase() } }
        // Marks a scan leaves behind, and brackets around stage business that stays in a line.
        t = t.replace(STRAY, " ")
        return t.replace(SPACE_BEFORE_MARK, "$1").replace(SPACES, " ").trim()
    }

    private fun spell(digits: String) = Normalise.numberWords(digits.replace(",", "")).joinToString(" ")

    private fun ordinal(words: String): String {
        val last = words.substringAfterLast(' ')
        val head = words.dropLast(last.length)
        val ord = ORDINAL_ONES[last] ?: when {
            last.endsWith("y") -> last.dropLast(1) + "ieth"
            else -> last + "th"
        }
        return head + ord
    }
}
