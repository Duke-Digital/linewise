package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.edit.PlacedCharacter
import tech.dukedigital.linewise.edit.ScriptDocument
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReimportTest {
    private val rows = listOf(
        Row("ACT I", boldWords = -1),
        dir("(A rehearsal room. NORA sorts scripts.)", gap = 2),
        cue("NORA", "You’re late."),
        cue("THEO", "The bus was late."),
        cue("NORA", "Ten minutes to places."),
        cue("THEO", "I know it. I just don’t know it yet."),
        cue("NORA", "Then go."),
    )

    /** The script as stored after its first import. */
    private fun first(r: List<Row> = rows): ScriptDocument {
        val res = ScriptImporter(IdGenerator.sequential("old")).import(document(true, r))
        return ScriptDocument(res.items.mapIndexed { i, it -> Placed(i.toDouble(), it) }, res.characters.mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) })
    }

    /** The file imported again, by a parser that hands out different IDs. */
    private fun again(r: List<Row> = rows) = ScriptImporter(IdGenerator.sequential("new")).import(document(true, r))

    private fun ScriptDocument.lines() = items.map { it.item }.filterIsInstance<Item.Line>()
    private fun ScriptDocument.line(text: String) = lines().first { it.text == text }
    private fun ScriptDocument.who(name: String) = characters.first { it.character.name == name }.character
    private val editor = Editor(IdGenerator.sequential("edit"))

    @Test fun unchangedFileChangesNothing() {
        val old = first()
        val plan = Reimport.plan(old, again())
        assertEquals(old.items.map { it.item }, old.apply(plan.edit).items.map { it.item })
        assertEquals(old.characters.map { it.character }, old.apply(plan.edit).characters.map { it.character })
        assertEquals(0, plan.stats.keptEdits)
    }

    @Test fun editsAndChoicesCarryOver() {
        var d = first()
        val late = d.line("You’re late.").id
        d = d.apply(editor.editText(d, late, "You’re late again.")!!)
        d = d.apply(editor.changeSpeaker(d, listOf(d.line("Then go.").id), Editor.userSpeaker(d.who("THEO")))!!)
        d = d.apply(editor.setSkipped(d, listOf(d.line("The bus was late.").id), true)!!)
        d = d.apply(editor.setMine(d, d.who("NORA").id, true)!!)
        d = d.apply(editor.setColor(d, d.who("THEO").id, 0xFF146C2E)!!)

        val after = d.apply(Reimport.plan(d, again()).edit)
        assertEquals(late, after.line("You’re late again.").id, "edited text kept, same ID")
        assertEquals(setOf(after.who("THEO").id), after.line("Then go.").speaker.members, "speaker change kept")
        assertTrue(after.line("The bus was late.").skipped, "skipped carried over")
        assertTrue(after.who("NORA").isMine)
        assertEquals(0xFF146C2E, after.who("THEO").color)
    }

    @Test fun renamedCharactersStillMatch() {
        var d = first()
        val theo = d.who("THEO")
        d = d.apply(editor.renameCharacter(d, theo.id, "THEODORE")!!)
        val after = d.apply(Reimport.plan(d, again()).edit)
        assertEquals(listOf("NORA", "THEODORE"), after.characters.map { it.character.name })
        assertEquals(setOf(theo.id), after.line("The bus was late.").speaker.members)
    }

    @Test fun addedLinesAreKeptInPlaceAndListedForReview() {
        var d = first()
        val bus = d.line("The bus was late.").id
        d = d.apply(editor.insert(d, bus, "(Checks watch.)", null)!!)
        val plan = Reimport.plan(d, again())
        val after = d.apply(plan.edit)
        val texts = after.items.map { Editor.textOf(it.item) }
        assertEquals(texts.indexOf("The bus was late.") + 1, texts.indexOf("(Checks watch.)"))
        assertEquals(1, plan.stats.keptUnmatched)
        assertTrue(plan.review.any { it is ReviewEntry.KeptFromBefore })
    }

    @Test fun newAndChangedLinesInTheFileComeThrough() {
        val d = first()
        val changed = rows.toMutableList().apply {
            add(5, cue("NORA", "Five minutes."))
            set(3, cue("THEO", "The bus was very late."))
        }
        val after = d.apply(Reimport.plan(d, again(changed)).edit)
        assertTrue(after.lines().any { it.text == "Five minutes." })
        // A reworded line still lines up with the old one, so it keeps its ID.
        assertEquals(d.line("The bus was late.").id, after.line("The bus was very late.").id)
        assertTrue(after.lines().none { it.text == "The bus was late." })
    }

    @Test fun undoRestoresTheOldScript() {
        val d = first()
        val plan = Reimport.plan(d, again(rows + cue("THEO", "Going.")))
        assertEquals(d, d.apply(plan.edit).apply(plan.edit.inverse()))
    }

    @Test fun alignmentHandlesRepeatsAndGaps() {
        val old = listOf("a", "yes", "b", "yes", "c")
        val new = listOf("a", "yes", "x", "b", "yes", "c")
        assertEquals(listOf(0 to 0, 1 to 1, 2 to 3, 3 to 4, 4 to 5), Reimport.align(old, new))
    }

    /** Scripts imported before the fix kept only the first page of a joined speech as the original. */
    @Test fun editedLineWithTruncatedOriginalStillMatches() {
        val long = "I know it. I just don’t know it yet, and the bus was late, and the coffee was cold, and nobody called."
        val r = rows.toMutableList().apply { set(5, cue("THEO", long)) }
        var d = first(r)
        val line = d.line(long)
        // As stored by the old importer: the original holds only the first part.
        val truncated = line.copy(original = line.original!!.copy(text = long.take(60)))
        d = d.copy(items = d.items.map { if (it.item.id == line.id) it.copy(item = truncated) else it })
        d = d.apply(editor.editText(d, line.id, "$long Honestly.")!!)
        val plan = Reimport.plan(d, again(r))
        val after = d.apply(plan.edit)
        assertEquals(line.id, after.line("$long Honestly.").id)
        assertEquals(0, plan.stats.keptUnmatched, "matched, so not duplicated as kept-from-before")
        assertEquals(1, after.lines().count { it.text.startsWith("I know it.") })
    }

    @Test fun aGroupTheUserMadeStaysAGroup() {
        val birdRows = listOf(
            Row("ACT I", boldWords = -1),
            cue("NORA", "Here they come."), cue("THEO", "Who?"), cue("BIRDS", "WE FLEW SOUTH"),
            cue("NORA", "The birds."), cue("THEO", "Oh."), cue("BIRDS", "FOR THE WINTER"),
        )
        val old = first(birdRows)
        val birds = old.characters.first { it.character.name == "BIRDS" }.character.id
        val members = old.characters.filter { it.character.name in setOf("NORA", "THEO") }.map { it.character.id }.toSet()
        val grouped = old.apply(Editor(IdGenerator.sequential("g")).characterToGroup(old, birds, members)!!)
        val plan = Reimport.plan(grouped, again(birdRows))
        val after = grouped.apply(plan.edit)
        // No BIRDS character comes back; the group's lines are spoken by its members.
        assertTrue(after.characters.none { it.character.name == "BIRDS" })
        val sung = after.lines().filter { it.speaker.printed == "BIRDS" }
        assertEquals(2, sung.size)
        assertTrue(sung.all { it.speaker.members == members })
        assertEquals(1, after.groups.size)
    }

    /** A cast list that defines a group ("THE BIRDS:" over its members), then a scene where the group sings. */
    private val castPage = listOf(
        Row("CHARACTERS", boldWords = -1),
        Row("NORA", gapBefore = 2, boldWords = -1), Row("THEO", boldWords = -1),
        Row("THE BIRDS:", boldWords = -1), Row("ROBIN", x = 240f, boldWords = -1), Row("WREN", x = 240f, boldWords = -1),
    )
    private val scene = listOf(
        Row("ACT I", boldWords = -1),
        cue("NORA", "Here they come."), cue("THEO", "Who?"), cue("BIRDS", "WE FLEW SOUTH"),
        cue("ROBIN", "Cold up there."), cue("WREN", "Very."), cue("NORA", "The birds."), cue("BIRDS", "FOR THE WINTER"),
    )
    private fun withCast(ids: String) = ScriptImporter(IdGenerator.sequential(ids)).import(document(true, castPage, scene))

    @Test fun aCastListGroupImportsAsAGroup() {
        val r = withCast("a")
        val g = r.groups.single()
        assertEquals("BIRDS", g.name)
        assertEquals(setOf("ROBIN", "WREN"), r.characters.filter { it.id in g.members }.map { it.name }.toSet())
        assertTrue(r.characters.none { it.name == "BIRDS" })
        val sung = r.items.filterIsInstance<Item.Line>().filter { it.speaker.printed == "BIRDS" }
        assertEquals(2, sung.size)
        assertTrue(sung.all { it.speaker.members == g.members && it.speaker.resolution == tech.dukedigital.linewise.model.SpeakerRef.Resolution.NamedGroup(g.id) })
    }

    @Test fun reimportKeepsOrAddsTheCastListGroup() {
        val res = withCast("old")
        fun doc(withGroups: Boolean) = ScriptDocument(
            res.items.mapIndexed { i, it -> Placed(i.toDouble(), it) }, res.characters.mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) },
            if (withGroups) res.groups.mapIndexed { i, g -> tech.dukedigital.linewise.edit.PlacedGroup(i.toLong(), g) } else emptyList(),
        )
        // Imported with the group already: it stays the same group, and its lines keep its ID and members.
        val had = doc(true)
        val kept = had.apply(Reimport.plan(had, withCast("new")).edit)
        assertEquals(had.groups, kept.groups)
        val g = kept.groups.single().group
        assertTrue(kept.lines().filter { it.speaker.printed == "BIRDS" }.all { it.speaker.resolution == tech.dukedigital.linewise.model.SpeakerRef.Resolution.NamedGroup(g.id) && it.speaker.members == g.members })
        // Imported before groups were read from cast lists: the group joins the script, with the old cast's IDs.
        val older = doc(false)
        val added = older.apply(Reimport.plan(older, withCast("new")).edit)
        val ng = added.groups.single().group
        assertEquals(setOf("ROBIN", "WREN"), added.characters.filter { it.character.id in ng.members }.map { it.character.name }.toSet())
        assertTrue(ng.members.all { m -> older.characters.any { it.character.id == m } })
    }

    /** [rows] imported, with a two-lane block (NORA | THEO) added after them, as the importer would build it. */
    private fun withBlock(ids: String): ImportResult {
        val r = ScriptImporter(IdGenerator.sequential(ids)).import(document(true, rows))
        val nora = r.characters.first { it.name == "NORA" }; val theo = r.characters.first { it.name == "THEO" }
        fun sing(n: Int, who: tech.dukedigital.linewise.model.Character, text: String) = Item.Line(
            ItemId("$ids-l$n"), tech.dukedigital.linewise.model.SpeakerRef.single(who.name, who.id), text,
            original = Item.Original(text, who.name),
        )
        val lanes = listOf(
            tech.dukedigital.linewise.model.Lane("NORA", listOf(sing(1, nora, "WE OPEN TONIGHT"), sing(2, nora, "AND WE ARE READY")), mapOf(ItemId("$ids-l1") to 1, ItemId("$ids-l2") to 2)),
            tech.dukedigital.linewise.model.Lane("THEO", listOf(sing(3, theo, "WE ARE NOT")), mapOf(ItemId("$ids-l3") to 1)),
        )
        return r.copy(items = r.items + Item.ParallelBlock(ItemId("$ids-block"), lanes))
    }
    private fun stored(r: ImportResult) = ScriptDocument(r.items.mapIndexed { i, it -> Placed(i.toDouble(), it) }, r.characters.mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) })
    private fun ScriptDocument.block() = items.map { it.item }.filterIsInstance<Item.ParallelBlock>().single()

    @Test fun aBlocksLinesKeepTheirIdsAndSkipsOnReimport() {
        val first = stored(withBlock("old"))
        val old = first.apply(editor.setSkipped(first, listOf(ItemId("old-l2")), true)!!)
        val after = old.apply(Reimport.plan(old, withBlock("new")).edit)
        assertEquals(old.items.map { it.item }, after.items.map { it.item })
        val lanes = after.block().lanes
        assertEquals(listOf("old-l1", "old-l2"), lanes[0].lines.map { it.id.value })
        assertTrue(lanes[0].lines[1].skipped)
        assertEquals(setOf("old-l1", "old-l2"), lanes[0].rowOf.keys.map { it.value }.toSet())
    }

    @Test fun anEditInsideABlockSurvivesReimport() {
        val first = stored(withBlock("old"))
        val old = first.apply(editor.editText(first, ItemId("old-l3"), "WE ARE NEVER READY")!!)
        val after = old.apply(Reimport.plan(old, withBlock("new")).edit)
        assertEquals("WE ARE NEVER READY", after.block().lanes[1].lines.single().text)
        assertEquals(1, after.items.count { it.item is Item.ParallelBlock })
    }

    @Test fun aShortLineRewordedInPlaceStillMatches() {
        // "good morning bob" / "good morning robert" share half their words: below the usual bar, but alone between
        // the same neighbours (found importing a new version on the tablet, 2026-12-02).
        val old = listOf("scene 1", "good morning bob", "morning have you seen my hat")
        val new = listOf("scene 1", "good morning robert", "morning have you seen my hat")
        assertEquals(listOf(0 to 0, 1 to 1, 2 to 2), Reimport.align(old, new))
        // A different line in the same place is not taken for the old one.
        val other = listOf("scene 1", "where is the cat", "morning have you seen my hat")
        assertEquals(listOf(0 to 0, 2 to 2), Reimport.align(old, other))
    }
}
