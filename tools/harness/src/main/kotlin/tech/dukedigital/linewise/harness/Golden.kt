package tech.dukedigital.linewise.harness

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tech.dukedigital.linewise.importer.ImportResult
import tech.dukedigital.linewise.model.ImportFlag
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.allLines
import java.io.File

/**
 * Expected-output summaries. They hold counts and character names only, never script
 * text, so they are committed. A change in parser output shows as a diff for a person to review.
 */
@Serializable
data class Summary(
    val bodyPages: String,
    val itemCounts: Map<String, Int>,
    val characters: List<CharacterSummary>,
    val infoBlockKinds: List<String>,
    val reviewCounts: Map<String, Int>,
)

@Serializable
data class CharacterSummary(val name: String, val status: String, val lines: Int, val aliases: List<String>)

@Serializable
data class Labels(
    val note: String,
    val pages: Map<String, List<String>> = emptyMap(),
    /** Group, list, ALL and counted cues with who really speaks them (group and list resolution). */
    val collective: List<CollectiveLabel> = emptyList(),
    /**
     * Side-by-side blocks starting on each page, in order (parallel blocks): each block is its
     * lanes left to right, each lane the speakers of its runs in order ("DANVERS", "EMMA", "DANVERS").
     */
    val lanes: Map<String, List<List<List<String>>>> = emptyMap(),
)

/** Every line starting on [page] whose printed cue is [printed] should resolve to [members] (names, any order). */
@Serializable
data class CollectiveLabel(val page: String, val printed: String, val members: List<String>, val why: String = "")

/** Each case is right, or wrong but flagged for review (which is acceptable), or wrong and silent. */
data class CollectiveScore(val correct: Int, val flagged: Int, val wrong: List<String>) {
    val total: Int get() = correct + flagged + wrong.size
}

data class LabelScore(val correct: Int, val total: Int, val mismatches: List<String>) {
    val accuracy: Double get() = if (total == 0) 1.0 else correct.toDouble() / total
}

object Golden {
    private val json = Json { prettyPrint = true; encodeDefaults = true }

    fun summarise(r: ImportResult): Summary {
        val counts = r.items.allLines().flatMap { it.speaker.members }.groupingBy { it }.eachCount()
        return Summary(
            bodyPages = r.report.bodyPages.toString(),
            itemCounts = r.items.groupingBy { it::class.simpleName!! }.eachCount().toSortedMap(),
            characters = r.characters.map { c -> CharacterSummary(c.name, c.status.name, counts[c.id] ?: 0, c.aliases.sorted()) },
            infoBlockKinds = r.infoBlocks.map { it.kind.name },
            reviewCounts = r.review.groupingBy { it::class.simpleName!! }.eachCount().toSortedMap(),
        )
    }

    /** Compares the speakers of lines starting on each labelled page with the hand labels, position by position. */
    fun score(r: ImportResult, labels: Labels): LabelScore {
        var correct = 0; var total = 0
        val bad = mutableListOf<String>()
        for ((page, expected) in labels.pages) {
            val actual = r.items.filterIsInstance<Item.Line>()
                .filter { it.import.source.firstOrNull()?.page == page }
                .map { Render.speakerName(r, it.speaker) }
            total += expected.size
            // A shared line is labelled "A+B"; compare as sets, since member order carries no meaning.
            fun set(s: String?) = s?.split('+')?.toSet()
            expected.forEachIndexed { i, e -> if (set(actual.getOrNull(i)) == set(e)) correct++ else bad += "p$page #${i + 1}: expected $e, got ${actual.getOrNull(i)}" }
            if (actual.size > expected.size) bad += "p$page: ${actual.size - expected.size} extra lines"
        }
        return LabelScore(correct, total, bad)
    }

