package tech.dukedigital.linewise.ui

import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.importer.PageOrder
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.source.PageOrderScreen
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import kotlin.test.Test

/** The page order screen with a gap in the printed numbers. */
class PageOrderScreenshotTest {
    @Test fun pageOrder() {
        val out = File("build/screenshots").apply { mkdirs() }
        val ids = (1..12).map { "$it" }
        // File pages 1-2 unnumbered front matter; 3-6 printed 1-4; 7-12 printed 9-14 (5-8 missing).
        val printed = (3..6).associate { "$it" to it - 2 } + (7..12).associate { "$it" to it + 2 }
        val report = PageOrder.check(ids, printed)
        for (dark in listOf(false, true)) {
            val d = 2.625f
            ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
                LinewiseTheme(ThemeSettings(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) {
                    Surface {
                        PageOrderScreen(
                            title = "A Year with Frog and Toad", fileOrder = ids, noFile = false, start = ids, report = report,
                            thumbnail = { null }, onBack = {}, onApply = {},
                        )
                    }
                }
            }.use { scene ->
                scene.render(0); val img = scene.render(1_000_000_000L)
                File(out, "page-order-${if (dark) "dark" else "light"}.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // A page large (asked 2026-12-03): a drawn stand-in for printed page 10, eighth in the order of twelve.
        val d = 2.625f
        ImageComposeScene((412 * d).toInt(), (915 * d).toInt(), Density(d)) {
            LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) {
                Surface {
                    PageOrderScreen(
                        title = "A Year with Frog and Toad", fileOrder = ids, noFile = false, start = ids, report = report,
                        thumbnail = { null }, onBack = {}, onApply = {}, page = { _, w -> fakePage(w) }, initialViewing = 7,
                    )
                }
            }
        }.use { scene ->
            scene.render(0); val img = scene.render(1_000_000_000L)
            File(out, "page-order-view-light.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    /** A page: white, with grey bars for lines of text. */
    private fun fakePage(width: Int): androidx.compose.ui.graphics.ImageBitmap {
        val h = (width * 1.29f).toInt()
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(width, h)
        val c = surface.canvas
        c.clear(0xFFFFFFFF.toInt())
        val grey = org.jetbrains.skia.Paint().apply { color = 0xFF9E9E9E.toInt() }
        var y = h * 0.08f
        var i = 0
        while (y < h * 0.9f) {
            val indent = if (i % 4 == 0) 0.35f else 0.12f
            c.drawRect(org.jetbrains.skia.Rect.makeXYWH(width * indent, y, width * (0.88f - indent) * (0.6f + (i * 37 % 40) / 100f), h * 0.012f), grey)
            y += h * 0.03f; i++
        }
        return surface.makeImageSnapshot().toComposeImageBitmap()
    }
}