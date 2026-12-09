package tech.dukedigital.linewise.ui.library

import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.data.LibraryEntry
import tech.dukedigital.linewise.model.PackageScriptId
import tech.dukedigital.linewise.model.Script
import tech.dukedigital.linewise.model.ScriptFormat
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import kotlin.test.Test

/** Changing the sort shows the new first script at the top (2026-12-03: the list used to keep its old first script in view). */
class SortReorderTest {
    private object NoActions : LibraryActions {
        override fun rename(id: ScriptId, title: String) {}
        override fun setArchived(id: ScriptId, archived: Boolean) {}
        override fun delete(id: ScriptId) {}
        override fun open(entry: LibraryEntry) {}
        override fun openReview(entry: LibraryEntry) {}
        override fun openCast(entry: LibraryEntry) {}
        override fun reimport(entry: LibraryEntry) {}
    }

    @Test fun newOrderStartsAtTheTop() {
        val titles = listOf("Zebra Crossing", "Macbeth", "Annie", "Oliver!", "Grease", "Cats", "Hamlet", "Rent", "Wicked", "Pippin", "Hair", "Chicago")
        val entries = titles.mapIndexed { i, t ->
            LibraryEntry(Script(ScriptId("$i"), t, ScriptFormat.PLAY, "en-US", null, 0, PackageScriptId("p$i"), false, i.toLong(), (100 - i).toLong()), 3, 10, 0)
        }
        val sort = androidx.compose.runtime.mutableStateOf(LibrarySort.LAST_OPENED)
        val out = File("build/screenshots").apply { mkdirs() }
        val theme = ThemeSettings(ThemeMode.LIGHT)
        ImageComposeScene(412, 915, Density(1f)) {
            LinewiseTheme(theme) { Surface { LibraryScreen(entries, emptyList(), null, theme, false, {}, {}, {}, {}, NoActions, sort = sort.value, onSortChange = { sort.value = it }) } }
        }.use { scene ->
            var t = 0L
            fun frame() = scene.render(t).also { t += 16_000_000L }
            repeat(5) { frame() }
            File(out, "sort-before.png").writeBytes(frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
            fun tap(x: Float, y: Float) {
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, androidx.compose.ui.geometry.Offset(x, y)); frame()
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, androidx.compose.ui.geometry.Offset(x, y)); repeat(30) { frame() }
            }
            tap(336f, 32f)
            File(out, "sort-menu.png").writeBytes(frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
            tap(275f, 136f)
            kotlin.test.assertEquals(LibrarySort.TITLE, sort.value)
            File(out, "sort-after.png").writeBytes(frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}
