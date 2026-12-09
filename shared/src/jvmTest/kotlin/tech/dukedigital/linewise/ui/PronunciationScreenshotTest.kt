package tech.dukedigital.linewise.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import tech.dukedigital.linewise.ui.voices.PronunciationScreen
import tech.dukedigital.linewise.voices.Pronunciation
import java.io.File
import kotlin.test.Test

/** The pronunciation list, rendered to shared/build/screenshots. */
class PronunciationScreenshotTest {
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

    @Test fun pronunciationScreen() {
        val entries = listOf(Pronunciation("Jekyll", "jeck-ul"), Pronunciation("Utterson", "ut-er-son"))
        val suggestions = listOf("Lucy", "Hyde", "Emma", "Danvers", "Beaconsfield", "Stride", "Soho", "Carew")
        for ((name, theme) in listOf("pron-light" to ThemeSettings(ThemeMode.LIGHT), "pron-dark" to ThemeSettings(ThemeMode.DARK))) {
            render(name, theme) {
                PronunciationScreen("Jekyll & Hyde", entries, suggestions, onSave = { _, _ -> }, onRemove = {}, onHear = {}, onBack = {})
            }
        }
        render("pron-guide", ThemeSettings(ThemeMode.LIGHT)) { tech.dukedigital.linewise.ui.voices.RespellGuideContent() }
        render("pron-empty-off", ThemeSettings(ThemeMode.LIGHT)) {
            PronunciationScreen("Jekyll & Hyde", emptyList(), suggestions, onSave = { _, _ -> }, onRemove = {}, onHear = {}, onBack = {})
        }
    }
}
