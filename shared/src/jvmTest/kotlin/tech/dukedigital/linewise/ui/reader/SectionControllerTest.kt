package tech.dukedigital.linewise.ui.reader

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.Sections
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Sections from the reader: range select, new from a selection or a heading, move an end, rename, delete and Undo. */
class SectionControllerTest {
    @Test fun sectionsFromTheReader() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val doc = document(true, listOf(
            Row("Scene 1", x = 460f, boldWords = -1),
            cue("NORA", "One."), cue("THEO", "Two."), cue("NORA", "Three."),
            Row("Scene 2", x = 460f, gapBefore = 2, boldWords = -1),
            cue("THEO", "Four."),
        ))
        val id = ScriptRepository(db, Dispatchers.Unconfined, IdGenerator.sequential("s"))
            .saveImport(ScriptImporter(IdGenerator.sequential("i")).import(doc), "x.pdf")
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val c = ReaderController(scope, db, Dispatchers.Unconfined, id)
        c.open()
        val d = withTimeout(5_000) { c.state.first { it != null } }!!.doc
        val ids = d.items.map { it.item.id }
        val lines = d.items.map { it.item }.filterIsInstance<Item.Line>().map { it.id }
        val scenes = d.items.map { it.item }.filterIsInstance<Item.Heading>().map { it.id }
        assertEquals(2, scenes.size, "scene headings: ${d.items.map { it.item }}")

        // Long-press with one item selected selects everything between.
        c.tap(lines[0]); c.longPress(lines[2])
        assertEquals(lines.take(3), c.selection.value.filter { it in lines })
        assertEquals(ids.indexOf(lines[2]) - ids.indexOf(lines[0]) + 1, c.selection.value.size)

        // New section from the selection; the name is offered from the scene.
        val (a, b) = c.selectionBounds()!!
        assertEquals("Scene 1", c.suggestSectionName(a))
        c.createSection("", a, b)
        val first = withTimeout(5_000) { c.sections.first { it.isNotEmpty() } }.single()
        assertEquals("Scene 1", first.name)
        assertEquals(lines[0] to lines[2], first.start to first.end)
        assertTrue(c.selection.value.isEmpty())

        // From a heading: the whole scene; a second "Scene 1" gets a different name.
        val (h0, h1) = c.headingBounds(scenes[0])!!
        assertEquals(scenes[0] to lines[2], h0 to h1)
        assertEquals("Scene 1 (2)", c.suggestSectionName(h0))

        // Move the end into the next scene, rename, delete, Undo.
        c.moveSectionEnd(first, lines[3], start = false)
        val moved = withTimeout(5_000) { c.sections.first { it.single().end == lines[3] } }.single()
        assertEquals(listOf(lines[0], lines[3]), listOf(moved.start, moved.end))
        assertEquals(ids.indexOf(lines[0])..ids.indexOf(lines[3]), Sections.range(d, moved))
        c.renameSection(moved, "Coffee")
        withTimeout(5_000) { c.sections.first { it.single().name == "Coffee" } }
        c.deleteSection(moved.copy(name = "Coffee"))
        val msg = withTimeout(5_000) { c.messages.first { it is ReaderMessage.SectionDeleted } } as ReaderMessage.SectionDeleted
        withTimeout(5_000) { c.sections.first { it.isEmpty() } }
        c.restoreSection(msg.section, msg.position)
        assertEquals("Coffee", withTimeout(5_000) { c.sections.first { it.isNotEmpty() } }.single().name)
        scope.cancel()
    }
}
