package tech.dukedigital.linewise.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.dir
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.knowledge.LineOutcome
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.Reminder
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.model.ShowDateKind
import tech.dukedigital.linewise.rehearsal.RehearsalScope
import tech.dukedigital.linewise.share.ZipArchiveReader
import tech.dukedigital.linewise.share.ZipArchiveWriter
import tech.dukedigital.linewise.speech.MicChoice
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupTest {
    private val io = Dispatchers.Unconfined

    /** One phone: its database and its files. */
    private class Phone {
        val driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
            .also { LinewiseDatabase.Schema.create(it) }
        val db = createDatabase(driver)
        val dir: File = Files.createTempDirectory("phone").toFile()
        val forgotten = mutableListOf<Pair<ScriptId, ScriptId?>>()
        val files = object : BackupFiles {
            override fun scratch(name: String) = File(dir, "cache/$name").apply { parentFile.mkdirs(); delete() }.path
            override fun delete(path: String) { File(path).delete() }
            override fun open(path: String): SqlDriver = openFile(path)
            override fun source(script: ScriptId) = sourceTarget(script).takeIf { File(it).isFile }
            override fun sourceTarget(script: ScriptId) = File(dir, "sources/${script.value}.pdf").apply { parentFile.mkdirs() }.path
            override fun textOriginal(script: ScriptId) = listOf("txt", "fountain").map { it to File(dir, "sources/${script.value}.$it") }
                .firstOrNull { it.second.isFile }?.let { (ext, f) -> ext to f.path }
            override fun textOriginalTarget(script: ScriptId, extension: String) = File(dir, "sources/${script.value}.$extension").apply { parentFile.mkdirs() }.path
            override fun cover(script: ScriptId, stamp: Long) = coverTarget(script, stamp).takeIf { File(it).isFile }
            override fun coverTarget(script: ScriptId, stamp: Long) = File(dir, "covers/${script.value}-$stamp.jpg").apply { parentFile.mkdirs() }.path
            override fun forget(script: ScriptId, keepSourceFor: ScriptId?) {
                forgotten += script to keepSourceFor
                File(dir, "covers").listFiles { f -> f.name.startsWith("${script.value}-") }?.forEach { it.delete() }
                val pdf = File(sourceTarget(script))
                if (keepSourceFor != null && keepSourceFor != script) pdf.renameTo(File(sourceTarget(keepSourceFor)))
                else if (keepSourceFor == null) pdf.delete()
            }
        }
        val backup = BackupRepository(db, driver, Dispatchers.Unconfined, files, appVersion = "0.8.0")
    }

    private fun writeBackup(phone: Phone, scripts: List<ScriptId>, withFiles: Boolean, withSettings: Boolean): ByteArray = kotlinx.coroutines.runBlocking {
        val out = ByteArrayOutputStream()
        phone.backup.write(ZipArchiveWriter(out), scripts, withFiles, withSettings)
        out.toByteArray()
    }

    private fun reader(bytes: ByteArray) = ZipArchiveReader(ByteArrayInputStream(bytes))

    private suspend fun sample(phone: Phone, prefix: String = "s"): ScriptId {
        val db = phone.db
        val doc = document(true, listOf(
            Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
            dir("(A rehearsal room.)", gap = 2),
            cue("NORA", "You’re late."),
            cue("THEO", "The bus was late. I was on time."),
            cue("NORA", "Ten minutes to places, Jekyll."),
        ))
        val result = ScriptImporter(IdGenerator.sequential("i")).import(doc)
        val id = ScriptRepository(db, io, IdGenerator.sequential(prefix)).saveImport(result, "sample.pdf")
        val session = ScriptSession.open(id, db, io)
        val nora = session.state.value.doc.characters.first { it.character.name == "NORA" }.character
        session.apply(Editor().setMine(session.state.value.doc, nora.id, true)!!)
        val line = session.state.value.doc.items.map { it.item }.filterIsInstance<Item.Line>().first()
        AnnotationRepository(db, io).setNote(id, line.id, "Breathless.")
        ShowDateRepository(db, io).set(id, ShowDateKind.OFF_BOOK, 20_500)
        ReminderRepository(db, io).save(Reminder("rem-$prefix", id, days = 0b11111, minute = 18 * 60))
        KnowledgeRepository(db, io).record(id, line.id, LineOutcome.entries.last())
        val settings = SettingsRepository(db, io)
        settings.setLastScope(id, RehearsalScope.WholeScript)
        return id
    }

    /** Every row of every table, as text, for comparing two databases. */
    private fun dump(phone: Phone): Map<String, List<String>> = Tables.list(phone.driver).associate { t ->
        t.name to Tables.rows(phone.driver, t.name, t.columns, null, null).map { r ->
            r.joinToString("|") { v -> if (v is ByteArray) v.contentHashCode().toString() else v.toString() }
        }.sorted()
    }

    @Test fun aBackupRestoresEverythingOnANewPhone() = runTest {
        val old = Phone()
        val id = sample(old)
        val settings = SettingsRepository(old.db, io)
        settings.setTheme(tech.dukedigital.linewise.settings.ThemeSettings(amoledBlack = true))
        settings.setMicChoice("buds", MicChoice.entries.first())
        old.driver.execute(null, "UPDATE script SET cover_stamp = 77 WHERE id = ?", 1) { bindString(0, id.value) }
        File(old.files.sourceTarget(id)).writeBytes(byteArrayOf(1, 2, 3))
        File(old.files.coverTarget(id, 77)).writeBytes(byteArrayOf(9))
        val bytes = writeBackup(old, listOf(id), withFiles = true, withSettings = true)

        val new = Phone()
        val preview = assertIs<BackupPreview.Ok>(new.backup.preview(reader(bytes)))
        assertEquals(listOf(true), preview.manifest.scripts.map { it.source })
        assertEquals(77L, preview.manifest.scripts.single().cover)
        assertTrue(preview.manifest.settings)
        assertTrue(preview.onPhone.isEmpty())
        val result = new.backup.restore(reader(bytes), setOf(id.value), withSettings = true)
        assertEquals(listOf(id), result.restored)
        assertTrue(result.replaced.isEmpty())

        // Every table the same, except the microphone chosen for this phone's earbuds.
        val a = dump(old).toMutableMap()
        a["setting"] = a.getValue("setting").filterNot { it.startsWith("mic.") }
        assertEquals(a, dump(new))
        assertContentEquals(byteArrayOf(1, 2, 3), File(new.files.sourceTarget(id)).readBytes())
        assertContentEquals(byteArrayOf(9), File(new.files.coverTarget(id, 77)).readBytes())
        // The library's queries see it without a restart.
        assertEquals(listOf(id), ScriptRepository(new.db, io).library.first().map { it.script.id })
    }

    /** A text script's original travels with its drawn PDF, so the new phone can re-import it. */
    @Test fun aTextScriptsOriginalComesBackToo() = runTest {
        val old = Phone()
        val id = sample(old)
        File(old.files.sourceTarget(id)).writeBytes(byteArrayOf(1, 2, 3))
        File(old.files.textOriginalTarget(id, "fountain")).writeText("ANNA\nHello.\n")
        val bytes = writeBackup(old, listOf(id), withFiles = true, withSettings = false)

        val new = Phone()
        new.backup.restore(reader(bytes), setOf(id.value), withSettings = false)
        assertContentEquals(byteArrayOf(1, 2, 3), File(new.files.sourceTarget(id)).readBytes())
        assertEquals("fountain" to "ANNA\nHello.\n", new.files.textOriginal(id)!!.let { (ext, path) -> ext to File(path).readText() })
    }

    @Test fun restoringOverTheSameScriptReplacesIt() = runTest {
        val phone = Phone()
        val id = sample(phone)
        File(phone.files.sourceTarget(id)).writeBytes(byteArrayOf(5))
        val before = dump(phone)
        // Without files: the phone keeps its PDF for the restored copy.
        val bytes = writeBackup(phone, listOf(id), withFiles = false, withSettings = false)
        AnnotationRepository(phone.db, io).setNote(id, AnnotationRepository(phone.db, io).load(id).notes.keys.first(), "Changed since.")
        val preview = assertIs<BackupPreview.Ok>(phone.backup.preview(reader(bytes)))
        assertEquals(id, preview.onPhone.getValue(id.value).script)
        assertTrue(!preview.manifest.settings)
        val result = phone.backup.restore(reader(bytes), setOf(id.value), withSettings = false)
        assertEquals(listOf(id), result.replaced)
        assertEquals(listOf<Pair<ScriptId, ScriptId?>>(id to id), phone.forgotten)
        assertEquals(before, dump(phone))
        assertContentEquals(byteArrayOf(5), File(phone.files.sourceTarget(id)).readBytes())
    }

    @Test fun onlyTheChosenScriptsAndTheirSettingsComeBack() = runTest {
        val old = Phone()
        val a = sample(old, "a")
        val b = sample(old, "b")
        val bytes = writeBackup(old, listOf(a, b), withFiles = false, withSettings = false)
        val new = Phone()
        new.backup.restore(reader(bytes), setOf(b.value), withSettings = false)
        assertEquals(listOf(b), ScriptRepository(new.db, io).library.first().map { it.script.id })
        val keys = Tables.rows(new.driver, "setting", Tables.list(new.driver).first { it.name == "setting" }.columns, null, null).map { it[0] as String }
        assertEquals(listOf("rehearsal.scope.${b.value}"), keys)
        assertEquals(listOf("rem-b"), ReminderRepository(new.db, io).all.first().map { it.id })
    }

    @Test fun aScriptFromTheSamePackageIsReplacedAndKeepsItsPdf() = runTest {
        val old = Phone()
        val id = sample(old, "old")
        val pkg = old.db.scriptQueries.selectById(id.value).executeAsOne().package_script_id
        val bytes = writeBackup(old, listOf(id), withFiles = false, withSettings = false)
        // The new phone already has the script from a castmate's package: same package, its own ID.
        val new = Phone()
        val mine = sample(new, "new")
        new.driver.execute(null, "UPDATE script SET package_script_id = ? WHERE id = ?", 2) { bindString(0, pkg); bindString(1, mine.value) }
        File(new.files.sourceTarget(mine)).writeBytes(byteArrayOf(7))
        val preview = assertIs<BackupPreview.Ok>(new.backup.preview(reader(bytes)))
        assertEquals(mine, preview.onPhone.getValue(id.value).script)
        new.backup.restore(reader(bytes), setOf(id.value), withSettings = false)
        assertEquals(listOf(id), ScriptRepository(new.db, io).library.first().map { it.script.id })
        assertContentEquals(byteArrayOf(7), File(new.files.sourceTarget(id)).readBytes())
        assertNull(new.files.source(mine))
    }

    @Test fun otherFilesAreNotBackups() = runTest {
        val phone = Phone()
        val id = sample(phone)
        val pkg = PackageRepository(phone.db, io).export(id, emptySet(), null)
        assertIs<BackupPreview.Failed>(phone.backup.preview(reader(pkg.bytes))).let { assertEquals(BackupProblem.NOT_A_BACKUP, it.problem) }
        assertIs<BackupPreview.Failed>(phone.backup.preview(reader(byteArrayOf(1, 2, 3)))).let { assertEquals(BackupProblem.NOT_A_BACKUP, it.problem) }
        val newer = ByteArrayOutputStream().also { o ->
            ZipArchiveWriter(o).apply { put(Backup.MANIFEST, """{"format":99}""".encodeToByteArray()); close() }
        }.toByteArray()
        assertIs<BackupPreview.Failed>(phone.backup.preview(reader(newer))).let { assertEquals(BackupProblem.TOO_NEW, it.problem) }
        // A manifest without its database changes nothing.
        val cut = ByteArrayOutputStream().also { o ->
            ZipArchiveWriter(o).apply { put(Backup.MANIFEST, """{"format":1,"scripts":[{"id":"x","packageScriptId":"p","title":"X"}]}""".encodeToByteArray()); close() }
        }.toByteArray()
        val before = dump(phone)
        val e = runCatching { phone.backup.restore(reader(cut), setOf("x"), withSettings = true) }.exceptionOrNull()
        assertEquals(BackupProblem.DAMAGED, assertIs<BackupException>(e).problem)
        assertEquals(before, dump(phone))
        assertTrue(Backup.isBackup(ZipArchiveReader.firstEntryName(ByteArrayInputStream(writeBackup(phone, listOf(id), false, false)))))
    }

    companion object {
        /** A database file opened as the phone does: created when new, migrated when older. */
        fun openFile(path: String): SqlDriver {
            val d = JdbcSqliteDriver("jdbc:sqlite:$path", Properties())
            val version = d.executeQuery(null, "PRAGMA user_version", { c -> c.next(); QueryResult.Value(c.getLong(0) ?: 0L) }, 0).value
            val schema = LinewiseDatabase.Schema
            if (version == 0L) schema.create(d) else if (version < schema.version) schema.migrate(d, version, schema.version)
            d.execute(null, "PRAGMA user_version = ${schema.version}", 0)
            return d
        }
    }
}
