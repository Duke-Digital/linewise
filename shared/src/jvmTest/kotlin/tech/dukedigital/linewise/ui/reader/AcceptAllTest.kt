package tech.dukedigital.linewise.ui.reader

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.StoreJson
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.ReviewQueue
import tech.dukedigital.linewise.importer.ReviewEntry
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

/** "Accept all" on the review screen resolves every entry that has a Keep or accept-as-is answer. */
class AcceptAllTest {
    @Test fun acceptAllKeepsLinesKeptFromBefore() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val result = ScriptImporter(IdGenerator.sequential("i")).import(document(true, listOf(cue("NORA", "One."), cue("THEO", "Two."), cue("NORA", "Three."))))
        val id = ScriptRepository(db, Dispatchers.Unconfined, IdGenerator.sequential("s")).saveImport(result, "x.pdf")
        // As a re-import leaves it: a line the user edited that the new read no longer has.
        val line = tech.dukedigital.linewise.edit.ScriptSession.open(id, db, Dispatchers.Unconfined).state.value.doc.items
            .first { it.item is Item.Line }.item.id
        db.scriptContentQueries.deleteReviewEntries(id.value)
        db.scriptContentQueries.insertReviewEntry(id.value, 0L, StoreJson.encodeToString(ReviewEntry.serializer(), ReviewEntry.KeptFromBefore(line)))

        val controller = ReaderController(CoroutineScope(Dispatchers.Unconfined), db, Dispatchers.Unconfined, id)
        controller.open()
        val before = controller.state.value!!
        assertEquals(1, ReviewQueue.open(before).size)
        controller.acceptAll()
        val after = controller.state.value!!
        assertEquals(0, ReviewQueue.open(after).size)
        // Keep: the line itself stays.
        assertEquals(before.doc.items.size, after.doc.items.size)
    }
}
