package tech.dukedigital.linewise.ui.reader

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tech.dukedigital.linewise.data.AnnotationRepository
import tech.dukedigital.linewise.data.RevisionRepository
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.SectionRepository
import tech.dukedigital.linewise.model.SectionId
import tech.dukedigital.linewise.model.Sections
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.Highlight
import tech.dukedigital.linewise.model.HighlightColor
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.Note
import tech.dukedigital.linewise.ui.changes.PendingVersion
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A package update's "Also add their notes" (decided 2026-12-02; merging asked 2026-12-03): the user's own notes and
 * highlights are never replaced; the sender's notes are added only when asked, below the user's where both have one.
 */
class TheirNotesTest {
    @Test fun theirNotesFillOnlyLinesWithoutMine() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val doc = document(true, listOf(
            Row("Scene 1", x = 460f, boldWords = -1),
            cue("NORA", "One line."), cue("THEO", "Two lines."), cue("NORA", "Three lines."),
        ))
        val id = ScriptRepository(db, Dispatchers.Unconfined, IdGenerator.sequential("s"))
            .saveImport(ScriptImporter(IdGenerator.sequential("i")).import(doc), "x.pdf")
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val c = ReaderController(scope, db, Dispatchers.Unconfined, id)
        c.open()
        val d = withTimeout(5_000) { c.state.first { it != null } }!!.doc
        val (a, b, gone) = d.items.map { it.item }.filterIsInstance<Item.Line>().map { it.id }.let { Triple(it[0], it[1], ItemId("not-here")) }
        val notes = AnnotationRepository(db, Dispatchers.Unconfined)
        notes.setNote(id, a, "Mine")
        notes.setHighlights(id, a, listOf(Highlight(a, 0, 3, HighlightColor.YELLOW, "One")))

        fun pending() = PendingVersion(
            id, "x", d, d, RevisionRepository.PACKAGE_DETAIL + "Sam", revision = 4,
            theirNotes = listOf(Note(a, "Theirs on mine"), Note(b, "Theirs"), Note(gone, "On a cut line")),
            theirHighlights = listOf(Highlight(a, 4, 8, HighlightColor.PINK, "line"), Highlight(b, 0, 3, HighlightColor.GREEN, "Two")),
        )

        // Off (the default): nothing of theirs comes in.
        c.acceptVersion(pending(), emptySet(), addTheirNotes = false)
        var now = notes.load(id)
        assertEquals(mapOf(a to "Mine"), now.notes.mapValues { it.value.text })
        assertEquals(setOf(a), now.highlights.filterValues { it.isNotEmpty() }.keys)

        // On: theirs fill line b; on line a, which has the user's note, theirs goes below it, marked; a line not in the
        // script is skipped. Highlights go only where the user has none.
        c.acceptVersion(pending(), emptySet(), addTheirNotes = true, theirLabel = "From Sam:")
        now = notes.load(id)
        assertEquals(mapOf(a to "Mine\n\nFrom Sam: Theirs on mine", b to "Theirs"), now.notes.mapValues { it.value.text })
        // The same package again adds nothing twice.
        c.acceptVersion(pending(), emptySet(), addTheirNotes = true, theirLabel = "From Sam:")
        assertEquals(mapOf(a to "Mine\n\nFrom Sam: Theirs on mine", b to "Theirs"), notes.load(id).notes.mapValues { it.value.text })
        assertEquals(listOf(HighlightColor.YELLOW), now.highlights[a]?.map { it.color })
        assertEquals(listOf(HighlightColor.GREEN), now.highlights[b]?.map { it.color })
        scope.cancel()
    }

    /** A section whose last line is cut ends at the last line left; one with no line left is reported, not moved. */
    @Test fun sectionsLosingAnEndAreFittedToTheLinesLeft() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val doc = document(true, listOf(
            Row("Scene 1", x = 460f, boldWords = -1),
            cue("NORA", "One line."), cue("THEO", "Two lines."), cue("NORA", "Three lines."), cue("THEO", "Four lines."),
        ))
        val id = ScriptRepository(db, Dispatchers.Unconfined, IdGenerator.sequential("s"))
            .saveImport(ScriptImporter(IdGenerator.sequential("i")).import(doc), "x.pdf")
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val c = ReaderController(scope, db, Dispatchers.Unconfined, id)
        c.open()
        val d = withTimeout(5_000) { c.state.first { it != null } }!!.doc
        val l = d.items.map { it.item }.filterIsInstance<Item.Line>().map { it.id }
        val sections = SectionRepository(db, Dispatchers.Unconfined)
        sections.save(id, Sections.between(d, SectionId("a"), "Arrival", l[0], l[2])!!)
        sections.save(id, Sections.between(d, SectionId("b"), "Exit", l[3], l[3])!!)
        val next = d.apply(tech.dukedigital.linewise.edit.Editor(IdGenerator.sequential("e")).delete(d, listOf(l[2], l[3]))!!)
        val v = PendingVersion(id, "x", d, next, "y.pdf")
        // The screen can tell which cuts take a section's end.
        assertEquals(setOf(l[2], l[3]), v.changes.map { it.id }.toSet())

        val r = c.acceptVersion(v, setOf(l[2], l[3]), addTheirNotes = false)
        assertEquals(listOf("Arrival"), r.sectionsFitted)
        assertEquals(listOf("Exit"), r.sectionsEmpty)
        val arrival = sections.sections(id).first().single { it.name == "Arrival" }
        assertEquals(l[0] to l[1], arrival.start to arrival.end)
        scope.cancel()
    }
}
