package tech.dukedigital.linewise.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.SettingsRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.rehearsal.RehearsalController
import tech.dukedigital.linewise.rehearsal.RehearsalEngine
import tech.dukedigital.linewise.rehearsal.Voice
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.speech.SpeechListener
import tech.dukedigital.linewise.ui.rehearsal.RehearsalScreen
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import java.util.Properties
import kotlin.test.Test

/** Drive mode: a partner's line playing, and the user's own line, in light and dark. */
class DriveModeScreenshotTest {
    private object Silent : Voice {
        override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) = awaitCancellation()
        override fun stop() {}
    }

    private object NoMic : SpeechListener {
        override suspend fun prepare() {}
        override fun listen() = emptyFlow<tech.dukedigital.linewise.speech.Heard>()
    }

    @Test fun driveMode() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val io = Dispatchers.Unconfined
        val source = document(
            true,
            listOf(
                Row("ACT I", boldWords = -1),
                Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
                cue("NORA", "You're late."), cue("THEO", "The bus was late."),
                Row("Scene 2", x = 460f, gapBefore = 2, boldWords = -1),
                cue("NORA", "Ten minutes to places."), cue("THEO", "I know it."),
            ),
        )
        val id = ScriptRepository(db, io, IdGenerator.sequential("s")).saveImport(ScriptImporter(IdGenerator.sequential("i")).import(source), "sample.pdf")
        val session = ScriptSession.open(id, db, io)
        val theo = session.state.value.doc.characters.first { it.character.name == "THEO" }.character
        session.apply(Editor().setMine(session.state.value.doc, theo.id, true)!!)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = RehearsalController(scope, RehearsalEngine(scope, Silent), SettingsRepository(db, io))
        controller.open(id, "A Sample Play", session.state.value.doc)
        val out = File("build/screenshots").apply { mkdirs() }
        for ((name, at, dark) in listOf(Triple("partner", 2, false), Triple("mine", 3, true))) {
            controller.engine.jumpTo(at)
            controller.engine.play()
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) {
                    Surface { RehearsalScreen(controller, dark, onBack = {}, onRoles = {}, speech = NoMic, initialDrive = true) }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "drive-mode-$name-${if (dark) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
            controller.engine.pause()
        }
        // On its side: drive mode on a phone in a car mount, and rehearsal on a tablet.
        controller.engine.jumpTo(2); controller.engine.play()
        for ((name, size, drive) in listOf(Triple("drive-mode-phone-landscape-light", 915 to 412, true), Triple("rehearsal-tablet-landscape-light", 1280 to 800, false))) {
            val d = if (drive) 2.625f else 1.5f
            ImageComposeScene((size.first * d).toInt(), (size.second * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) {
                    Surface { RehearsalScreen(controller, false, onBack = {}, onRoles = {}, speech = NoMic, initialDrive = drive) }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        controller.engine.pause()
        scope.cancel()
    }
}
