package tech.dukedigital.linewise.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.Edit
import tech.dukedigital.linewise.edit.EditKind
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.share.PackageRead
import tech.dukedigital.linewise.share.ScriptPackage
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class RevisionTest {
    private val io = Dispatchers.Unconfined

    private fun db(): LinewiseDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        return createDatabase(driver)
    }

    private fun texts(doc: tech.dukedigital.linewise.edit.ScriptDocument) = doc.items.map { (it.item as? Item.Line)?.text }

    @Test fun importsRecordAndRollbackRestores() = runTest {
        val db = db()
        val result = ScriptImporter(IdGenerator.sequential("i")).import(document(true, listOf(
            Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
            cue("NORA", "You’re late."), cue("THEO", "The bus was late."), cue("NORA", "Ten minutes to places."),
        )))
        val id = ScriptRepository(db, io, IdGenerator.sequential("s")).saveImport(result, "sample.pdf")
        val revisions = RevisionRepository(db, io)
        assertEquals(listOf(0 to RevisionSource.IMPORT), revisions.revisions(id).first().map { it.number to it.source })
        assertEquals("sample.pdf", revisions.revisions(id).first().single().detail)

        // An edit, then a re-import-like change recorded as revision 1.
        val session = ScriptSession.open(id, db, io)
        val original = session.state.value.doc
        val line = original.items.map { it.item }.filterIsInstance<Item.Line>().first()
        session.apply(Editor().editText(original, line.id, "You’re very late.")!!)
        revisions.record(id, session.state.value.doc, RevisionSource.REIMPORT, before = original)
        assertEquals(listOf(1, 0), revisions.revisions(id).first().map { it.number })

        // Rolling back to 0, as the reader does: one edit over the whole script, recorded as revision 2.
        val now = session.state.value.doc
        val target = revisions.snapshot(id, 0)!!
        session.apply(Edit(EditKind.ROLLBACK, now.items, target.items, now.characters, target.characters, groupsBefore = now.groups, groupsAfter = target.groups))
        revisions.record(id, session.state.value.doc, RevisionSource.ROLLBACK, "0", before = now)
        assertEquals(texts(original), texts(ScriptSession.readDocument(id, db)))
        assertEquals(listOf(2 to RevisionSource.ROLLBACK, 1 to RevisionSource.REIMPORT, 0 to RevisionSource.IMPORT),
            revisions.revisions(id).first().map { it.number to it.source })
        assertEquals(2, db.scriptQueries.selectById(id.value).executeAsOne().revision_number.toInt())
        // And the rollback is undoable.
        session.undo()
        assertEquals("You’re very late.", ScriptSession.readDocument(id, db).items.map { it.item }.filterIsInstance<Item.Line>().first().text)
    }

    @Test fun scriptsWithoutHistoryGetABaselineFirst() = runTest {
        val db = db()
        val result = ScriptImporter(IdGenerator.sequential("i")).import(document(true, listOf(cue("NORA", "One."), cue("THEO", "Two."))))
        val id = ScriptRepository(db, io, IdGenerator.sequential("s")).saveImport(result, "a.pdf")
        // As if imported before history was kept.
        db.revisionQueries.deleteRevisions(id.value)
        val doc = ScriptSession.readDocument(id, db)
        val revisions = RevisionRepository(db, io)
        revisions.record(id, doc, RevisionSource.REIMPORT, before = doc)
        assertEquals(listOf(1 to RevisionSource.REIMPORT, 0 to RevisionSource.BASELINE), revisions.revisions(id).first().map { it.number to it.source })
    }

    @Test fun aReceivedScriptKeepsTheSendersRevision() = runTest {
        val db = db()
        val result = ScriptImporter(IdGenerator.sequential("i")).import(document(true, listOf(cue("NORA", "One."), cue("THEO", "Two."))))
        val id = ScriptRepository(db, io, IdGenerator.sequential("s")).saveImport(result, "a.pdf")
        val read = assertIs<PackageRead.Ok>(ScriptPackage.read(PackageRepository(db, io).export(id, emptySet(), from = "Jon").bytes))
        val copy = PackageRepository(db, io, IdGenerator.sequential("c")).addAsNew(read.manifest.copy(revision = 3), read.content)
        val entries = RevisionRepository(db, io).revisions(copy).first()
        assertEquals(listOf(3 to RevisionSource.PACKAGE), entries.map { it.number to it.source })
        assertEquals("Jon", entries.single().detail)
        assertEquals(texts(ScriptSession.readDocument(id, db)), texts(RevisionRepository(db, io).snapshot(copy, 3)!!))
    }

    @Test fun aRollbackPastAnUpdateMovesTheBaseBack() {
        fun r(n: Int, src: RevisionSource, d: String = "") = Triple(n, src.name, d)
        val pkg = RevisionRepository.PACKAGE_DETAIL
        // Received, accepted an update, rolled back to the original: the original is the base again.
        assertEquals(0, RevisionRepository.baseNumber(listOf(r(2, RevisionSource.ROLLBACK, "0"), r(1, RevisionSource.UPDATE, pkg + "J"), r(0, RevisionSource.PACKAGE, "J"))))
        // A later update after that rollback is the base.
        assertEquals(3, RevisionRepository.baseNumber(listOf(r(3, RevisionSource.UPDATE, pkg + "J"), r(2, RevisionSource.ROLLBACK, "0"), r(1, RevisionSource.UPDATE, pkg + "J"), r(0, RevisionSource.PACKAGE, "J"))))
        // Rolling back to a rollback follows it further back.
        assertEquals(0, RevisionRepository.baseNumber(listOf(r(4, RevisionSource.ROLLBACK, "2"), r(3, RevisionSource.UPDATE, pkg + "J"), r(2, RevisionSource.ROLLBACK, "0"), r(1, RevisionSource.UPDATE, pkg + "J"), r(0, RevisionSource.PACKAGE, "J"))))
        // A rollback over local edits only leaves the base alone; a new-version update from a PDF is not received.
        assertEquals(0, RevisionRepository.baseNumber(listOf(r(3, RevisionSource.ROLLBACK, "1"), r(2, RevisionSource.UPDATE, "script.pdf"), r(1, RevisionSource.REIMPORT), r(0, RevisionSource.PACKAGE, "J"))))
        // Rolled back past the first receive (to a baseline): nothing received is in effect.
        assertEquals(null, RevisionRepository.baseNumber(listOf(r(2, RevisionSource.ROLLBACK, "0"), r(1, RevisionSource.PACKAGE, "J"), r(0, RevisionSource.BASELINE))))
    }
}
