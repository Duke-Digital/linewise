package tech.dukedigital.linewise.harness

import tech.dukedigital.linewise.model.Item
import java.io.File
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants

/**
 * `harness labels <fixture|screenplays>`: the importer's lines against the labelled
 * `script.xml` beside each typed screenplay. Each labelled speech (speaker and words) is matched, in order, to the
 * imported line sharing most of its words; then speakers are compared. Prints counts only, never script text.
 */
object ScreenplayLabels {
    data class Speech(val speaker: String, val words: List<String>)

    data class Score(val labelled: Int, val found: Int, val agree: Int, val extraLines: Int, val scenes: Int, val labelledScenes: Int) {
        val agreement: Double get() = if (found == 0) 0.0 else agree.toDouble() / found
        val coverage: Double get() = if (labelled == 0) 0.0 else found.toDouble() / labelled
    }

    fun run(which: String, verbose: Boolean) {
        val fixtures = if (which == "screenplays") Fixture.entries.filter { it.screenplay } else listOf(Fixture.byKey(which))
        for (f in fixtures) {
            val s = score(f, verbose)
            println("%-24s speeches %5d  found %5.1f%%  speakers agree %5.1f%%  lines with no speech %4d  scenes %4d of %4d".format(
                f.key, s.labelled, s.coverage * 100, s.agreement * 100, s.extraLines, s.scenes, s.labelledScenes))
        }
    }

    fun labelsFile(f: Fixture) = File(FixtureStore.pdf(f).parentFile, "script.xml")

    fun score(f: Fixture, verbose: Boolean = false): Score {
        val (speeches, sceneCount) = read(labelsFile(f))
        val r = Render.import(f)
        val names = r.characters.associate { it.id to it.name }
        val lines = r.items.filterIsInstance<Item.Line>().map { l ->
            // Parentheticals are not in the labelled words.
            l.speaker.members.joinToString("+") { names[it] ?: "?" } to words(l.text.replace(Regex("""\([^()]*\)"""), " "))
        }
        val scenes = r.items.count { it is Item.Heading && it.level == tech.dukedigital.linewise.model.HeadingLevel.SCENE }
        // Speeches and lines aligned in order, for the best total overlap (as sequence alignment does): a pair counts
        // only when they share at least half their letters, and either side may skip.
        val sp = speeches.filter { it.words.isNotEmpty() }
        val n = sp.size; val m = lines.size
        val score = Array(n + 1) { DoubleArray(m + 1) }
        val gramsA = sp.map { grams(it.words) }
        val gramsB = lines.map { grams(it.second) }
        fun pair(i: Int, j: Int): Double {
            // Only nearby positions, by share of the way through: keeps this quick on long scripts.
            if (kotlin.math.abs(i.toDouble() / n - j.toDouble() / m) > 0.15) return 0.0
            return overlap(gramsA[i], gramsB[j]).takeIf { it >= 0.5 } ?: 0.0
        }
        val pairs = Array(n) { i -> DoubleArray(m) { j -> pair(i, j) } }
        for (i in 1..n) for (j in 1..m) {
            val take = if (pairs[i - 1][j - 1] > 0) score[i - 1][j - 1] + pairs[i - 1][j - 1] else Double.NEGATIVE_INFINITY
            score[i][j] = maxOf(score[i - 1][j], score[i][j - 1], take)
        }
        val used = BooleanArray(m)
        var found = 0
        var agree = 0
        val disagreements = mutableMapOf<String, Int>()
        val debug = System.getenv("LABELS_DEBUG") != null
        val matched = BooleanArray(n)
        var i = n; var j = m
        while (i > 0 && j > 0) {
            val p = pairs[i - 1][j - 1]
            when {
                p > 0 && score[i][j] == score[i - 1][j - 1] + p -> {
                    matched[i - 1] = true; used[j - 1] = true; found++
                    if (same(sp[i - 1].speaker, lines[j - 1].first)) agree++
                    else disagreements.merge("${sp[i - 1].speaker} -> ${lines[j - 1].first}", 1, Int::plus)
                    i--; j--
                }
                score[i][j] == score[i - 1][j] -> i--
                else -> j--
            }
        }
        if (debug) sp.indices.filter { !matched[it] }.take(12).forEach { println("MISS ${sp[it].speaker}: ${sp[it].words.take(14).joinToString(" ")}") }
        // Lines no labelled speech took: action or headings read as speech, mostly.
        val extra = used.count { !it }
        if (verbose) {
            println("${f.key}: disagreements (labelled -> imported), most common:")
            disagreements.entries.sortedByDescending { it.value }.take(25).forEach { println("  %4d  %s".format(it.value, it.key)) }
            val extraBy = lines.indices.filter { !used[it] }.groupingBy { lines[it].first }.eachCount()
            println("lines with no labelled speech, by speaker:")
            extraBy.entries.sortedByDescending { it.value }.take(25).forEach { println("  %4d  %s".format(it.value, it.key)) }
        }
        return Score(n, found, agree, extra, scenes, sceneCount)
    }

