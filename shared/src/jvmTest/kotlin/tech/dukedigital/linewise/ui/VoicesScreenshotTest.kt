package tech.dukedigital.linewise.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import tech.dukedigital.linewise.ui.voices.VoicesScreen
import tech.dukedigital.linewise.voices.ModelDisk
import tech.dukedigital.linewise.voices.ModelDownloader
import tech.dukedigital.linewise.voices.ModelHttp
import tech.dukedigital.linewise.voices.ModelState
import tech.dukedigital.linewise.voices.VoiceModels
import java.io.File
import kotlin.test.Test

/** The Voices screen in each download state, rendered to shared/build/screenshots. */
class VoicesScreenshotTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    private fun render(name: String, theme: ThemeSettings, content: @androidx.compose.runtime.Composable () -> Unit) {
        val d = 2.625f
        ImageComposeScene(width = (412 * d).toInt(), height = (915 * d).toInt(), density = Density(d)) {
            LinewiseTheme(theme) { Surface { content() } }
        }.use { scene ->
            scene.render(0)
            File(out, "$name.png").writeBytes(scene.render(1_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    private object NoHttp : ModelHttp {
        override suspend fun get(url: String, from: Long, onStatus: (Int) -> Unit, onBytes: suspend (ByteArray, Int) -> Unit) = 0
    }

    private object NoDisk : ModelDisk {
        override fun stagedSize(name: String) = 0L
        override fun append(name: String, bytes: ByteArray, count: Int) {}
        override fun clearStaged(name: String) {}
        override fun stagedSha256(name: String) = ""
        override fun install() {}
        override fun installed() = false
        override fun installedBytes() = 0L
        override fun removeStaging() {}
        override fun removeInstalled() {}
        override fun freeBytes() = Long.MAX_VALUE
    }

    @Test fun voicesScreenStates() {
        val light = ThemeSettings(ThemeMode.LIGHT)
        val dark = ThemeSettings(ThemeMode.DARK)
        val total = VoiceModels.SUPERTONIC.totalBytes
        val states = listOf(
            "not-installed" to ModelState.NotInstalled,
            "downloading" to ModelState.Downloading(48_200_000, total),
            "paused" to ModelState.Paused(48_200_000, total),
            "failed-network" to ModelState.Failed(ModelState.Reason.NETWORK, 92_000_000, total),
            "failed-wrong-file" to ModelState.Failed(ModelState.Reason.WRONG_FILE, 0, total),
            "installed" to ModelState.Installed(145_315_000),
        )
        for ((name, state) in states) for ((t, theme) in listOf("light" to light, "dark" to dark)) {
            val model = ModelDownloader(VoiceModels.SUPERTONIC, NoHttp, NoDisk, CoroutineScope(Dispatchers.Unconfined), preview = state)
            val stored = if (state is ModelState.Installed) listOf("The Man From Earth" to 12_400_000L, "A Sample Play" to 430_000L) else emptyList()
            render("voices-$name-$t", theme) { VoicesScreen(model, onBack = {}, onMeteredNetwork = { false }, onLoadFromFile = {}, stored = stored) }
        }
        render("appearance-sheet-voices-dark", dark) {
            tech.dukedigital.linewise.ui.theme.AppearanceContent(dark, dynamicColorAvailable = true, onChange = {}, modifier = Modifier.padding(top = 24.dp), onOpenVoices = {})
        }
        // As it first opens in the app: every section folded (2026-12-05), with all the entry rows.
        render("appearance-sheet-folded-light", light) {
            androidx.compose.runtime.CompositionLocalProvider(tech.dukedigital.linewise.ui.theme.LocalSectionFolds provides tech.dukedigital.linewise.ui.theme.SectionFolds(emptySet()) { _, _ -> }) {
                tech.dukedigital.linewise.ui.theme.AppearanceContent(light, dynamicColorAvailable = true, onChange = {}, modifier = Modifier.padding(top = 24.dp), onOpenVoices = {}, onOpenAbout = {}, onBackUp = {}, onRestore = {})
            }
        }
    }
}
