package tech.dukedigital.linewise.importer

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PageImageTest {
    /**
     * A page of fake text: rows of word-sized ink bars with gaps, tilted by [degrees] (positive falls to the
     * right), drawn directly rather than with [PageImage.rotate] so the angle convention is tested on its own.
     */
    private fun page(degrees: Double, ink: Int = 0, paper: Int = 255, w: Int = 1200, h: Int = 1600): GrayImage {
        val img = ByteArray(w * h) { paper.toByte() }
        val t = tan(degrees * PI / 180)
        for (row in 0 until 40) {
            val base = 150 + row * 32
            for (x in 120 until w - 120) {
                if ((x / 37 + row) % 6 == 5) continue // word gaps
                val y = (base + (x - w / 2) * t).toInt()
                for (dy in 0 until 12) if (y + dy in 0 until h) img[(y + dy) * w + x] = ink.toByte()
            }
        }
        return GrayImage(w, h, img)
    }

    @Test fun levelPageHasNoSkew() {
        assertEquals(0f, PageImage.skewDegrees(page(0.0)), 0.06f)
    }

    @Test fun skewIsFoundInBothDirections() {
        for (deg in listOf(-3.2, -1.0, 0.7, 2.5, 4.4)) {
            val found = PageImage.skewDegrees(page(deg))
            assertEquals(deg.toFloat(), found, 0.1f, "tilted $deg, found $found")
        }
    }

    @Test fun rotatingByMinusTheSkewStraightensThePage() {
        val tilted = page(2.0)
        val straight = PageImage.rotate(tilted, -PageImage.skewDegrees(tilted))
        assertEquals(0f, PageImage.skewDegrees(straight), 0.1f)
        assertEquals(tilted.width, straight.width)
        assertEquals(tilted.height, straight.height)
    }

    @Test fun rotationFillsCornersWithPaper() {
        val r = PageImage.rotate(GrayImage(100, 100, ByteArray(100 * 100) { 0 }), 10f)
        assertEquals(255, r[0, 0])
        assertEquals(0, r[50, 50])
    }

    @Test fun normaliseStretchesGreyPhotocopyToBlackOnWhite() {
        val grey = page(0.0, ink = 140, paper = 215)
        val clean = PageImage.normalise(grey)
        assertEquals(255, clean[5, 5])
        assertEquals(0, clean[600, 155])
        assertTrue(PageImage.inkFraction(grey) < 0.01f) // pale ink is not ink until the levels are stretched
        assertTrue(PageImage.inkFraction(clean) > 0.1f)
    }

    @Test fun normaliseLeavesABlankPageAlone() {
        val noise = GrayImage(200, 200, ByteArray(200 * 200) { (240 + it % 7).toByte() })
        assertTrue(PageImage.normalise(noise) === noise)
        assertTrue(PageImage.inkFraction(PageImage.normalise(noise)) < 0.001f)
    }

    @Test fun darkBarsAreInvertedButRulesAreNot() {
        val w = 1000; val h = 1400
        val px = ByteArray(w * h) { -1 }
        fun fill(x0: Int, y0: Int, x1: Int, y1: Int, v: Int) { for (y in y0 until y1) for (x in x0 until x1) px[y * w + x] = v.toByte() }
        fill(0, 100, w, 103, 0)        // a ruled line, 3 px
        fill(20, 400, 980, 440, 0)     // a heading bar, 40 px
        fill(100, 412, 300, 428, 255)  // white text inside it
        val out = PageImage.invertDarkBands(GrayImage(w, h, px))
        assertEquals(0, out[500, 101])   // rule untouched
        assertEquals(255, out[500, 405]) // bar now paper
        assertEquals(0, out[200, 420])   // its text now ink
    }

    @Test fun textPagesHaveNoBars() {
        // Lines of letter-like strokes: about a quarter ink across the line, like real print.
        val w = 1000; val h = 1400
        val px = ByteArray(w * h) { -1 }
        for (row in 0 until 30) for (y in 100 + row * 40 until 120 + row * 40) for (x in 50 until 950) if (x % 4 == 0) px[y * w + x] = 0
        val p = GrayImage(w, h, px)
        assertTrue(PageImage.invertDarkBands(p) === p)
    }

    @Test fun blankPageReportsNoSkew() {
        assertEquals(0f, PageImage.skewDegrees(GrayImage.blank(800, 1000)))
    }

    @Test fun downsampleKeepsProportions() {
        val d = PageImage.downsample(GrayImage.blank(2400, 3200), 1000)
        assertTrue(maxOf(d.width, d.height) <= 1000)
        assertTrue(abs(d.width.toFloat() / d.height - 0.75f) < 0.01f)
    }
}

class OcrWordsTest {
    @Test fun boxesMapToThePageSpace() {
        val words = OcrWords.words(
            listOf(OcrElement("FROG", 100f, 200f, 300f, 240f, 0.9f), OcrElement(" Toad. ", 350f, 200f, 500f, 240f)),
            imageWidth = 1000, imageHeight = 2000,
        )
        assertEquals(listOf("FROG", "Toad."), words.map { it.text })
        val f = words[0]
        assertEquals(100f, f.x0); assertEquals(300f, f.x1); assertEquals(100f, f.y0); assertEquals(120f, f.y1)
        assertEquals(90f, f.conf, 0.01f)
        assertEquals(100f, words[1].conf)
        assertEquals(null, f.bold) // OCR knows no styles
    }

    @Test fun strayVietnameseMarksArePlainLetters() {
        assertEquals("LADY", OcrWords.plainLetters("LẠDY"))
        assertEquals("frog", OcrWords.plainLetters("frọg"))
        assertEquals("JOSÉ", OcrWords.plainLetters("JOSÉ"))
    }

    @Test fun emptyAndDegenerateElementsAreDropped() {
        val words = OcrWords.words(
            listOf(OcrElement("  ", 0f, 0f, 10f, 10f), OcrElement("x", 10f, 10f, 10f, 20f), OcrElement("ok", -5f, 0f, 20f, 1200f)),
            imageWidth = 100, imageHeight = 1000,
        )
        assertEquals(listOf("ok"), words.map { it.text })
        assertEquals(0f, words[0].x0); assertEquals(1000f, words[0].y1)
    }
}
