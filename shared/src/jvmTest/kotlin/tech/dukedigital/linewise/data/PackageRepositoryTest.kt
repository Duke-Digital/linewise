package tech.dukedigital.linewise.data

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
import tech.dukedigital.linewise.model.HighlightColor
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.model.SectionId
import tech.dukedigital.linewise.model.Sections
import tech.dukedigital.linewise.share.PackagePart
import tech.dukedigital.linewise.share.PackageProblem
import tech.dukedigital.linewise.share.PackageRead
import tech.dukedigital.linewise.share.ScriptPackage
import tech.dukedigital.linewise.share.Zip
import tech.dukedigital.linewise.voices.Pronunciation
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackageRepositoryTest {
    private val io = Dispatchers.Unconfined

    private fun db(): LinewiseDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        return createDatabase(driver)
    }

    /** A small script with the sender's role, a voice, a section, a respelling, a note and a highlight. */
    private suspend fun sample(db: LinewiseDatabase): ScriptId {
        val doc = document(true, listOf(
            Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
            dir("(A rehearsal room.)", gap = 2),
            cue("NORA", "You’re late."),
            cue("THEO", "The bus was late. I was on time."),
            cue("NORA", "Ten minutes to places, Jekyll."),
        ))
        val result = ScriptImporter(IdGenerator.sequential("i")).import(doc)
        val id = ScriptRepository(db, io, IdGenerator.sequential("s")).saveImport(result, "sample.pdf")
        val session = ScriptSession.open(id, db, io)
        val editor = Editor()
        val nora = session.state.value.doc.characters.first { it.character.name == "NORA" }.character
        session.apply(editor.setMine(session.state.value.doc, nora.id, true)!!)
        session.apply(editor.setVoice(session.state.value.doc, nora.id, "supertonic:F2", 0.1f, -0.1f)!!)
        session.apply(editor.setPhoneVoice(session.state.value.doc, nora.id, "en-us-x-tpf-local")!!)
        val lines = session.state.value.doc.items.map { it.item }.filterIsInstance<Item.Line>()
        SectionRepository(db, io).save(id, Sections.between(session.state.value.doc, SectionId("sec"), "Arrival", lines[0].id, lines[1].id)!!)
        ScriptRepository(db, io).setPronunciation(id, Pronunciation("Jekyll", "jeckle"))
        val notes = AnnotationRepository(db, io)
        notes.setNote(id, lines[1].id, "Breathless.")
        notes.setHighlights(id, lines[1].id, tech.dukedigital.linewise.model.Annotations.mark(emptyList(), lines[1].id, lines[1].text, 4..6, HighlightColor.BLUE))
        return id
    }

    @Test fun scriptOnlyLeavesOutWhatIsPersonal() = runTest {
        val db = db()
        val id = sample(db)
        val repo = PackageRepository(db, io, IdGenerator.sequential("r"), appVersion = "0.7.0")
        val pkg = repo.export(id, emptySet(), from = "  Jon  ")
        assertEquals("Jon", pkg.manifest.from)
        assertEquals(listOf("NORA", "THEO"), pkg.manifest.cast)
        assertEquals(3, pkg.manifest.lines)
        val read = assertIs<PackageRead.Ok>(ScriptPackage.read(pkg.bytes))
        val nora = read.content.characters.first { it.character.name == "NORA" }.character
        assertEquals(false, nora.isMine)
        assertNull(nora.voiceId); assertNull(nora.phoneVoiceId)
        assertEquals(0f, nora.speedOffset)
        assertTrue(read.content.notes.isEmpty() && read.content.highlights.isEmpty())
        // Pronunciation and sections travel always; source boxes into the sender's PDF never do.
        assertEquals(listOf(Pronunciation("Jekyll", "jeckle")), read.content.pronunciation)
        assertEquals(listOf("Arrival"), read.content.sections.map { it.name })
        assertTrue(read.content.items.all { it.item.import.source.isEmpty() })
    }

    @Test fun voicesAndNotesTravelWhenChosen() = runTest {
        val db = db()
        val id = sample(db)
        val pkg = PackageRepository(db, io).export(id, setOf(PackagePart.VOICES, PackagePart.NOTES), from = null)
        val read = assertIs<PackageRead.Ok>(ScriptPackage.read(pkg.bytes))
        val nora = read.content.characters.first { it.character.name == "NORA" }.character
        assertEquals("supertonic:F2", nora.voiceId)
        assertEquals(0.1f, nora.speedOffset)
        // The phone's own voice is this phone's, whatever is chosen.
        assertNull(nora.phoneVoiceId)
        assertEquals(listOf("Breathless."), read.content.notes.map { it.text })
        assertEquals(listOf("bus"), read.content.highlights.map { it.quote })
    }

    @Test fun aSecondCopyOfTheSameScriptFitsBesideTheFirst() = runTest {
        // The sender opening their own package: same item, character and section IDs, in a second script.
        val db = db()
        val id = sample(db)
        val repo = PackageRepository(db, io, IdGenerator.sequential("copy"))
        val pkg = repo.export(id, setOf(PackagePart.NOTES), from = null)
        val read = assertIs<PackageRead.Ok>(ScriptPackage.read(pkg.bytes))
        assertEquals(listOf(id), repo.matches(read.manifest).map { it.script })
        val copy = repo.addAsNew(read.manifest, read.content)
        val a = ScriptSession.readDocument(id, db)
        val b = ScriptSession.readDocument(copy, db)
        assertEquals(a.items.map { it.item.id }, b.items.map { it.item.id })
        assertEquals(a.characters.map { it.character.id }, b.characters.map { it.character.id })
        assertTrue(b.characters.none { it.character.isMine })
        assertEquals(listOf("Arrival"), SectionRepository(db, io).sections(copy).first().map { it.name })
        assertEquals(listOf("Breathless."), AnnotationRepository(db, io).load(copy).notes.values.map { it.text })
        assertEquals(setOf(id, copy), repo.matches(read.manifest).map { it.script }.toSet())
        // Editing or deleting one copy leaves the other alone.
        ScriptRepository(db, io).delete(copy)
        assertEquals(a.items.map { it.item.id }, ScriptSession.readDocument(id, db).items.map { it.item.id })
    }

    @Test fun aChosenCoverPictureStaysOnThePhone() = runTest {
        // Posters are often copyrighted (2026-12-02): the picture never travels, and the receiver gets the generated cover.
        val db = db()
        val id = sample(db)
        val scripts = ScriptRepository(db, io)
        scripts.setCoverStamp(id, 1234L)
        assertEquals(1234L, scripts.coverStamp(id))
        assertEquals(1234L, scripts.library.first().single { it.script.id == id }.script.coverStamp)
        assertEquals(mapOf(id to 1234L), scripts.coverStamps())
        val repo = PackageRepository(db, io, IdGenerator.sequential("copy"))
        val pkg = repo.export(id, setOf(PackagePart.VOICES, PackagePart.NOTES), from = null)
        val read = assertIs<PackageRead.Ok>(ScriptPackage.read(pkg.bytes))
        val copy = repo.addAsNew(read.manifest, read.content)
        assertNull(scripts.coverStamp(copy))
        assertEquals(mapOf(id to 1234L), scripts.coverStamps())
        // Archived cards show it too; removing it goes back to the generated cover.
        scripts.setArchived(id, true)
        assertEquals(1234L, scripts.archived.first().single().script.coverStamp)
        scripts.setCoverStamp(id, null)
        assertTrue(scripts.coverStamps().isEmpty())
    }

    @Test fun showDatesTravelWithTheScript() = runTest {
        // The whole cast works toward the same dates, so they go even in a script-only package.
        val db = db()
        val id = sample(db)
        val dates = ShowDateRepository(db, io)
        dates.set(id, tech.dukedigital.linewise.model.ShowDateKind.OFF_BOOK, 20_500)
        dates.set(id, tech.dukedigital.linewise.model.ShowDateKind.OPENING, 20_520)
        dates.set(id, tech.dukedigital.linewise.model.ShowDateKind.OPENING, 20_521)
        dates.set(id, tech.dukedigital.linewise.model.ShowDateKind.CLOSING, 20_530)
        dates.set(id, tech.dukedigital.linewise.model.ShowDateKind.CLOSING, null)
        val expected = listOf(
            tech.dukedigital.linewise.model.ShowDate(tech.dukedigital.linewise.model.ShowDateKind.OFF_BOOK, 20_500),
            tech.dukedigital.linewise.model.ShowDate(tech.dukedigital.linewise.model.ShowDateKind.OPENING, 20_521),
        )
        assertEquals(expected, dates.dates(id).first())
        val repo = PackageRepository(db, io, IdGenerator.sequential("copy"))
        val read = assertIs<PackageRead.Ok>(ScriptPackage.read(repo.export(id, emptySet(), from = null).bytes))
        assertEquals(expected, read.content.dates)
        val copy = repo.addAsNew(read.manifest, read.content)
        assertEquals(expected, dates.load(copy))
        assertEquals(setOf(id, copy), dates.all.first().keys)
        // Deleting a script takes its dates with it.
        db.scriptQueries.deleteById(copy.value)
        assertEquals(setOf(id), dates.all.first().keys)
    }

    @Test fun theReceiverChoosesTheirPartsAndUnknownVoicesFallBack() = runTest {
        val db = db()
        val id = sample(db)
        val repo = PackageRepository(db, io, IdGenerator.sequential("rx"))
        val read = assertIs<PackageRead.Ok>(ScriptPackage.read(repo.export(id, setOf(PackagePart.VOICES), from = null).bytes))
        val theo = read.content.characters.first { it.character.name == "THEO" }.character
        // A voice from a newer Linewise on Theo, the known one stays on Nora.
        val content = read.content.copy(characters = read.content.characters.map { pc ->
            if (pc.character.id == theo.id) pc.copy(character = pc.character.copy(voiceId = "future:Z9")) else pc
        })
        val copy = repo.addAsNew(read.manifest, content, mine = setOf(theo.id))
        val cast = ScriptSession.readDocument(copy, db).characters.associate { it.character.name to it.character }
        assertEquals(true, cast.getValue("THEO").isMine)
        assertEquals(false, cast.getValue("NORA").isMine)
        assertNull(cast.getValue("THEO").voiceId)
        assertEquals("supertonic:F2", cast.getValue("NORA").voiceId)
        assertTrue(ScriptPackage.looksLikePackage(repo.export(id, emptySet(), null).bytes))
        assertTrue(!ScriptPackage.looksLikePackage("%PDF-1.7".encodeToByteArray()))
    }

    @Test fun badFilesAreToldApart() {
        assertEquals(PackageRead.Failed(PackageProblem.NOT_A_PACKAGE), ScriptPackage.read("not a zip".encodeToByteArray()))
        assertEquals(PackageRead.Failed(PackageProblem.NOT_A_PACKAGE), ScriptPackage.read(Zip.write(listOf("other.txt" to ByteArray(3)))))
        val newer = Zip.write(listOf("manifest.json" to """{"format":2,"packageScriptId":"p","title":"T","scriptFormat":"PLAY","language":"en"}""".encodeToByteArray()))
        assertEquals(PackageRead.Failed(PackageProblem.TOO_NEW), ScriptPackage.read(newer))
        val noScript = Zip.write(listOf("manifest.json" to """{"format":1,"packageScriptId":"p","title":"T","scriptFormat":"PLAY","language":"en"}""".encodeToByteArray()))
        assertEquals(PackageRead.Failed(PackageProblem.DAMAGED), ScriptPackage.read(noScript))
    }

    @Test fun fileNamesAreSafe() {
        assertEquals("The Man From Earth.linewise", ScriptPackage.fileName("The Man From Earth"))
        assertEquals("Jekyll Hyde v2.linewise", ScriptPackage.fileName("Jekyll / Hyde: v2?"))
        assertEquals("Script.linewise", ScriptPackage.fileName(" ... "))
    }

    @Test fun idsBecomePerScriptOnUpgrade() {
        // Schema 12 to 13 rebuilds four tables; their rows must survive.
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE script (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, format TEXT NOT NULL, language TEXT NOT NULL, source_file_name TEXT, revision_number INTEGER NOT NULL DEFAULT 0, package_script_id TEXT NOT NULL, archived INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)", 0)
        driver.execute(null, "CREATE TABLE setting (key TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)", 0)
        LinewiseDatabase.Schema.migrate(driver, 1, 12)
        driver.execute(null, "INSERT INTO script VALUES ('s', 'T', 'PLAY', 'en', NULL, 0, 'p', 0, 0, 0)", 0)
        driver.execute(null, "INSERT INTO script_character(id, script_id, position, name, aliases, status, gender) VALUES ('c', 's', 0, 'NORA', '[]', 'CONFIRMED', 'FEMALE')", 0)
        driver.execute(null, "INSERT INTO item VALUES ('i', 's', 1.0, 'direction', '{\"t\":\"direction\",\"id\":\"i\",\"text\":\"(Enter.)\"}')", 0)
        driver.execute(null, "INSERT INTO script_group VALUES ('g', 's', 0, '{}')", 0)
        driver.execute(null, "INSERT INTO section VALUES ('x', 's', 0, 'All', 'i', 'i', 1.0, 1.0)", 0)
        LinewiseDatabase.Schema.migrate(driver, 12, LinewiseDatabase.Schema.version)
        val db = createDatabase(driver)
        assertEquals(listOf("NORA"), db.scriptContentQueries.selectCharacters("s").executeAsList().map { it.name })
        assertEquals(listOf("FEMALE"), db.scriptContentQueries.selectCharacters("s").executeAsList().map { it.gender })
        assertEquals(listOf("i"), db.scriptContentQueries.selectItems("s").executeAsList().map { it.id })
        assertEquals(listOf("g"), db.scriptContentQueries.selectGroups("s").executeAsList().map { it.id })
        assertEquals(listOf("All"), db.sectionQueries.selectSections("s").executeAsList().map { it.name })
    }
}