    /** Speakers compared without extensions and punctuation: "ANDY (AS BO PEEP)" is ANDY. */
    private fun same(label: String, imported: String): Boolean {
        // Normalised as the importer does ("LUTHOR'S VOICE" is LUTHOR's part), so only real differences count.
        fun norm(s: String) = tech.dukedigital.linewise.importer.Cues.normaliseName(tech.dukedigital.linewise.importer.Screenplay.withoutExtensions(s.uppercase().trimEnd('.')))
            .substringBefore('(').uppercase().filter { it.isLetterOrDigit() || it == ' ' }.trim().replace(Regex("\\s+"), " ")
        return norm(label) == norm(imported)
    }

    /**
     * Shared three-letter chunks of the two texts' letters, so tokenising differences ("ca n't" in the labels,
     * "can't" in the script) do not count.
     */
    private fun grams(ws: List<String>): List<String> {
        val t = ws.joinToString("").filter { it.isLetterOrDigit() }
        return if (t.length < 3) listOf(t) else (0..t.length - 3).map { t.substring(it, it + 3) }
    }

    private fun overlap(ga: List<String>, gb: List<String>): Double {
        if (ga.isEmpty() || gb.isEmpty() || ga == listOf("") || gb == listOf("")) return 0.0
        val counts = HashMap<String, Int>()
        gb.forEach { counts.merge(it, 1, Int::plus) }
        var hit = 0
        for (g in ga) { val c = counts[g] ?: 0; if (c > 0) { hit++; counts[g] = c - 1 } }
        return hit.toDouble() / maxOf(ga.size, gb.size)
    }

    private fun words(t: String): List<String> =
        t.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).map { it.trim('\'') }.filter { it.isNotEmpty() }

    /** The labelled speeches in order (words of their spoken sentences) and the number of scene headings. */
    private fun read(file: File): Pair<List<Speech>, Int> {
        val out = mutableListOf<Speech>()
        var scenes = 0
        val r = XMLInputFactory.newInstance().apply { setProperty(XMLInputFactory.SUPPORT_DTD, false) }
            .createXMLStreamReader(file.inputStream())
        var speaker: String? = null
        var words = mutableListOf<String>()
        var inManner = false
        var inWord = false
        var heading = false
        val text = StringBuilder()
        while (r.hasNext()) {
            when (r.next()) {
                XMLStreamConstants.START_ELEMENT -> when (r.localName) {
                    "speech" -> { speaker = r.getAttributeValue(null, "speaker"); words = mutableListOf() }
                    "sentence" -> inManner = r.getAttributeValue(null, "type") == "manner"
                    "word" -> { inWord = true; text.setLength(0) }
                    "stageDirection" -> { heading = true; text.setLength(0) }
                }
                XMLStreamConstants.CHARACTERS -> if (inWord || heading) text.append(r.text)
                XMLStreamConstants.END_ELEMENT -> when (r.localName) {
                    "word" -> {
                        inWord = false
                        if (speaker != null && !inManner) words += words(text.toString())
                    }
                    "stageDirection" -> {
                        heading = false
                        if (Regex("^\\s*(INT|EXT|I/E|INT\\./EXT|EXT\\./INT)[.\\s/]").containsMatchIn(text)) scenes++
                    }
                    "speech" -> { speaker?.let { out += Speech(it, words) }; speaker = null }
                }
            }
        }
        return out to scenes
    }
}
