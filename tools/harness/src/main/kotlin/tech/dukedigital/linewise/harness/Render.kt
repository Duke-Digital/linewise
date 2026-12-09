package tech.dukedigital.linewise.harness

import tech.dukedigital.linewise.importer.ImportResult
import tech.dukedigital.linewise.importer.ReviewEntry
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.SpeakerRef
import tech.dukedigital.linewise.model.allLines

object Render {
    var suggestedOrder = false

    /**
     * Imports a fixture. With [suggestedOrder] (the --suggested flag), imports a second time with the pages in the order the first
     * import proposed, as accepting "Use suggested order" in the app does.
     */
    fun import(f: Fixture): ImportResult {
        val words = FixtureStore.words(f)
        val first = ScriptImporter(IdGenerator.sequential("i")).import(words)
        if (!suggestedOrder) return first
        val order = first.review.filterIsInstance<ReviewEntry.PageOrderIssue>().firstOrNull()?.report?.takeIf { it.reordered }?.proposed ?: return first
        return ScriptImporter(IdGenerator.sequential("i")).import(words.inOrder(order))
    }

    fun parse(f: Fixture, pages: IntRange?) {
        val t0 = System.currentTimeMillis()
        val r = import(f)
        val ms = System.currentTimeMillis() - t0
        println("${r.title} (${r.format}) — ${r.report.pages} pages, body ${r.report.bodyPages}, ${ms}ms")
        println("cue styles ${r.report.cueStyles}, bold cues ${r.report.boldCues}")
        println("furniture removed: " + r.report.furnitureRemoved.entries.sortedByDescending { it.value }.take(60).joinToString { "${it.key}=${it.value}" })
        println("items: " + r.items.groupingBy { it::class.simpleName }.eachCount() + (if (r.notes.isNotEmpty()) ", notes ${r.notes.size}" else ""))
        val counts = r.items.allLines().flatMap { it.speaker.members }.groupingBy { it }.eachCount()
        println("characters:")
        for (c in r.characters) {
            println("  %-16s %4d lines  %-11s aliases=%s".format(c.name, counts[c.id] ?: 0, c.status, c.aliases))
        }
        println("info blocks:")
        for (b in r.infoBlocks) println("  %-22s %-40s pages %s".format(b.kind, b.title?.take(40) ?: "-", b.sourcePages))
        println("review (${r.review.size}):")
        for (e in r.review) println("  " + describe(r, e))
        if (pages != null) {
            println()
            for (item in r.items) {
                // Spread halves are "12L" and "12R": filtered by their file page.
                val page = item.import.source.firstOrNull()?.page?.trimEnd('L', 'R')?.toIntOrNull() ?: continue
                if (page in pages) println(line(r, item))
            }
        }
    }

    /** Prints, for each paragraph on the pages, whether it reads as a cue and the geometry behind that. */
    fun cues(f: Fixture, pages: IntRange) {
        val doc = FixtureStore.words(f)
        val importer = tech.dukedigital.linewise.importer.ScriptImporter()
        val (paragraphs, conventions) = importer.debugParagraphs(doc)
        for (p in paragraphs.filter { it.page.fileIndex + 1 in pages }) {
            val first = p.lines.first()
            val parsed = tech.dukedigital.linewise.importer.Cues.parse(first.text, first.words)
            val accepted = conventions.cue(p)
            val tag = when { accepted != null -> "CUE " ; parsed != null -> "rej " ; else -> "    " }
            println("p${p.page.id} $tag [${p.lines.size}L h=%.1f y=%.1f] ${first.text.take(40).padEnd(40)}".format(first.height, first.y1) + " ${if (parsed != null) conventions.geometry?.explain(first) ?: "" else ""}")
        }
    }

    fun speakerName(r: ImportResult, ref: SpeakerRef): String =
        ref.members.joinToString("+") { m -> r.characters.first { it.id == m }.name }.ifEmpty { "?" }

    private fun line(r: ImportResult, item: Item): String {
        val page = item.import.source.joinToString(",") { it.page }
        return when (item) {
            is Item.Line -> "[$page] ${if (item.sung == tech.dukedigital.linewise.model.SungState.SUNG) "♪ " else ""}${speakerName(r, item.speaker)}${if (item.speaker.printed != speakerName(r, item.speaker)) " <${item.speaker.printed}>" else ""}: ${item.text}"
            is Item.Direction -> "[$page]     ~ ${item.text}"
            is Item.Heading -> "[$page] ## ${item.level} ${item.title}"
            is Item.Unclassified -> "[$page] ?? ${item.text}"
            is Item.ParallelBlock -> "[$page] || ${item.lanes.size} lanes\n" + item.lanes.joinToString("\n") { lane ->
                "        | ${lane.label}\n" + lane.lines.joinToString("\n") { l ->
                    "        |   row ${lane.rowOf[l.id]} ${speakerName(r, l.speaker)}: ${l.text.replace("\n", " / ")}"
                }
            }
        }
    }

    private fun describe(r: ImportResult, e: ReviewEntry): String = when (e) {
        is ReviewEntry.ProvisionalCharacter -> "provisional character ${r.characters.first { it.id == e.character }.name} (${e.lineCount} lines)"
        is ReviewEntry.LowConfidenceCue -> "low-confidence cue '${e.printed}' -> ${r.characters.first { it.id == e.resolvedTo }.name} at ${page(r, e.item)}"
        is ReviewEntry.UnsureWhoSpeaks -> "unsure who speaks '${e.printed}' at ${page(r, e.item)}"
        is ReviewEntry.UnplacedText -> "unplaced text at ${page(r, e.item)}: " + (r.items.first { it.id == e.item } as Item.Unclassified).text.take(70)
        is ReviewEntry.PageOrderIssue -> "page order: reordered=${e.report.reordered} missing=${e.report.missingNumbers} duplicates=${e.report.duplicateNumbers}\n    proposed: ${e.report.proposed.joinToString(" ")}"
        is ReviewEntry.PagesWithoutText -> "pages without text: ${e.pages}"
        is ReviewEntry.MusicPagesSkipped -> "music pages skipped: ${e.pages}"
        is ReviewEntry.KeptFromBefore -> "kept from before a re-import at ${page(r, e.item)}"
    }

    private fun page(r: ImportResult, id: tech.dukedigital.linewise.model.ItemId) =
        "p" + ((r.items.firstOrNull { it.id == id } ?: r.items.allLines().first { it.id == id }).import.source.firstOrNull()?.page ?: "?")
}
