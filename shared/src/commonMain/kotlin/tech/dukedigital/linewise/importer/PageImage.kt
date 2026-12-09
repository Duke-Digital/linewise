package tech.dukedigital.linewise.importer

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/** A greyscale image, one byte per pixel, 0 black to 255 white, row by row. */
class GrayImage(val width: Int, val height: Int, val pixels: ByteArray) {
    init { require(pixels.size == width * height) { "Expected ${width * height} pixels, got ${pixels.size}" } }

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x].toInt() and 0xFF

    companion object {
        fun blank(width: Int, height: Int) = GrayImage(width, height, ByteArray(width * height) { -1 })
    }
}

/**
 * Clean-up for scanned pages before OCR: contrast stretching and deskewing.
 * Shared so the iOS build can use it too; the platform only renders pages and runs the recogniser.
 */
object PageImage {
    /** Pixels darker than this count as ink once the contrast is stretched. */
    const val INK = 128

    /**
     * Stretches the levels so the paper is white and the darkest ink is black. Photocopies are often grey on grey.
     * The paper level is the median, since most of a script page is paper. A page with almost no contrast is
     * returned unchanged, so noise on a blank page is not amplified into speckles.
     */
    fun normalise(img: GrayImage): GrayImage {
        val hist = histogram(img)
        val black = percentile(hist, img.pixels.size, 0.005)
        val white = percentile(hist, img.pixels.size, 0.5)
        if (white - black < 40) return img
        val lut = ByteArray(256) { v -> (((v - black) * 255f / (white - black)).roundToInt().coerceIn(0, 255)).toByte() }
        return GrayImage(img.width, img.height, ByteArray(img.pixels.size) { lut[img.pixels[it].toInt() and 0xFF] })
    }

    /**
     * Inverts solid dark bars, so text printed white on black (song headings in many librettos) reads as black on
     * white, which OCR handles far better. A bar is a run of rows that are mostly ink, at least [minHeightFraction]
     * of the page tall (so ruled lines are left alone), inverted across the columns where it is solid.
     * Returns the image unchanged when there are no bars.
     */
    fun invertDarkBands(img: GrayImage, minHeightFraction: Float = 0.006f, maxHeightFraction: Float = 0.08f): GrayImage {
        val w = img.width; val h = img.height
        val rowInk = IntArray(h) { y -> var n = 0; for (x in 0 until w) if (img[x, y] < INK) n++; n }
        val bands = mutableListOf<IntRange>()
        var start = -1; var gap = 0
        for (y in 0..h) {
            val dark = y < h && rowInk[y] >= w * 0.45f
            if (dark) { if (start < 0) start = y; gap = 0 }
            else if (start >= 0) {
                // Tolerate a row or two of lighter pixels inside a bar (dither, scan noise).
                if (++gap > 2 || y == h) { bands += start until y - gap + 1; start = -1; gap = 0 }
            }
        }
        val minH = maxOf(6, (h * minHeightFraction).toInt()); val maxH = (h * maxHeightFraction).toInt()
        val bars = bands.filter { it.count() in minH..maxH }
        if (bars.isEmpty()) return img
        val out = img.pixels.copyOf()
        for (band in bars) {
            // Columns where the bar is solid: most rows in the band are ink there.
            val solid = BooleanArray(w) { x -> var n = 0; for (y in band) if (img[x, y] < INK) n++; n >= band.count() * 0.5f }
            val x0 = solid.indexOfFirst { it }; val x1 = solid.indexOfLast { it }
            if (x0 < 0 || x1 - x0 < w * 0.3f) continue
            // Inverted, with light speckle (the bar's dot shading) dropped to paper.
            for (y in band) {
                // A row only partly dark across the bar (its slightly tilted edge, or a scanner streak) would
                // invert into a dark rule touching the text.
                var spanInk = 0
                for (x in x0..x1) if (img[x, y] < INK) spanInk++
                val lightRow = spanInk < (x1 - x0 + 1) * 0.75f
                for (x in x0..x1) {
                    val v = 255 - img[x, y]
                    out[y * w + x] = (if (lightRow || v > 150) 255 else v).toByte()
                }
            }
            // The bar's soft edges sit just outside the band and would stay as heavy rules touching the text.
            for (dy in 1..10) for (y in listOf(band.first - dy, band.last + dy)) {
                if (y !in 0 until h || rowInk[y] < w * 0.08f) continue
                for (x in x0..x1) out[y * w + x] = -1
            }
        }
        return GrayImage(w, h, out)
    }

