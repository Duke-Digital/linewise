package tech.dukedigital.linewise.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.TextImport
import tech.dukedigital.linewise.model.IdGenerator
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

/** A Fountain file's notes are saved as the user's notes on their lines. */
class ImportedNotesTest {
    @Test fun fountainNotesAreSavedWithTheScript() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val text = "INT. KITCHEN - DAY\n= She waits.\n\nANNA\nHello. [[Softer.]]\n\nBEN\nHi.\n"
        val result = ScriptImporter(IdGenerator.sequential("i")).import(TextImport.layout(text.encodeToByteArray(), "x.fountain").words())
        val id = ScriptRepository(db, Dispatchers.Unconfined, IdGenerator.sequential("s")).saveImport(result, "x.fountain")
        val saved = db.annotationQueries.selectNotes(id.value).executeAsList().associate { it.item_id to it.text }
        assertEquals(result.notes.map { (k, v) -> k.value to v }.toMap(), saved)
        assertEquals(setOf("She waits.", "Softer."), saved.values.toSet())
    }
}
