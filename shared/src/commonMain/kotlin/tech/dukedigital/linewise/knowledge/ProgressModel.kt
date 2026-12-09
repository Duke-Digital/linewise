package tech.dukedigital.linewise.knowledge

import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Section
import tech.dukedigital.linewise.rehearsal.Cue
import tech.dukedigital.linewise.rehearsal.RehearsalPlan
import tech.dukedigital.linewise.rehearsal.RehearsalScope

/** A part of the script with a knowledge bar: the whole script, a section or a heading's stretch. */
data class ProgressPart(val scope: RehearsalScope, val label: String, val indent: Int, val lines: List<ItemId>)

/** The user's lines, and the parts of the script, for the progress screen and the scope sheet's bars. */
class ProgressModel(private val doc: ScriptDocument, sections: List<Section>, wholeLabel: String) {
    private val mine = doc.characters.filter { it.character.isMine }.map { it.character.id }.toSet()
    private fun linesIn(sc: RehearsalScope) =
        RehearsalPlan.cues(doc, sc, mine).filter { it.kind == Cue.Kind.LINE && it.mine }

    /** The user's lines in script order, with their text. */
    val lines: List<Cue> = linesIn(RehearsalScope.WholeScript)
    private val headings = doc.items.map { it.item }.filterIsInstance<Item.Heading>()

    val whole = ProgressPart(RehearsalScope.WholeScript, wholeLabel, 0, lines.map { it.item })
    val sections: List<ProgressPart> = sections.map { ProgressPart(RehearsalScope.InSection(it), it.name, 0, linesIn(RehearsalScope.InSection(it)).map { c -> c.item }) }
    val headingParts: List<ProgressPart> = headings.map { h ->
        val indent = when (h.level) { HeadingLevel.ACT -> 0; HeadingLevel.SCENE -> 1; HeadingLevel.SONG -> 2 }
        ProgressPart(RehearsalScope.FromHeading(h.id), (if (h.level == HeadingLevel.SONG) "♪ " else "") + h.title, indent,
            linesIn(RehearsalScope.FromHeading(h.id)).map { it.item })
    }

    /**
     * What a suggestion picks from. Each of the user's lines has one home: the smallest of the user's sections,
     * scenes and acts that holds it (a section wins a tie), else the whole script. Each part counts only the lines
     * at home in it, so a scene with one of the user's sections inside it is offered only for its other lines, and
     * a line is never counted twice. Songs sit inside scenes and are not offered on their own. In script order;
     * each part keeps its full scope, so rehearsing a scene still runs all of it.
     */
    val practiceParts: List<ProgressPart> = run {
        val candidates = this.sections + headings.zip(headingParts).filter { it.first.level != HeadingLevel.SONG }.map { it.second } + whole
        val sets = candidates.map { it.lines.toSet() }
        // minBy keeps the first of equals: sections come first in the list.
        val home = whole.lines.associateWith { line -> candidates.indices.filter { line in sets[it] }.minBy { candidates[it].lines.size } }
        val order = whole.lines.withIndex().associate { it.value to it.index }
        candidates.mapIndexedNotNull { k, p ->
            p.lines.filter { home[it] == k }.takeIf { it.isNotEmpty() }?.let { p.copy(lines = it, indent = 0) }
        }.sortedBy { order.getValue(it.lines.first()) }
    }
}
