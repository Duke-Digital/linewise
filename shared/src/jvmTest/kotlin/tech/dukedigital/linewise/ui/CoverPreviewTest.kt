package tech.dukedigital.linewise.ui

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Path
import org.jetbrains.skia.Surface
import org.jetbrains.skia.TextLine
import tech.dukedigital.linewise.ui.theme.CoverDesign
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A preview of the generated cover (the phone draws it in CoverArt with Android's canvas from the same numbers), so
 * its look can be checked without a phone. Word wrapping here is a simple greedy fit, close to StaticLayout's.
 */
class CoverPreviewTest {
    private val out = File("build/screenshots").apply { mkdirs() }

    @Test fun covers() {
        val titles = listOf("The Man From Earth", "Jekyll & Hyde", "Meredith Willson’s The Music Man", "White Christmas the Musical Script", "Frog and Toad")
        for (t in titles) File(out, "cover-" + t.lowercase().replace(Regex("[^a-z]+"), "-").trim('-') + ".png").writeBytes(render(t))
        // The colour is fixed by the title, whatever its case or spacing.
        assertEquals(CoverDesign.colour("The Music Man"), CoverDesign.colour("  the music man "))
    }

    private fun render(title: String): ByteArray {
        val s = CoverDesign.SIZE; val f = s.toFloat()
        val surface = Surface.makeRasterN32Premul(s, s)
        val c: Canvas = surface.canvas
        val base = CoverDesign.colour(title)
        val top = CoverDesign.lighter(base, CoverDesign.GRADIENT_LIFT)
        // The diagonal gradient, as anti-diagonal strokes (the phone uses a LinearGradient shader).
        fun mix(t: Float): Int {
            fun ch(sh: Int) = (((top shr sh) and 0xFF) * (1 - t) + ((base shr sh) and 0xFF) * t).toInt()
            return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        for (k in 0..2 * s) {
            val p = Paint().apply { color = mix(k / (2f * s)); strokeWidth = 2f }
            c.drawLine(k.toFloat(), 0f, 0f, k.toFloat(), p)
        }
        val m = CoverDesign.MARGIN * f
        val scale = CoverDesign.MARK * f / CoverDesign.MARK_EXTENT
        c.save(); c.translate(m - CoverDesign.MARK_LEFT * scale, m - CoverDesign.MARK_TOP * scale); c.scale(scale, scale)
        for ((d, a) in CoverDesign.markPaths) c.drawPath(Path.makeFromSVGString(d), Paint().apply { color = org.jetbrains.skia.Color.WHITE; alpha = (a * 255).toInt(); isAntiAlias = true })
        c.restore()
        val width = f - 2 * m
        val room = f - 2 * m - CoverDesign.MARK * f - m
        val face = FontMgr.default.matchFamilyStyle(null, FontStyle.BOLD)
        var size = CoverDesign.TITLE_MAX * f
        var lines: List<String>
        while (true) {
            val font = Font(face, size)
            lines = wrap(title, font, width)
            if ((lines.size <= CoverDesign.TITLE_MAX_LINES && lines.size * size * 1.2f <= room) || size <= CoverDesign.TITLE_MIN * f) break
            size *= 0.92f
        }
        val font = Font(face, size)
        val lineH = size * 1.2f
        var y = f - m - lineH * lines.size + size
        val white = Paint().apply { color = org.jetbrains.skia.Color.WHITE; isAntiAlias = true }
        for (l in lines) { c.drawTextLine(TextLine.make(l, font), m, y, white); y += lineH }
        return surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    private fun wrap(text: String, font: Font, width: Float): List<String> {
        val lines = mutableListOf<String>(); var cur = ""
        for (w in text.split(" ")) {
            val next = if (cur.isEmpty()) w else "$cur $w"
            if (cur.isNotEmpty() && TextLine.make(next, font).width > width) { lines += cur; cur = w } else cur = next
        }
        if (cur.isNotEmpty()) lines += cur
        return lines
    }
}
