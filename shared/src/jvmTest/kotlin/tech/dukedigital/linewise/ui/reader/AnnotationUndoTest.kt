package tech.dukedigital.linewise.ui.reader

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tech.dukedigital.linewise.data.AnnotationRepository
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.EditKind
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.HighlightColor
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Notes and highlights are in the undo history (asked 2026-12-03), in order with script edits, and survive a restart. */
class AnnotationUndoTest {
    @Test fun notesAndHighlightsUndoAndRedo() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val io = Dispatchers.Unconfined
        val doc = document(true, listOf(Row("Scene 1", x = 460f, boldWords = -1), cue("NORA", "One line."), cue("THEO", "Two lines."), cue("NORA", "Three lines.")))
        val id = ScriptRepository(db, io, IdGenerator.sequential("s")).saveImport(ScriptImporter(IdGenerator.sequential("i")).import(doc), "x.pdf")
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val c = ReaderController(scope, db, io, id)
        c.open()
        val d = withTimeout(5_000) { c.state.first { it != null } }!!.doc
        val (a, b) = d.items.map { it.item }.filterIsInstance<Item.Line>().map { it.id }
        val store = AnnotationRepository(db, io)
        suspend fun note() = store.load(id).notes[a]?.text
        suspend fun marks() = store.load(id).highlights[b].orEmpty().map { it.quote }

        c.setNote(a, "Breathe first")
        c.setNote(a, "Breathe, then look up")
        c.mark(b, 0..2, HighlightColor.YELLOW)
        assertEquals("Breathe, then look up", note())
        assertEquals(listOf("Two"), marks())

        // Undo goes back through them in order, one at a time.
        c.undo()
        assertEquals(emptyList<String>(), marks())
        c.undo()
        assertEquals("Breathe first", note())
        c.undo()
        assertNull(note())
        c.redo()
        assertEquals("Breathe first", note())

        // Deleting a note is one undo away; the edit log survives a restart.
        c.setNote(a, "")
        assertNull(note())
        val reopened = ScriptSession.open(id, db, io)
        assertEquals(EditKind.SET_NOTE, reopened.undo()?.kind)
        assertEquals("Breathe first", note())
        assertTrue(reopened.state.value.doc.items.size == d.items.size, "the script itself is untouched")
        scope.cancel()
    }
}
