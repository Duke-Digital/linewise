package tech.dukedigital.linewise.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.Editor
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.dir
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.cast.CastScreen
import tech.dukedigital.linewise.ui.reader.ReaderController
import tech.dukedigital.linewise.ui.reader.ReaderScreen
import tech.dukedigital.linewise.ui.theme.CharacterColors
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import java.util.Properties
import kotlin.test.Test

/**
 * The cast screen, and the reader with two roles highlighted: the user's own (accent colour, the default) and a
 * partner the user switched on with a custom colour. Directions naming them show the names marked.
 */
class CastScreenshotTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    @Test fun castAndHighlights() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val doc = document(
            true,
            listOf(
                Row("Scene 1", boldWords = -1),
                dir("(A rehearsal room. NORA sorts scripts while THEO and MAX argue.)", gap = 2),
                cue("NORA", "(not looking up) You’re late."),
                cue("THEO", "The bus was late."),
                cue("MAX", "It always is."),
                dir("(NORA crosses to THEO.)", gap = 2),
                cue("NORA", "Ten minutes to places."),
                cue("THEO", "I know it. I just don’t know it yet."),
            ),
        )
        val result = ScriptImporter(IdGenerator.sequential("i")).import(doc)
        val id = ScriptRepository(db, Dispatchers.Unconfined, IdGenerator.sequential("s")).saveImport(result, "sample.pdf")
        val session = ScriptSession.open(id, db, Dispatchers.Unconfined)
        val editor = Editor()
        fun who(name: String) = session.state.value.doc.characters.first { it.character.name == name }.character.id
        session.apply(editor.setMine(session.state.value.doc, who("NORA"), true)!!)
        session.apply(editor.setHighlight(session.state.value.doc, who("THEO"), true)!!)
        session.apply(editor.setColor(session.state.value.doc, who("THEO"), CharacterColors.seedForHue(150f))!!)
        val state = session.state.value
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val controller = ReaderController(scope, db, Dispatchers.Unconfined, id)
        controller.open()
        while (controller.state.value == null) kotlinx.coroutines.delay(10)

        for (dark in listOf(false, true)) {
            val theme = ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
            val suffix = if (dark) "dark" else "light"
            val d = 2.625f
            fun shot(name: String, content: @androidx.compose.runtime.Composable () -> Unit) =
                ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) { LinewiseTheme(theme) { Surface { content() } } }.use { scene ->
                    scene.render(0); val img = scene.render(1_000_000_000L)
                    File(out, "$name-$suffix.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
            shot("cast") { CastScreen(controller, "Sample Play", dark, voices = null, onBack = {}, onShowLines = {}) }
            shot("reader-highlights") {
                ReaderScreen("Sample Play", state, emptyList(), false, dark, SnackbarHostState(), controller, onBack = {}, onReview = {})
            }
        }
        // MAX made into a group of NORA and THEO ("Change to…"): the Groups part of the cast screen.
        session.apply(editor.characterToGroup(session.state.value.doc, who("MAX"), setOf(who("NORA"), who("THEO")))!!)
        val grouped = ReaderController(scope, db, Dispatchers.Unconfined, id).also { it.open() }
        while (grouped.state.value == null) kotlinx.coroutines.delay(10)
        for (dark in listOf(false, true)) {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) { Surface { CastScreen(grouped, "Sample Play", dark, voices = null, onBack = {}, onShowLines = {}) } }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "cast-groups-${if (dark) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        scope.cancel()
    }
}
