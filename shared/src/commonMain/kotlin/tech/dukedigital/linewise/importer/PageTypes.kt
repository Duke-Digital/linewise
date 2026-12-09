package tech.dukedigital.linewise.importer

import kotlin.math.abs

/**
 * Page typing from the page image: sheet music, and two-up spreads to split.
 * Shared over greyscale pixels, like [PageImage], so the iOS build can reuse it.
 */
object PageTypes {
    /** Width the page is shrunk to before looking for staff lines. Staff lines stay a pixel or two thick. */
    private const val WORK_WIDTH = 850

    /** What the staff-line search found on one page. */
    data class Staves(
        /** Long horizontal rules: staff lines, plus any ruled lines or underlines. */
        val lines: Int,
        /** Groups of five evenly spaced rules. */
        val staves: Int,
    )

    /**
     * Finds staff lines on a page. The page should be normalised ([PageImage.normalise]) and straightened, since
     * a tilted staff line spreads over many rows. A rule is a run of rows with enough ink in long horizontal
     * runs; five rules with nearly the same spacing make a staff.
     */
    fun staves(img: GrayImage): Staves {
        val g = shrinkToWidth(img, WORK_WIDTH)
        val w = g.width
        val minRun = (w * 0.07f).toInt()
        val minRow = w * 0.14f
        // Rows whose ink in long horizontal runs is at least minRow wide.
        val ruled = BooleanArray(g.height) { y ->
            var inRuns = 0
            var run = 0
            for (x in 0..w) {
                if (x < w && (g.pixels[y * w + x].toInt() and 0xFF) < 170) run++
                else { if (run >= minRun) inRuns += run; run = 0 }
            }
            inRuns >= minRow
        }
        // Each block of consecutive ruled rows is one rule; a thick block (a bar or a box) is not a staff line.
        val centres = mutableListOf<Float>()
        var start = -1
        for (y in 0..g.height) {
            val r = y < g.height && ruled[y]
            if (r && start < 0) start = y
            if (!r && start >= 0) {
                if (y - start <= 4) centres += (start + y - 1) / 2f
                start = -1
            }
        }
        return Staves(centres.size, countStaves(centres, g.height))
    }

    /**
     * [staves] for a page tilted by [skew] degrees (from [PageImage.skewDegrees]): shrunk first, then
     * straightened, which is quick at the working size.
     */
    fun staves(img: GrayImage, skew: Float): Staves = staves(level(shrinkToWidth(img, WORK_WIDTH), skew))

    /**
     * Levels rows tilted by [skew] degrees by shifting each column up or down (a shear). For the few degrees a
     * scan is tilted this matches a rotation to well under a pixel at the working size, and is far quicker.
     */
    private fun level(img: GrayImage, skew: Float): GrayImage {
        if (abs(skew) < 0.01f) return img
        val t = kotlin.math.tan(skew * kotlin.math.PI / 180)
        val w = img.width; val h = img.height
        val out = ByteArray(w * h) { -1 }
        for (x in 0 until w) {
            // Rows fall to the right by t per pixel when skew is positive: lift the column by that much.
            val dy = ((x - w / 2) * t).toInt()
            for (y in maxOf(0, -dy) until minOf(h, h - dy)) out[y * w + x] = img.pixels[(y + dy) * w + x]
        }
        return GrayImage(w, h, out)
    }

    /** Groups of five rules, each gap within 25% of the group's mean gap, and gaps of a plausible staff size. */
    private fun countStaves(centres: List<Float>, height: Int): Int {
        val minGap = height * 0.003f
        val maxGap = height * 0.03f
        var n = 0
        var i = 0
        while (i + 4 < centres.size) {
            val gaps = (0 until 4).map { centres[i + it + 1] - centres[i + it] }
            val mean = gaps.average().toFloat()
            if (mean in minGap..maxGap && gaps.all { abs(it - mean) <= mean * 0.25f }) { n++; i += 5 } else i++
        }
        return n
    }

    /**
     * Sheet music: at least [MIN_STAVES] staves. A script page with a short musical cue printed in it has one or
     * two at most; a vocal score page has three or more, even with lyrics and text between the staves.
     */
    fun isMusic(s: Staves): Boolean = s.staves >= MIN_STAVES

    const val MIN_STAVES = 3

