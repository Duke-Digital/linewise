package tech.dukedigital.linewise.voices

/**
 * Lines several characters say at once: how a line marked as different sentences is dealt out,
 * and how the voices are laid over each other.
 */
object Together {
    /** A sentence ends at . ! ? or …, with any closing quote or bracket, before a space. */
    private val SENTENCE_END = Regex("""(?<=[.!?…]["'”’)\]]?)\s+""")

    /** Titles whose full stop does not end a sentence ("Mr. Smith"). */
    private val TITLES = setOf("mr", "mrs", "ms", "dr", "st", "jr", "sr", "prof", "capt", "lt", "sgt", "col", "gen", "rev", "mt", "vs", "etc")

    fun sentences(text: String): List<String> {
        val t = text.trim()
        val out = ArrayList<String>()
        var from = 0
        for (m in SENTENCE_END.findAll(t)) {
            val before = t.substring(from, m.range.first)
            val lastWord = before.substringAfterLast(' ').trimEnd('.').lowercase()
            if (before.endsWith('.') && lastWord in TITLES) continue
            out += before.trim()
            from = m.range.last + 1
        }
        out += t.substring(from).trim()
        return out.filter { it.isNotEmpty() }
    }

    /**
     * [text] dealt out to [voices] speakers in turn, a sentence each: the first voice gets sentences 1, 4, 7…, the
     * second 2, 5, 8… With fewer sentences than voices, fewer parts; with one sentence, the whole text.
     */
    fun parts(text: String, voices: Int): List<String> {
        val s = sentences(text)
        if (s.size <= 1 || voices <= 1) return listOf(text.trim())
        val n = minOf(voices, s.size)
        return (0 until n).map { v -> s.indices.filter { it % n == v }.joinToString(" ") { s[it] } }
    }

    /** When each voice starts, in ms: the same words a little apart, different sentences further apart so each is heard. */
    fun delayMillis(voice: Int, split: Boolean): Int = voice * if (split) 450 else 45

    /** Each voice's level: the first fullest, the others a little behind, as if further from the listener. */
    fun gain(voice: Int): Float = if (voice == 0) 1f else 0.8f
}
