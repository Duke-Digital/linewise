package tech.dukedigital.linewise.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.ScriptDocument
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
import tech.dukedigital.linewise.ui.source.SourceScreen
import tech.dukedigital.linewise.ui.source.SourceTarget
import tech.dukedigital.linewise.ui.source.itemsOnPage
import tech.dukedigital.linewise.ui.source.startTarget
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Renders the source view over a synthetic page whose ink sits exactly in each item's box. */
class SourceScreenshotTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    private fun sample(): ScriptDocument = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val doc = document(
            true,
            listOf(
                Row("ACT I", boldWords = -1),
                dir("(A rehearsal room. NORA sorts scripts.)", gap = 2),
                cue("NORA", "(not looking up) You’re late."),
                cue("THEO", "The bus was late. I was on"), cont("time."),
                cue("NORA", "Ten minutes to places."),
                cue("THEO", "I know it. I just don’t know it yet."),
            ),
        )
        val result = ScriptImporter(IdGenerator.sequential("i")).import(doc)
        val id = ScriptRepository(db, Dispatchers.Unconfined, IdGenerator.sequential("s")).saveImport(result, "sample.pdf")
        ScriptSession.open(id, db, Dispatchers.Unconfined).state.value.doc
    }

    /** A letter-shaped page with grey bars filling every box on it, standing in for the printed text. */
    private fun fakePage(doc: ScriptDocument, page: String, width: Int): ImageBitmap {
        val h = (width * 11f / 8.5f).toInt()
        val img = ImageBitmap(width, h)
        val c = Canvas(img)
        c.drawRect(0f, 0f, width.toFloat(), h.toFloat(), Paint().apply { color = Color.White })
        val ink = Paint().apply { color = Color(0xFF555555) }
        for ((_, b) in itemsOnPage(doc, page)) {
            c.drawRect(Offset(b.x0 / 1000f * width, b.y0 / 1000f * h).let { o -> androidx.compose.ui.geometry.Rect(o, Size((b.x1 - b.x0) / 1000f * width, (b.y1 - b.y0) / 1000f * h)) }, ink)
        }
        return img
    }

    @Test fun openingAtAnItemPicksItsPage() {
        val doc = sample()
        val theo = doc.items.map { it.item }.filterIsInstance<Item.Line>()[1]
        val t = startTarget(doc, theo.id, null)
        assertEquals(theo.import.source.first().page, t.page)
        assertEquals(SourceTarget("7", null), startTarget(doc, null, "7"))
        assertTrue(itemsOnPage(doc, t.page).any { it.first.id == theo.id })
    }

    @Test fun sourceView() {
        val doc = sample()
        val lines = doc.items.map { it.item }.filterIsInstance<Item.Line>()
        val page = lines[1].import.source.first().page
        for (dark in listOf(false, true)) for ((name, target, noFile) in listOf(
            Triple("selected", SourceTarget(page, lines[1].id), false),
            Triple("page", SourceTarget(page, null), false),
            Triple("nofile", SourceTarget(page, null), true),
        )) {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) {
                    Surface {
                        SourceScreen(
                            title = "Sample Play", doc = doc, target = target, pageIds = listOf("1", "2", "3"), noFile = noFile,
                            render = { p, w, _ -> fakePage(doc, p, w) },
                            onTarget = {}, onBack = {}, onOpenInReader = {}, onFindFile = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render(0); scene.render(500_000_000L); val img = scene.render(1_000_000_000L)
                File(out, "source-$name-${if (dark) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