    /** Labelled side-by-side blocks that came out with the right lanes and singers, and what differs in the rest. */
    fun scoreLanes(r: ImportResult, labels: Labels): Pair<Int, List<String>> {
        var right = 0
        val bad = mutableListOf<String>()
        for ((page, blocks) in labels.lanes) {
            val got = r.items.filterIsInstance<Item.ParallelBlock>().filter { it.import.source.firstOrNull()?.page == page }.map { b ->
                b.lanes.map { lane ->
                    lane.lines.map { Render.speakerName(r, it.speaker) }.fold(listOf<String>()) { acc, n -> if (acc.lastOrNull() == n) acc else acc + n }
                }
            }
            blocks.forEachIndexed { i, want ->
                val have = got.getOrNull(i)
                if (have == want) right++ else bad += "p$page block ${i + 1}: expected $want, got $have"
            }
            if (got.size > blocks.size) bad += "p$page: ${got.size - blocks.size} extra blocks"
        }
        return right to bad
    }

    fun scoreCollective(r: ImportResult, labels: Labels): CollectiveScore {
        var correct = 0; var flagged = 0
        val wrong = mutableListOf<String>()
        for (l in labels.collective) {
            val lines = r.items.allLines().filter { it.import.source.firstOrNull()?.page == l.page && it.speaker.printed == l.printed }.toList()
            if (lines.isEmpty()) { wrong += "p${l.page} '${l.printed}': no such line"; continue }
            for (line in lines) {
                val got = line.speaker.members.map { m -> r.characters.first { it.id == m }.name }.toSet()
                val unsure = line.import.flags.any { it == ImportFlag.UNSURE_ON_STAGE || it == ImportFlag.LOW_CONFIDENCE_CUE }
                when {
                    got == l.members.toSet() -> correct++
                    unsure -> flagged++
                    else -> wrong += "p${l.page} '${l.printed}': expected ${l.members.sorted().joinToString("+")}, got ${got.sorted().joinToString("+")}"
                }
            }
        }
        return CollectiveScore(correct, flagged, wrong)
    }

    private fun resource(name: String): String? = FixtureStore.expected(name).takeIf { it.isFile }?.readText()

    fun labels(f: Fixture): Labels? = resource("${f.key}.labels.json")?.let { json.decodeFromString(Labels.serializer(), it) }
    fun expected(f: Fixture): Summary? = resource("${f.key}.summary.json")?.let { json.decodeFromString(Summary.serializer(), it) }

    /** Prints label accuracy and the summary diff. With [update], writes the new summary into the source tree. */
    fun run(f: Fixture, update: Boolean) {
        val r = Render.import(f)
        labels(f)?.let { l ->
            val s = score(r, l)
            if (l.pages.isNotEmpty()) {
                println("${f.key}: labelled speakers ${s.correct}/${s.total} (${"%.1f".format(s.accuracy * 100)}%)")
                s.mismatches.forEach { println("  $it") }
            }
            if (l.lanes.isNotEmpty()) {
                val (right, bad) = scoreLanes(r, l)
                println("${f.key}: side-by-side blocks $right/${l.lanes.values.sumOf { it.size }} right")
                bad.forEach { println("  $it") }
            }
            if (l.collective.isNotEmpty()) {
                val c = scoreCollective(r, l)
                println("${f.key}: group and list cues ${c.correct} right, ${c.flagged} flagged, ${c.wrong.size} wrong of ${c.total}")
                c.wrong.forEach { println("  $it") }
            }
        }
        val now = json.encodeToString(Summary.serializer(), summarise(r))
        val was = expected(f)?.let { json.encodeToString(Summary.serializer(), it) }
        when {
            was == now -> println("${f.key}: summary matches golden")
            update -> {
                val file = FixtureStore.expected("${f.key}.summary.json")
                file.writeText(now + "\n")
                println("${f.key}: golden written to $file")
            }
            else -> {
                println("${f.key}: summary differs from golden (review, then run with --update):")
                diff(was?.lines() ?: emptyList(), now.lines()).forEach { println("  $it") }
            }
        }
    }

    private fun diff(a: List<String>, b: List<String>): List<String> {
        val removed = a.filter { it !in b }.map { "- $it" }
        val added = b.filter { it !in a }.map { "+ $it" }
        return removed + added
    }
}