    /** Share of pixels that are ink, after [normalise]. Used to skip blank pages without running OCR. */
    fun inkFraction(img: GrayImage): Float {
        var n = 0
        for (b in img.pixels) if ((b.toInt() and 0xFF) < INK) n++
        return n.toFloat() / img.pixels.size
    }

    /**
     * The angle, in degrees, at which text rows run across the page: positive when they fall to the right.
     * Each candidate angle projects the ink onto the rows' normal; at the true angle the rows stack into tall,
     * narrow peaks, which maximises the sum of squared row counts. A coarse search is refined around the best.
     */
    fun skewDegrees(img: GrayImage, maxDegrees: Float = 5f): Float {
        val small = downsample(img, 1000)
        val xs = ArrayList<Int>()
        val ys = ArrayList<Int>()
        for (y in 0 until small.height) for (x in 0 until small.width) if (small[x, y] < INK) { xs += x; ys += y }
        if (xs.size < 200) return 0f
        fun score(deg: Float): Double {
            val a = deg * PI / 180
            val s = sin(a); val c = cos(a)
            val pad = (small.width * abs(s)).toInt() + 2
            val bins = IntArray(small.height + 2 * pad + 2)
            for (i in xs.indices) {
                val r = (ys[i] * c - xs[i] * s).roundToInt() + pad
                if (r in bins.indices) bins[r]++
            }
            var sum = 0.0
            for (b in bins) sum += b.toDouble() * b
            return sum
        }
        fun best(from: Float, to: Float, step: Float): Float {
            val n = ((to - from) / step).roundToInt()
            // Smallest angles first, so on a tie an unskewed page stays at 0.
            return (0..n).map { from + it * step }.sortedBy { abs(it) }.maxBy { score(it) }
        }
        val coarse = best(-maxDegrees, maxDegrees, 0.25f)
        val fine = best(coarse - 0.25f, coarse + 0.25f, 0.05f)
        return (fine * 100).roundToInt() / 100f
    }

    /**
     * Rotates the page content by [degrees] about its centre (positive turns it clockwise), keeping the size and
     * filling uncovered corners with white. To straighten a page, rotate by minus its [skewDegrees].
     */
    fun rotate(img: GrayImage, degrees: Float): GrayImage {
        if (abs(degrees) < 0.01f) return img
        val w = img.width; val h = img.height
        val a = degrees * PI / 180
        // Each output pixel reads from the source at the inverse rotation.
        val s = sin(a); val c = cos(a)
        val cx = (w - 1) / 2.0; val cy = (h - 1) / 2.0
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val dy = y - cy
            for (x in 0 until w) {
                val dx = x - cx
                val sx = dx * c + dy * s + cx
                val sy = -dx * s + dy * c + cy
                out[y * w + x] = bilinear(img, sx, sy).toByte()
            }
        }
        return GrayImage(w, h, out)
    }

    /** Shrinks so the longer side is at most [maxSide], averaging blocks of pixels. */
    fun downsample(img: GrayImage, maxSide: Int): GrayImage {
        val f = maxOf(img.width, img.height).toDouble() / maxSide
        if (f <= 1.0) return img
        val k = kotlin.math.ceil(f).toInt()
        val w = img.width / k; val h = img.height / k
        val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0
            for (j in 0 until k) for (i in 0 until k) sum += img[x * k + i, y * k + j]
            out[y * w + x] = (sum / (k * k)).toByte()
        }
        return GrayImage(w, h, out)
    }

    private fun bilinear(img: GrayImage, x: Double, y: Double): Int {
        if (x < 0 || y < 0 || x > img.width - 1 || y > img.height - 1) return 255
        val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
        val x1 = minOf(x0 + 1, img.width - 1); val y1 = minOf(y0 + 1, img.height - 1)
        val fx = x - x0; val fy = y - y0
        val top = img[x0, y0] * (1 - fx) + img[x1, y0] * fx
        val bottom = img[x0, y1] * (1 - fx) + img[x1, y1] * fx
        return (top * (1 - fy) + bottom * fy).roundToInt()
    }

    private fun histogram(img: GrayImage): IntArray {
        val h = IntArray(256)
        for (b in img.pixels) h[b.toInt() and 0xFF]++
        return h
    }

    private fun percentile(hist: IntArray, total: Int, p: Double): Int {
        val target = (total * p).toLong()
        var acc = 0L
        for (v in 0..255) { acc += hist[v]; if (acc > target) return v }
        return 255
    }
}
