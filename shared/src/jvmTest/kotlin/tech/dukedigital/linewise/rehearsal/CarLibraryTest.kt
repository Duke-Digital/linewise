package tech.dukedigital.linewise.rehearsal

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.SectionRepository
import tech.dukedigital.linewise.data.SettingsRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.SectionId
import tech.dukedigital.linewise.model.Sections
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Android Auto's browse tree and what playing an entry starts. */
class CarLibraryTest {
    /** Says nothing and never finishes, so a started rehearsal stays on its first line. */
    private object Silent : Voice {
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) = awaitCancellation()
        override fun stop() {}
    }

    @Test fun browseAndPlay() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val io = Dispatchers.Unconfined
        val doc = document(
            true,
            listOf(
                Row("ACT I", boldWords = -1),
                Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
                cue("NORA", "You're late."), cue("THEO", "The bus was late."),
                Row("Scene 2", x = 460f, gapBefore = 2, boldWords = -1),
                cue("NORA", "Ten minutes to places."), cue("THEO", "I know it."),
            ),
        )
        val scripts = ScriptRepository(db, io, IdGenerator.sequential("s"))
        val id = scripts.saveImport(ScriptImporter(IdGenerator.sequential("i")).import(doc), "sample.pdf")
        val settings = SettingsRepository(db, io)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val rehearsal = RehearsalController(scope, RehearsalEngine(scope, Silent), settings)
        val car = CarLibrary(db, io, scripts, settings, rehearsal, null)

        // One Scripts tab at the top; the scripts under it.
        val tabs = car.children(CarLibrary.ROOT)
        assertEquals(listOf(CarLibrary.SCRIPTS), tabs.map { it.id })
        assertTrue(tabs[0].tab && !tabs[0].playable)
        val top = car.children(CarLibrary.SCRIPTS)
        assertEquals(1, top.size)
        assertTrue(!top[0].playable)
        val entries = car.children(top[0].id)
        // Continue (with the scope it would run), Whole script, then the outline grouped under Scenes; no weak spots yet.
        assertEquals(listOf("Continue", "Whole script", "ACT I", "Scene 1", "Scene 2"), entries.map { it.title })
        assertEquals("Whole script", entries[0].subtitle)
        assertEquals(listOf(null, null, "Scenes", "Scenes", "Scenes"), entries.map { it.group })
        assertEquals("ACT I", entries[4].subtitle)

        // Scene 2: that scope, playing from its first cue, and remembered as the script's last scope.
        assertTrue(car.play(entries[4].id))
        val session = rehearsal.session.value!!
        val heading = session.doc.items.map { it.item }.filterIsInstance<Item.Heading>().first { it.title == "Scene 2" }
        assertEquals(RehearsalScope.FromHeading(heading.id), session.scope)
        assertEquals(RehearsalScope.FromHeading(heading.id), settings.lastScope(id))
        assertTrue(rehearsal.state.value.playing)
        assertEquals(heading.id, rehearsal.state.value.cues.first().item)

        // Continue on the same script carries on where it stands.
        rehearsal.engine.pause()
        rehearsal.engine.jumpTo(2)
        assertTrue(car.play(car.children(top[0].id)[0].id))
        assertEquals(2, rehearsal.state.value.index)
        assertTrue(rehearsal.state.value.playing)

        // A section the user made shows under Sections and plays its own lines.
        val lines = session.doc.items.map { it.item }.filterIsInstance<Item.Line>()
        SectionRepository(db, io).save(id, Sections.between(session.doc, SectionId("late"), "The late bus", lines[0].id, lines[1].id)!!)
        val sec = car.children(top[0].id).first { it.title == "The late bus" }
        assertEquals("Sections", sec.group)
        assertTrue(car.play(sec.id))
        assertEquals(listOf(lines[0].id, lines[1].id), rehearsal.state.value.cues.map { it.item })

        // "Play synthetic on Linewise": the script by its title, as its Continue entry; a blank request is the last one opened.
        assertEquals(listOf(top[0].title), car.search("SYNTHETIC").map { it.title })
        assertEquals(1, car.search("").size)
        assertTrue(car.search("hamlet").isEmpty())
        assertTrue(!car.playSearch("hamlet"))
        assertNull(CarLibrary.parse(top[0].id))
        assertTrue(!car.play("play/nope/all"))
        scope.cancel()
    }
}
