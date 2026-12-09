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
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cont
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.dir
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.reader.ReaderController
import tech.dukedigital.linewise.ui.reader.ReaderScreen
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import java.util.Properties
import kotlin.test.Test

/** Renders the reader with a synthetic script, with and without a selection, in light and dark. */
class ReaderScreenshotTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    @Test fun reader() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val doc = document(
            true,
            listOf(
                Row("ACT I", boldWords = -1),
                Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
                dir("(A rehearsal room. NORA sorts scripts.)", gap = 2),
                cue("NORA", "(not looking up) You’re late."),
                cue("THEO", "The bus was late. I was on"), cont("time."),
                cue("NORA", "Ten minutes to places."),
                cue("GROUP", "We’re ready!"),
                cue("THEO", "I know it. I just don’t know it yet."),
                Row("stray footer text that was not placed", x = 300f, gapBefore = 2),
            ),
        )
        val result = ScriptImporter(IdGenerator.sequential("i")).import(doc)
        val id = ScriptRepository(db, Dispatchers.Unconfined, IdGenerator.sequential("s")).saveImport(result, "sample.pdf")
        val session = ScriptSession.open(id, db, Dispatchers.Unconfined)
        val nora = session.state.value.doc.characters.first { it.character.name == "NORA" }.character
        session.apply(tech.dukedigital.linewise.edit.Editor().setMine(session.state.value.doc, nora.id, true)!!)
        val state = session.state.value
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val controller = ReaderController(scope, db, Dispatchers.Unconfined, id)
        val lines = state.doc.items.map { it.item }.filterIsInstance<Item.Line>()
        for (dark in listOf(false, true)) for (selected in listOf(false, true)) {
            val theme = ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(theme) {
                    Surface {
                        ReaderScreen(
                            "Sample Play", state,
                            selection = if (selected) listOf(lines[1].id, lines[2].id) else emptyList(),
                            multiSelect = selected, dark = dark, snackbar = SnackbarHostState(),
                            actions = controller, onBack = {}, onReview = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-${if (dark) "dark" else "light"}${if (selected) "-selected" else ""}.png")
                    .writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // Tablets: the outline open beside the script on its side; upright, the drawer as on a phone.
        for ((w, h) in listOf(1280 to 800, 800 to 1280)) {
            val d = 1.5f
            ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) {
                    Surface {
                        ReaderScreen(
                            "Sample Play", state, selection = emptyList(), multiSelect = false, dark = false,
                            snackbar = SnackbarHostState(), actions = controller, onBack = {}, onReview = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-tablet-${if (w > h) "landscape" else "portrait"}-light.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // Script text at 150%, on a phone at the system's 1.3 font scale: only the script grows.
        run {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d, fontScale = 1.3f)) {
                LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalReaderTextScale provides 1.5f) {
                        Surface {
                            ReaderScreen(
                                "Sample Play", state, selection = emptyList(), multiSelect = false, dark = false,
                                snackbar = SnackbarHostState(), actions = controller, onBack = {}, onReview = {},
                            )
                        }
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-text-150-light.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // High contrast: plain surfaces, strong outlines, the character's colour as a stripe.
        for (dark in listOf(false, true)) {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT, highContrast = true)) {
                    Surface {
                        ReaderScreen(
                            "Sample Play", state, selection = listOf(lines[1].id), multiSelect = false, dark = dark,
                            snackbar = SnackbarHostState(), actions = controller, onBack = {}, onReview = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-high-contrast-${if (dark) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // Your lines masked (first letters), as in Hidden rehearsal.
        for (dark in listOf(false, true)) {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) {
                    Surface {
                        ReaderScreen(
                            "Sample Play", state, selection = emptyList(), multiSelect = false, dark = dark,
                            snackbar = SnackbarHostState(), actions = controller, onBack = {}, onReview = {},
                            myLines = tech.dukedigital.linewise.rehearsal.MaskLevel.FIRST_LETTERS,
                        )
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-hidden-${if (dark) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // Search: "late" in two lines; the first is current.
        for (dark in listOf(false, true)) {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) {
                    Surface {
                        ReaderScreen(
                            "Sample Play", state, selection = emptyList(), multiSelect = false, dark = dark,
                            snackbar = SnackbarHostState(), actions = controller, onBack = {}, onReview = {},
                            initialSearch = "late",
                        )
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-search-${if (dark) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // Paging through a multi-selection: the bar's previous and next, and the line it is on.
        run {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) {
                    Surface {
                        ReaderScreen(
                            "Sample Play", state, selection = listOf(lines[0].id, lines[2].id, lines[4].id), multiSelect = true, dark = false,
                            snackbar = SnackbarHostState(), actions = controller, onBack = {}, onReview = {},
                            // As from "Show their lines": opened on one of them, which is marked as the current line.
                            focus = lines[2].id,
                        )
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-selection-paging.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // Reading the script again after a new page order: the progress strip under the top bar.
        for (processing in listOf(false, true)) {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) {
                    Surface {
                        ReaderScreen(
                            "Sample Play", state, selection = emptyList(), multiSelect = false, dark = false,
                            snackbar = SnackbarHostState(), actions = controller, onBack = {}, onReview = {},
                            reimporting = tech.dukedigital.linewise.importer.ImportState.Running("Sample Play", if (processing) 48 else 12, 48, reimport = true, processing = processing),
                        )
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-reimporting${if (processing) "-processing" else ""}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // A section over two lines: its start marker (with Rehearse) and end marker.
        run {
            val sec = tech.dukedigital.linewise.model.Sections.between(state.doc, tech.dukedigital.linewise.model.SectionId("sec"), "The Late Bus", lines[1].id, lines[2].id)!!
            tech.dukedigital.linewise.data.SectionRepository(db, Dispatchers.Unconfined).save(id, sec)
            controller.open()
            kotlinx.coroutines.delay(200)
        }
        for (dark in listOf(false, true)) {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) {
                    Surface {
                        ReaderScreen("Sample Play", state, selection = emptyList(), multiSelect = false, dark = dark,
                            snackbar = SnackbarHostState(), actions = controller, onBack = {}, onReview = {})
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-sections-${if (dark) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // Notes and highlights: a note under a partner line and under the user's own highlighted line,
        // and marker on words of both.
        run {
            val notes = tech.dukedigital.linewise.data.AnnotationRepository(db, Dispatchers.Unconfined)
            notes.setNote(id, lines[1].id, "Big sigh before this. Cross to the window.")
            notes.setNote(id, lines[2].id, "Look at THEO, not the clock.")
            val t = lines[1].text
            var h = tech.dukedigital.linewise.model.Annotations.mark(emptyList(), lines[1].id, t, t.indexOf("bus").let { it..it + 2 }, tech.dukedigital.linewise.model.HighlightColor.YELLOW)
            h = tech.dukedigital.linewise.model.Annotations.mark(h, lines[1].id, t, t.indexOf("on").let { it until t.length }, tech.dukedigital.linewise.model.HighlightColor.PINK)
            notes.setHighlights(id, lines[1].id, h)
            val t2 = lines[2].text
            notes.setHighlights(id, lines[2].id, tech.dukedigital.linewise.model.Annotations.mark(emptyList(), lines[2].id, t2, 0..2, tech.dukedigital.linewise.model.HighlightColor.GREEN))
            kotlinx.coroutines.delay(200)
        }
        for (dark in listOf(false, true)) {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) {
                    Surface {
                        ReaderScreen("Sample Play", state, selection = emptyList(), multiSelect = false, dark = dark,
                            snackbar = SnackbarHostState(), actions = controller, onBack = {}, onReview = {})
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-notes-${if (dark) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // Reading options at phone width: every option must fit.
        for (dark in listOf(false, true)) {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (520 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) {
                    Surface { tech.dukedigital.linewise.ui.reader.ViewOptions(tech.dukedigital.linewise.rehearsal.MaskLevel.FIRST_LETTERS) {} }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "reader-view-options-${if (dark) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        scope.cancel()
    }
}
