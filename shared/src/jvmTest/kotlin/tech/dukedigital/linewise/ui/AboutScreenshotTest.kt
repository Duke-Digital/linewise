package tech.dukedigital.linewise.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.about.AboutScreen
import tech.dukedigital.linewise.ui.about.Licence
import tech.dukedigital.linewise.ui.about.LicenceText
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import kotlin.test.Test

/** About Linewise, rendered tall to shared/build/screenshots so the whole page shows. */
class AboutScreenshotTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    private fun render(name: String, height: Int, content: @androidx.compose.runtime.Composable () -> Unit) {
        val d = 2.625f
        ImageComposeScene(width = (412 * d).toInt(), height = (height * d).toInt(), density = Density(d)) {
            LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) { Surface { content() } }
        }.use { scene ->
            scene.render(0)
            File(out, "$name.png").writeBytes(scene.render(1_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test fun aboutScreen() {
        render("about", 2100) { AboutScreen(version = "0.6.0", onBack = {}) }
        render("about-licence", 915) { LicenceText("Notice", Licence.SUPERTONIC_NOTICE, onBack = {}) }
    }
}
