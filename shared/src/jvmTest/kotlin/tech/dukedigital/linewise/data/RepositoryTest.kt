package tech.dukedigital.linewise.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.dir
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.ScriptFormat
import tech.dukedigital.linewise.settings.SeedColor
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RepositoryTest {
    private fun db(): LinewiseDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        return createDatabase(driver)
    }

    @Test fun createdScriptsAppearAndArchivedOnesDisappear() = runTest {
        val repo = ScriptRepository(db(), Dispatchers.Unconfined, IdGenerator.sequential())
        assertTrue(repo.library.first().isEmpty())

        val id = repo.create("Sample Play", ScriptFormat.PLAY, "en-US", "sample.pdf")
        val listed = repo.library.first().single()
        assertEquals(id, listed.script.id)
        assertEquals("Sample Play", listed.script.title)
        assertEquals("id-2", listed.script.packageScriptId.value)

        repo.setArchived(id, true)
        assertTrue(repo.library.first().isEmpty())
    }

    @Test fun savedImportRoundTrips() = runTest {
        val doc = document(
            true,
            listOf(
                Row("ACT I", boldWords = -1),
                dir("(A room.)", gap = 2),
                cue("NORA", "Ten minutes."), cue("THEO", "I know."), cue("NORA", "Then go."),
                cue("GROUP", "Ready!"),
            ),
        )
        val result = ScriptImporter(IdGenerator.sequential("i")).import(doc)
        val repo = ScriptRepository(db(), Dispatchers.Unconfined, IdGenerator.sequential("s"))
        val id = repo.saveImport(result, "synthetic_play.pdf")

        assertEquals(result.items, repo.items(id))
        val entry = repo.library.first().single()
        assertEquals(2, entry.characters)
        assertEquals(4, entry.lines)
        assertEquals(result.review.size, entry.toReview)
        val cast = repo.cast(id).associate { it.character.name to it.lines }
        assertEquals(mapOf("NORA" to 3, "THEO" to 2), cast) // GROUP counts for everyone who had spoken
    }

    /** Lines inside side-by-side columns count in the library total, as everywhere else. */
    @Test fun libraryCountsLinesInsideColumns() = runTest {
        val result = ScriptImporter(IdGenerator.sequential("i")).import(document(true, listOf(
            Row("ACT I", boldWords = -1), dir("(A room.)", gap = 2), cue("NORA", "Ten minutes."), cue("THEO", "I know."), cue("NORA", "Then go."),
        )))
        val lines = result.items.filterIsInstance<tech.dukedigital.linewise.model.Item.Line>()
        val block = tech.dukedigital.linewise.model.Item.ParallelBlock(
            tech.dukedigital.linewise.model.ItemId("block"),
            listOf(
                tech.dukedigital.linewise.model.Lane("NORA", listOf(lines[0].copy(id = tech.dukedigital.linewise.model.ItemId("a"), text = "A \"speaker\": quote"))),
                tech.dukedigital.linewise.model.Lane("THEO", listOf(lines[1].copy(id = tech.dukedigital.linewise.model.ItemId("b")), lines[1].copy(id = tech.dukedigital.linewise.model.ItemId("c")))),
            ),
        )
        val repo = ScriptRepository(db(), Dispatchers.Unconfined, IdGenerator.sequential("s"))
        repo.saveImport(result.copy(items = result.items + block), "lanes.pdf")
        // Three top-level lines and three in the block; a quoted "speaker": in the text does not count.
        assertEquals(6, repo.library.first().single().lines)
    }

    @Test fun archiveMovesAndDeleteRemovesEverything() = runTest {
        val doc = document(true, listOf(cue("NORA", "One."), cue("THEO", "Two."), cue("NORA", "Three.")))
        val result = ScriptImporter(IdGenerator.sequential("i")).import(doc)
        val repo = ScriptRepository(db(), Dispatchers.Unconfined, IdGenerator.sequential("s"))
        val id = repo.saveImport(result, "synthetic_play.pdf")

        repo.setArchived(id, true)
        assertTrue(repo.library.first().isEmpty())
        assertEquals(id, repo.archived.first().single().script.id)

        repo.delete(id)
        assertTrue(repo.archived.first().isEmpty())
        assertTrue(repo.items(id).isEmpty(), "items go with the script")
        assertTrue(repo.cast(id).isEmpty(), "characters go with the script")
    }

    @Test fun themeSettingsPersist() = runTest {
        val database = db()
        val repo = SettingsRepository(database, Dispatchers.Unconfined)
        assertEquals(ThemeSettings(), repo.theme.first())

        val chosen = ThemeSettings(ThemeMode.DARK, seed = SeedColor.VIOLET, amoledBlack = true)
        repo.setTheme(chosen)
        assertEquals(chosen, SettingsRepository(database, Dispatchers.Unconfined).theme.first())
    }

    @Test fun migratesFromMilestoneZeroSchema() {
        // Version 1 had only script and setting tables. Upgrading must keep rows and add the content tables.
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE script (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, format TEXT NOT NULL, language TEXT NOT NULL, source_file_name TEXT, revision_number INTEGER NOT NULL DEFAULT 0, package_script_id TEXT NOT NULL, archived INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)", 0)
        driver.execute(null, "CREATE TABLE setting (key TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)", 0)
        driver.execute(null, "INSERT INTO setting VALUES ('theme.mode', 'DARK')", 0)
        LinewiseDatabase.Schema.migrate(driver, 1, LinewiseDatabase.Schema.version)
        val db = createDatabase(driver)
        assertEquals("DARK", db.settingQueries.selectAll().executeAsList().single().value_)
        assertTrue(db.scriptContentQueries.selectLibrary().executeAsList().isEmpty())
        // The knowledge tracker's table (version 7) is there too.
        assertTrue(db.lineAttemptQueries.selectForScript("none").executeAsList().isEmpty())
        // And practice days (version 8).
        assertTrue(db.practiceDayQueries.selectSince("none", 0).executeAsList().isEmpty())
    }

    @Test fun phoneVoicesMoveToTheirOwnColumn() {
        // Before version 11 one column held either kind of voice; a phone voice moves out, a natural one stays.
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "CREATE TABLE script (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, format TEXT NOT NULL, language TEXT NOT NULL, source_file_name TEXT, revision_number INTEGER NOT NULL DEFAULT 0, package_script_id TEXT NOT NULL, archived INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)", 0)
        driver.execute(null, "CREATE TABLE setting (key TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)", 0)
        LinewiseDatabase.Schema.migrate(driver, 1, 10)
        driver.execute(null, "INSERT INTO script_character(id, script_id, position, name, aliases, status, voice_id) VALUES ('a', 's', 0, 'NORA', '[]', 'CONFIRMED', 'en-us-x-tpf-local')", 0)
        driver.execute(null, "INSERT INTO script_character(id, script_id, position, name, aliases, status, voice_id) VALUES ('b', 's', 1, 'THEO', '[]', 'CONFIRMED', 'supertonic:M2')", 0)
        LinewiseDatabase.Schema.migrate(driver, 10, LinewiseDatabase.Schema.version)
        val cast = createDatabase(driver).scriptContentQueries.selectCharacters("s").executeAsList().map { it.toCharacter() }
        assertEquals(listOf(null to "en-us-x-tpf-local", "supertonic:M2" to null), cast.map { it.voiceId to it.phoneVoiceId })
        assertEquals(listOf(null, null), cast.map { it.gender })
    }

    @Test fun pinnedScriptsStayOnTopAndArchivingUnpins() = runTest {
        var now = 0L
        val repo = ScriptRepository(db(), Dispatchers.Unconfined, IdGenerator.sequential(), object : kotlin.time.Clock {
            override fun now() = kotlin.time.Instant.fromEpochMilliseconds(now++)
        })
        val old = repo.create("Old", ScriptFormat.PLAY, "en-US", null)
        val newer = repo.create("Newer", ScriptFormat.PLAY, "en-US", null)
        assertEquals(listOf("Newer", "Old"), repo.library.first().map { it.script.title })
        repo.setPinned(old, true)
        assertEquals(listOf("Old" to true, "Newer" to false), repo.library.first().map { it.script.title to it.script.pinned })
        repo.setArchived(old, true)
        repo.setArchived(old, false)
        assertEquals(false, repo.library.first().first { it.script.id == old }.script.pinned)
        assertTrue(newer.value.isNotEmpty())
    }

    @Test fun notesAndHighlightsAreKeptAndGoWithTheScript() = runTest {
        val database = db()
        val scripts = ScriptRepository(database, Dispatchers.Unconfined, IdGenerator.sequential())
        val a = scripts.create("A", ScriptFormat.PLAY, "en-US", null)
        val repo = AnnotationRepository(database, Dispatchers.Unconfined)
        val line = tech.dukedigital.linewise.model.ItemId("l1")
        repo.setNote(a, line, "  Cross down left on this.  ")
        val text = "I have lived for fourteen thousand years."
        val hl = tech.dukedigital.linewise.model.Annotations.mark(emptyList(), line, text, 17..24, tech.dukedigital.linewise.model.HighlightColor.PINK)
        repo.setHighlights(a, line, hl)
        assertEquals("Cross down left on this.", repo.notes(a).first().getValue(line).text)
        assertEquals(listOf("fourteen"), repo.highlights(a).first().getValue(line).map { it.quote })
        // Blank text deletes the note.
        repo.setNote(a, line, " ")
        assertTrue(repo.notes(a).first().isEmpty())
        repo.setNote(a, line, "Again")
        scripts.delete(a)
        assertTrue(repo.load(a).notes.isEmpty() && repo.load(a).highlights.isEmpty())
    }

    @Test fun attemptsAreKeptPerScriptAndGoWithIt() = runTest {
        val database = db()
        val scripts = ScriptRepository(database, Dispatchers.Unconfined, IdGenerator.sequential())
        val a = scripts.create("A", ScriptFormat.PLAY, "en-US", null)
        val b = scripts.create("B", ScriptFormat.PLAY, "en-US", null)
        var now = 0L
        val repo = KnowledgeRepository(database, Dispatchers.Unconfined, object : kotlin.time.Clock {
            override fun now() = kotlin.time.Instant.fromEpochMilliseconds(now++)
        })
        val line = tech.dukedigital.linewise.model.ItemId("l1")
        repo.record(a, line, tech.dukedigital.linewise.knowledge.LineOutcome.SKIPPED)
        repo.record(a, line, tech.dukedigital.linewise.knowledge.LineOutcome.FIRST_TRY)
        repo.record(b, line, tech.dukedigital.linewise.knowledge.LineOutcome.FULL_HINT, "WHERE WERE")
        assertEquals(listOf("WHERE WERE"), repo.attempts(b).first().map { it.heard })
        // Newest first: a first try, then a skip, weighted 3 to 2.
        assertEquals(0.6, repo.scores(a).first().getValue(line), 1e-9)
        assertEquals(0.25, repo.scores(b).first().getValue(line), 1e-9)
        repo.reset(a)
        assertTrue(repo.scores(a).first().isEmpty())
        scripts.delete(b)
        assertTrue(repo.attempts(b).first().isEmpty())
    }

    /** Library cards show how well a practised script is known and the part to practise next. */
    @Test fun libraryProgressCoversPractisedScripts() = runTest {
        val database = db()
        val result = ScriptImporter(IdGenerator.sequential("i")).import(document(true, listOf(
            Row("ACT I", boldWords = -1), dir("(A room.)", gap = 2), cue("NORA", "Ten minutes."), cue("THEO", "I know."), cue("NORA", "Then go."),
            Row("ACT II", gapBefore = 2, boldWords = -1), dir("(Later.)", gap = 2), cue("THEO", "Back again."), cue("NORA", "So I see."),
        )))
        val scripts = ScriptRepository(database, Dispatchers.Unconfined, IdGenerator.sequential("s"))
        val id = scripts.saveImport(result.copy(characters = result.characters.map { it.copy(isMine = it.name == "NORA") }), "two_acts.pdf")
        val untried = scripts.saveImport(ScriptImporter(IdGenerator.sequential("j")).import(document(true, listOf(cue("NORA", "One."), cue("THEO", "Two.")))), "other.pdf")
        val repo = KnowledgeRepository(database, Dispatchers.Unconfined)
        val nora = result.items.filterIsInstance<tech.dukedigital.linewise.model.Item.Line>().filter { l -> result.characters.first { it.name == "NORA" }.id in l.speaker.members }
        assertEquals(3, nora.size)
        repo.record(id, nora[0].id, tech.dukedigital.linewise.knowledge.LineOutcome.FIRST_TRY)
        repo.record(id, nora[1].id, tech.dukedigital.linewise.knowledge.LineOutcome.FIRST_TRY)
        repo.record(id, nora[2].id, tech.dukedigital.linewise.knowledge.LineOutcome.FULL_HINT)
        val progress = repo.libraryProgress(scripts.library).first()
        assertEquals(setOf(id), progress.keys, "only scripts the user has practised")
        val card = progress.getValue(id)
        assertEquals(3, card.summary.lines); assertEquals(1, card.summary.weak)
        assertEquals((1.0 + 1.0 + 0.25) / 3, card.summary.known, 1e-9)
        assertEquals("ACT II", card.next?.uppercase(), "the act with the weak spot")
        assertTrue(untried !in progress)
        // With sections, they are what "Next" offers: the user splits a long scene into them.
        val sections = SectionRepository(database, Dispatchers.Unconfined)
        fun section(id: String, name: String, a: tech.dukedigital.linewise.model.Item.Line, b: tech.dukedigital.linewise.model.Item.Line) =
            tech.dukedigital.linewise.model.Section(tech.dukedigital.linewise.model.SectionId(id), name, a.id, b.id, 0.0, 0.0)
        sections.save(id, section("x", "Opening", nora[0], nora[1]))
        sections.save(id, section("y", "The end", nora[2], nora[2]))
        assertEquals("The end", repo.libraryProgress(scripts.library).first().getValue(id).next)
        // Sections covering only part of the show: lines outside them are still offered, under their act.
        sections.delete(id, tech.dukedigital.linewise.model.SectionId("x"))
        repo.record(id, nora[2].id, tech.dukedigital.linewise.knowledge.LineOutcome.FIRST_TRY)
        repo.record(id, nora[2].id, tech.dukedigital.linewise.knowledge.LineOutcome.FIRST_TRY)
        repo.record(id, nora[0].id, tech.dukedigital.linewise.knowledge.LineOutcome.FULL_HINT)
        assertEquals("ACT I", repo.libraryProgress(scripts.library).first().getValue(id).next?.uppercase())
    }

    @Test fun practiceDaysCountLinesPerLocalDay() = runTest {
        val database = db()
        val scripts = ScriptRepository(database, Dispatchers.Unconfined, IdGenerator.sequential())
        val a = scripts.create("A", ScriptFormat.PLAY, "en-US", null)
        var now = 10 * tech.dukedigital.linewise.knowledge.Practice.DAY
        val repo = KnowledgeRepository(database, Dispatchers.Unconfined, object : kotlin.time.Clock {
            override fun now() = kotlin.time.Instant.fromEpochMilliseconds(now)
        })
        repeat(10) { repo.addPracticeLine(a) }
        now += tech.dukedigital.linewise.knowledge.Practice.DAY
        repeat(4) { repo.addPracticeLine(a) }
        val week = repo.practiceWeek(a).first()
        assertEquals(listOf(false, false, false, false, false, true, false), week.days)
        assertEquals(4, week.today)
        scripts.delete(a)
        assertTrue(database.practiceDayQueries.selectSince(a.value, 0).executeAsList().isEmpty(), "days go with the script")
    }

    @Test fun pronunciationsAreOnePerWordWhateverItsCase() = runTest {
        val repo = ScriptRepository(db(), Dispatchers.Unconfined, IdGenerator.sequential())
        val id = repo.create("Jekyll", ScriptFormat.PLAY, "en-US", "j.pdf")
        repo.setPronunciation(id, tech.dukedigital.linewise.voices.Pronunciation(" Jekyll, ", "JECK-ul"))
        repo.setPronunciation(id, tech.dukedigital.linewise.voices.Pronunciation("Utterson", "ut-er-son"))
        // The same word in capitals replaces it rather than adding a second entry.
        repo.setPronunciation(id, tech.dukedigital.linewise.voices.Pronunciation("JEKYLL", "jek-ul"))
        assertEquals(
            listOf(tech.dukedigital.linewise.voices.Pronunciation("JEKYLL", "jek-ul"), tech.dukedigital.linewise.voices.Pronunciation("Utterson", "ut-er-son")),
            repo.pronunciations(id).first(),
        )
        // Editing the word itself moves the entry.
        repo.setPronunciation(id, tech.dukedigital.linewise.voices.Pronunciation("Gabriel Utterson", "gay-bree-ul ut-er-son"), replacing = "Utterson")
        repo.removePronunciation(id, "jekyll")
        assertEquals(listOf("Gabriel Utterson"), repo.pronunciations(id).first().map { it.word })
        // Deleting the script takes its list with it.
        repo.delete(id)
        assertTrue(repo.pronunciations(id).first().isEmpty())
    }
}
