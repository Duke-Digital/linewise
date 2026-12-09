package tech.dukedigital.linewise.importer

import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageTypesTest {
    private val w = 1275
    private val h = 1650

    private fun blank(width: Int = w) = ByteArray(width * h) { -1 }

    /** Staves of five 2-px lines, 14 px apart, tilted by [degrees]; with a few note heads between them. */
    private fun score(staves: Int, degrees: Double = 0.0): GrayImage {
        val img = blank()
        val t = tan(degrees * PI / 180)
        for (s in 0 until staves) {
            val top = 120 + s * 150
            for (l in 0 until 5) for (x in 100 until w - 100) {
                val y = (top + l * 14 + (x - w / 2) * t).toInt()
                for (dy in 0 until 2) if (y + dy in 0 until h) img[(y + dy) * w + x] = 0
            }
            for (n in 0 until 20) {
                val cx = 150 + n * 50; val cy = top + (n % 9) * 7
                for (dy in -5..5) for (dx in -7..7) img[(cy + dy) * w + cx + dx] = 0
            }
        }
        return GrayImage(w, h, img)
    }

    /** Rows of word-sized blocks, like a script page, with an underlined heading and a ruled header line. */
    private fun script(): GrayImage {
        val img = blank()
        for (x in 100 until w - 100) for (dy in 0 until 2) img[(60 + dy) * w + x] = 0 // running header rule
        for (row in 0 until 45) {
            val y0 = 100 + row * 33
            for (x in 150 until w - 150) {
                if ((x / 40 + row) % 7 == 6) continue
                for (dy in 0 until 14) img[(y0 + dy) * w + x] = 0
            }
        }
        for (x in 500 until 800) for (dy in 0 until 2) img[(1600 + dy) * w + x] = 0 // underlined title
        return GrayImage(w, h, img)
    }

    @Test fun scorePagesAreMusic() {
        val s = PageTypes.staves(score(8))
        assertEquals(8, s.staves)
        assertTrue(PageTypes.isMusic(s))
    }

    @Test fun tiltedScoreIsMusicOnceStraightened() {
        val tilted = score(8, degrees = 1.5)
        val skew = PageImage.skewDegrees(tilted)
        assertTrue(PageTypes.isMusic(PageTypes.staves(tilted, skew)), "skew $skew")
    }

    @Test fun scriptPagesAndAShortMusicalCueAreNotMusic() {
        assertFalse(PageTypes.isMusic(PageTypes.staves(script())))
        // A script page with one or two staves of a musical cue printed in it stays a script page.
        assertFalse(PageTypes.isMusic(PageTypes.staves(score(2))))
    }

    @Test fun onlyLandscapePagesAreSpreads() {
        assertFalse(PageTypes.isSpread(612f / 792f))
        assertFalse(PageTypes.isSpread(1.1f))
        assertTrue(PageTypes.isSpread(1224f / 792f))
    }

    @Test fun spreadsAreCutAtTheGutterEvenOffCentre() {
        // Two pages of text side by side; the gap between them is left of centre.
        val sw = 2000
        val img = blank(sw)
        for (y in 100 until h - 100 step 30) for (dy in 0 until 12) {
            for (x in 80 until 880) img[(y + dy) * sw + x] = 0
            for (x in 980 until 1900) img[(y + dy) * sw + x] = 0
        }
        val g = GrayImage(sw, h, img)
        val cut = PageTypes.gutter(g)
        assertTrue(cut in 880..980, "cut at $cut")
        val halves = PageTypes.halves(sw.toFloat() / h, g)
        assertEquals(listOf("L", "R"), halves.map { it.first })
        assertEquals(sw, halves.sumOf { it.second.width })
        assertEquals(listOf("" ), PageTypes.halves(0.77f, script()).map { it.first })
    }

    @Test fun textLayerSpreadsSplitTheirWords() {
        val page = PageWords("4", 3, PageKind.TEXT, 1.5f, listOf(
            Word("LEFT", 100f, 100f, 200f, 120f),
            Word("RIGHT", 600f, 100f, 700f, 120f),
        ))
        val (l, r) = PageTypes.splitWords(page, 0.5f)
        assertEquals("4L", l.id); assertEquals("4R", r.id)
        assertEquals(3, l.fileIndex); assertEquals(3, r.fileIndex)
        assertEquals(0.75f, l.aspect, 0.001f)
        assertEquals(listOf("LEFT"), l.words.map { it.text })
        assertEquals(200f, l.words[0].x0, 0.01f)
        assertEquals(200f, r.words[0].x0, 0.01f)
        assertEquals(400f, r.words[0].x1, 0.01f)
    }
}
