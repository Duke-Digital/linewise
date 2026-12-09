package tech.dukedigital.linewise.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import tech.dukedigital.linewise.importer.PageOrder
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.source.PageOrderScreen
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** Dragging a page by its handle past its neighbours reorders the pages. */
class PageDragTest {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test fun dragPastNeighbours() = run(false, false, 0)
    @Test fun reducedMotion() = run(true, false, 0)
    @Test fun withThumbnails() = run(false, true, 0)
    @Test fun scrolledDown() = run(false, true, 150)
    @Test fun reducedScrolled() = run(true, true, 150)
    /** As on the phone: the pages arrive after the first frame (the file is read first). */
    @Test fun pagesArriveLate() = run(false, true, 0, late = true)

    @OptIn(ExperimentalComposeUiApi::class)
    private fun run(reduce: Boolean, thumbs: Boolean, scrollFirst: Int, late: Boolean = false) {
        val loaded = androidx.compose.runtime.mutableStateOf(!late)
        val ids = (1..12).map { "$it" }
        val printed = (3..6).associate { "$it" to it - 2 } + (7..12).associate { "$it" to it + 2 }
        val report = PageOrder.check(ids, printed)
        var applied: List<String>? = null
        val d = 1f
        ImageComposeScene(412, 915, Density(d)) {
          androidx.compose.runtime.CompositionLocalProvider(LocalReduceMotion provides reduce) {
            LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) {
                Surface {
                    PageOrderScreen(
                        title = "T", fileOrder = if (loaded.value) ids else null, noFile = false, start = if (loaded.value) ids else null, report = report,
                        thumbnail = { if (thumbs) androidx.compose.ui.graphics.ImageBitmap(180, 233) else null }, onBack = {}, onApply = { applied = it },
                    )
                }
            }
          }
        }.use { scene ->
            var t = 0L
            fun frame() { t += 16_000_000L; scene.render(t) }
            frame(); frame()
            loaded.value = true; frame(); frame()
            if (scrollFirst > 0) {
                var q = Offset(200f, 600f)
                scene.sendPointerEvent(PointerEventType.Press, q); frame()
                repeat(scrollFirst / 10) { q = Offset(200f, q.y - 10f); scene.sendPointerEvent(PointerEventType.Move, q); frame() }
                scene.sendPointerEvent(PointerEventType.Release, q); repeat(60) { frame() }
            }
            // Handle of the first row: right edge, middle of the first row (top bar ~64, row ~79 tall).
            var p = Offset(388f, 64f + 40f)
            scene.sendPointerEvent(PointerEventType.Press, p)
            frame()
            repeat(40) {
                p = Offset(p.x, p.y + 5f)
                scene.sendPointerEvent(PointerEventType.Move, p)
                frame()
            }
            scene.sendPointerEvent(PointerEventType.Release, p)
            repeat(30) { frame() }
            // Tap "Use this order" (bottom right).
            scene.sendPointerEvent(PointerEventType.Press, Offset(320f, 880f)); frame()
            scene.sendPointerEvent(PointerEventType.Release, Offset(320f, 880f)); frame()
        }
        println("applied = $applied")
        assertEquals(true, applied != null && applied != ids)
    }
}