    /** A landscape page this much wider than tall is taken for two portrait pages scanned side by side. */
    const val SPREAD_ASPECT = 1.2f

    /** Two-up spreads: two script pages scanned side by side on one landscape page. */
    fun isSpread(aspect: Float): Boolean = aspect > SPREAD_ASPECT

    /**
     * The page as the importer reads it: the whole page with side "", or for a spread its left and right halves
     * ("L", "R"), cut at the gutter. The gutter is the emptiest column band in the middle fifth of the page, so a
     * spread scanned a little off-centre still splits between its pages.
     */
    fun halves(aspect: Float, img: GrayImage): List<Pair<String, GrayImage>> {
        if (!isSpread(aspect)) return listOf("" to img)
        val cut = gutter(img)
        return listOf("L" to crop(img, 0, cut), "R" to crop(img, cut, img.width))
    }

    /** The x where a spread is cut, in pixels of [img]. */
    fun gutter(img: GrayImage): Int {
        val w = img.width
        val from = (w * 0.4f).toInt(); val to = (w * 0.6f).toInt()
        val step = maxOf(1, img.height / 400)
        val ink = IntArray(to - from) { i ->
            var n = 0
            var y = 0
            while (y < img.height) { if (img[from + i, y] < PageImage.INK) n++; y += step }
            n
        }
        // Smooth over a band about 1% of the width, then take the emptiest band; ties go to the centre.
        val band = maxOf(1, w / 100)
        var best = w / 2; var bestInk = Int.MAX_VALUE
        for (i in ink.indices) {
            var s = 0
            for (j in maxOf(0, i - band)..minOf(ink.size - 1, i + band)) s += ink[j]
            val x = from + i
            if (s < bestInk || (s == bestInk && abs(x - w / 2) < abs(best - w / 2))) { bestInk = s; best = x }
        }
        return best
    }

    /**
     * A text-layer page that is a two-up spread, split into its halves at [cut] (a fraction of the width, from
     * [gutter]), so it reads like a split scan. Each word goes to the half its centre is in.
     */
    fun splitWords(page: PageWords, cut: Float): List<PageWords> {
        val c = cut * 1000f
        fun half(side: String, keep: (Word) -> Boolean, x0: Float, width: Float) = page.copy(
            id = page.id + side,
            aspect = page.aspect * width / 1000f,
            words = page.words.filter(keep).map { w -> w.copy(x0 = (w.x0 - x0) * 1000f / width, x1 = (w.x1 - x0) * 1000f / width) },
        ).let { if (it.words.isEmpty() && it.kind == PageKind.TEXT) it.copy(kind = PageKind.BLANK) else it }
        return listOf(half("L", { it.cx < c }, 0f, c), half("R", { it.cx >= c }, c, 1000f - c))
    }

    /** Columns [x0, x1) of [img]. */
    fun crop(img: GrayImage, x0: Int, x1: Int): GrayImage {
        val w = x1 - x0
        val out = ByteArray(w * img.height)
        for (y in 0 until img.height) img.pixels.copyInto(out, y * w, y * img.width + x0, y * img.width + x1)
        return GrayImage(w, img.height, out)
    }

    /**
     * Shrinks by a whole factor to about [width] wide. Each output pixel is the mean of its block's average and
     * darkest pixel, so a one-pixel staff line still reads as ink. One pass over the source rows.
     */
    private fun shrinkToWidth(img: GrayImage, width: Int): GrayImage {
        val k = (img.width + width / 2) / width
        if (k <= 1) return img
        val ow = img.width / k; val oh = img.height / k
        val src = img.pixels; val sw = img.width
        val out = ByteArray(ow * oh)
        val sum = IntArray(ow); val min = IntArray(ow)
        for (oy in 0 until oh) {
            sum.fill(0); min.fill(255)
            for (j in 0 until k) {
                var i = (oy * k + j) * sw
                for (ox in 0 until ow) {
                    var s = 0; var m = min[ox]
                    for (d in 0 until k) {
                        val v = src[i++].toInt() and 0xFF
                        s += v; if (v < m) m = v
                    }
                    sum[ox] += s; min[ox] = m
                }
            }
            val n = k * k
            for (ox in 0 until ow) out[oy * ow + ox] = ((sum[ox] / n + min[ox]) / 2).toByte()
        }
        return GrayImage(ow, oh, out)
    }
}
