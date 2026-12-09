package tech.dukedigital.linewise.edit

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScriptSessionTest {
    private fun setup(): Pair<LinewiseDatabase, tech.dukedigital.linewise.model.ScriptId> {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val doc = document(true, listOf(cue("NORA", "One."), cue("THEO", "Two."), cue("NORA", "Three.")))
        val result = ScriptImporter(IdGenerator.sequential("i")).import(doc)
        val id = kotlinx.coroutines.runBlocking { ScriptRepository(db, Dispatchers.Unconfined, IdGenerator.sequential("s")).saveImport(result, "x.pdf") }
        return db to id
    }

    @Test fun editsUndoAndRedoSurviveReopening() = runTest {
        val (db, id) = setup()
        val s = ScriptSession.open(id, db, Dispatchers.Unconfined)
        val original = s.state.value.doc
        val theo = original.characters.first { it.character.name == "THEO" }.character
        val firstLine = original.items.first { it.item is Item.Line }.item.id

        s.apply(Editor(IdGenerator.sequential("e")).changeSpeaker(original, listOf(firstLine), Editor.userSpeaker(theo))!!)
        val edited = s.state.value.doc
        assertEquals(EditKind.CHANGE_SPEAKER, s.state.value.undo)

        // Reopen: the change and its undo entry are both still there.
        val s2 = ScriptSession.open(id, db, Dispatchers.Unconfined)
        assertEquals(edited, s2.state.value.doc)
        s2.undo()
        assertEquals(original, s2.state.value.doc)
        assertEquals(EditKind.CHANGE_SPEAKER, s2.state.value.redo)

        // Reopen again: the redo is remembered too.
        val s3 = ScriptSession.open(id, db, Dispatchers.Unconfined)
        assertEquals(original, s3.state.value.doc)
        s3.redo()
        assertEquals(edited, s3.state.value.doc)
        assertEquals(edited, ScriptSession.open(id, db, Dispatchers.Unconfined).state.value.doc)
    }

    @Test fun aNewEditClearsRedo() = runTest {
        val (db, id) = setup()
        val s = ScriptSession.open(id, db, Dispatchers.Unconfined)
        val ed = Editor(IdGenerator.sequential("e"))
        val d = s.state.value.doc
        val line = d.items.first { it.item is Item.Line }.item.id
        s.apply(ed.editText(d, line, "Changed.")!!)
        s.undo()
        s.apply(ed.delete(s.state.value.doc, listOf(line))!!)
        assertNull(s.state.value.redo)
        assertNull(ScriptSession.open(id, db, Dispatchers.Unconfined).state.value.redo)
    }

    @Test fun reimportPayloadStartsWithItsKind() {
        val json = tech.dukedigital.linewise.data.StoreJson.encodeToString(Edit.serializer(), Edit(EditKind.REIMPORT))
        kotlin.test.assertTrue(json.startsWith("{\"kind\":\"REIMPORT\""), json)
    }

    @Test fun undoKeepsOnlyTheNewestReimports() = runTest {
        val (db, id) = setup()
        val s = ScriptSession.open(id, db, Dispatchers.Unconfined)
        val ed = Editor(IdGenerator.sequential("e"))
        val theo = s.state.value.doc.characters.first { it.character.name == "THEO" }.character
        val nora = s.state.value.doc.characters.first { it.character.name == "NORA" }.character
        val line = s.state.value.doc.items.first { it.item is Item.Line }.item.id
        // An ordinary edit, then five "re-imports" (here, speaker changes marked as re-imports).
        s.apply(ed.changeSpeaker(s.state.value.doc, listOf(line), Editor.userSpeaker(theo))!!)
        repeat(5) { n ->
            val who = if (n % 2 == 0) nora else theo
            s.apply(ed.changeSpeaker(s.state.value.doc, listOf(line), Editor.userSpeaker(who))!!.copy(kind = EditKind.REIMPORT))
        }
        // Only the newest three re-imports can be undone, now and after reopening.
        for (session in listOf(s, ScriptSession.open(id, db, Dispatchers.Unconfined))) {
            var undone = 0
            while (session.undo() != null) undone++
            assertEquals(3, undone)
            repeat(3) { session.redo() }
        }
    }
}
