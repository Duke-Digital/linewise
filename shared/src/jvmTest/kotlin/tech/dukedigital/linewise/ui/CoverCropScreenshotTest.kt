package tech.dukedigital.linewise.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import tech.dukedigital.linewise.model.CoverCrop
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.library.CoverCropScreen
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import kotlin.test.Test

/** The cover crop screen (2026-12-05) with a made-up 4:3 photo: a sky, a stage, and a spotlit circle off centre. */
class CoverCropScreenshotTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    private fun photo(): androidx.compose.ui.graphics.ImageBitmap {
        val bmp = Bitmap().apply { allocN32Pixels(1600, 1200) }
        Canvas(bmp).apply {
            drawRect(Rect(0f, 0f, 1600f, 700f), Paint().apply { color = 0xFF3A4A7A.toInt() })
            drawRect(Rect(0f, 700f, 1600f, 1200f), Paint().apply { color = 0xFF6B3A2A.toInt() })
            drawCircle(1150f, 520f, 220f, Paint().apply { color = 0xFFF2D27A.toInt() })
            drawRect(Rect(200f, 820f, 600f, 1100f), Paint().apply { color = 0xFF9C2A3A.toInt() })
        }
        return bmp.asComposeImageBitmap()
    }

    @Test fun cropScreen() {
        val d = 2.625f
        val picture = photo()
        // A phone, and a tablet on its side (where the frame must not span the width, or the picture runs off).
        for ((name, crop, size) in listOf(
            Triple("crop-centre", CoverCrop.CENTRE, 412 to 915), Triple("crop-zoomed", CoverCrop(0.7f, 0.45f, 2f), 412 to 915),
            Triple("crop-landscape", CoverCrop.CENTRE, 960 to 600),
        )) {
            ImageComposeScene(width = (size.first * d).toInt(), height = (size.second * d).toInt(), density = Density(d)) {
                LinewiseTheme(ThemeSettings(ThemeMode.DARK)) { Surface { CoverCropScreen("The Man from Earth", picture, crop, onDone = {}, onCancel = {}) } }
            }.use { scene ->
                scene.render(0)
                File(out, "$name.png").writeBytes(scene.render(1_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
