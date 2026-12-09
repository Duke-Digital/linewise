package tech.dukedigital.linewise.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.SettingsRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.ImportController
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ReminderLaunch
import tech.dukedigital.linewise.rehearsal.RehearsalController
import tech.dukedigital.linewise.rehearsal.RehearsalEngine
import tech.dukedigital.linewise.rehearsal.RehearsalScope
import tech.dukedigital.linewise.rehearsal.Voice
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tapping a reminder's notification opens a rehearsal of its part, not just the library. */
@OptIn(ExperimentalTestApi::class)
class ReminderLaunchTest {
    private object Silent : Voice {
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) = awaitCancellation()
        override fun stop() {}
    }

    @Test fun aTappedReminderOpensItsRehearsal() = runDesktopComposeUiTest(1080, 2400) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val io = Dispatchers.Unconfined
        val scripts = ScriptRepository(db, io, IdGenerator.sequential("s"))
        val id = runBlocking {
            scripts.saveImport(ScriptImporter(IdGenerator.sequential("i")).import(document(true, listOf(
                Row("ACT I", boldWords = -1), Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
                cue("NORA", "You're late."), cue("THEO", "The bus was late."),
                Row("Scene 2", x = 460f, gapBefore = 2, boldWords = -1),
                cue("NORA", "Ten minutes to places."), cue("THEO", "I know it."),
            ))), "sample.pdf")
        }
        val heading = runBlocking { scripts.items(id) }.filterIsInstance<Item.Heading>().last()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val settings = SettingsRepository(db, io)
        // Reads that take a while, as on the phone: the first build cleared the launch before reading the library, the
        // screens recomposed meanwhile, and that cancelled the opening. An in-memory database answers too fast to show it.
        val slowIo = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) =
                Dispatchers.IO.dispatch(context, Runnable { Thread.sleep(100); block.run() })
        }
        val container = tech.dukedigital.linewise.ui.AppContainer(
            scripts = ScriptRepository(db, slowIo), settings = settings, imports = ImportController(scope, scripts), appScope = scope, db = db, io = io,
            rehearsal = RehearsalController(scope, RehearsalEngine(scope, Silent), settings),
        )
        // As MainActivity does when the notification is tapped, before or after the screens are up.
        container.reminderLaunch.value = ReminderLaunch(id, RehearsalScope.FromHeading(heading.id))
        setContent { LinewiseApp(container, onImportRequest = {}) }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasContentDescription("Rehearsal settings")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(RehearsalScope.FromHeading(heading.id), runBlocking { settings.lastScope(id) })
        assertEquals(null, container.reminderLaunch.value)
        scope.cancel()
    }
}
