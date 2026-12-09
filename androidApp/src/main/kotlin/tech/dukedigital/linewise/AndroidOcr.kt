package tech.dukedigital.linewise

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import tech.dukedigital.linewise.importer.GrayImage
import tech.dukedigital.linewise.importer.OcrElement
import tech.dukedigital.linewise.importer.OcrWords
import tech.dukedigital.linewise.importer.PageImage
import tech.dukedigital.linewise.importer.PageKind
import tech.dukedigital.linewise.importer.PageTypes
import tech.dukedigital.linewise.importer.PageWords
import tech.dukedigital.linewise.importer.WordsJson
import java.io.Closeable
import java.io.File
import java.security.MessageDigest

private const val TAG = "LinewiseOcr"

/** Draws PDF pages with Android's own renderer. Not thread-safe: one page at a time. */
class AndroidPdfPages(file: File) : Closeable {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)

    val count: Int get() = renderer.pageCount

    /** Page size in points, as the renderer sees it (rotation applied). */
    fun size(index: Int): Pair<Int, Int> = renderer.openPage(index).use { it.width to it.height }

    /** Renders a page on white, scaled to [dpi] with the longer side capped at [maxSide] pixels. */
    fun bitmap(index: Int, dpi: Int = 300, maxSide: Int = 3300): Bitmap = renderer.openPage(index).use { page ->
        val scale = minOf(dpi / 72f, maxSide.toFloat() / maxOf(page.width, page.height))
        val w = (page.width * scale).toInt().coerceAtLeast(1)
        val h = (page.height * scale).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE) // the renderer leaves the background transparent
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        bmp
    }

    /**
     * Where a two-up spread is cut, as a fraction of its width, found on a small fixed-size drawing so the
     * importer and the source view always agree on it.
     */
    fun spreadCut(index: Int): Float {
        val small = bitmap(index, dpi = 72, maxSide = 1000)
        val g = small.toGray().also { small.recycle() }
        return PageTypes.gutter(PageImage.normalise(g)).toFloat() / g.width
    }

    override fun close() { renderer.close(); fd.close() }
}

/** Greyscale copy of a bitmap, a strip of rows at a time to keep memory down. */
fun Bitmap.toGray(): GrayImage {
    val out = ByteArray(width * height)
    val strip = 64
    val row = IntArray(width * strip)
    var y = 0
    while (y < height) {
        val n = minOf(strip, height - y)
        getPixels(row, 0, width, 0, y, width, n)
        for (i in 0 until width * n) {
            val c = row[i]
            // Rec. 601 luma, in integers.
            out[y * width + i] = (((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000).toByte()
        }
        y += n
    }
    return GrayImage(width, height, out)
}

fun GrayImage.toBitmap(): Bitmap {
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val strip = 64
    val row = IntArray(width * strip)
    var y = 0
    while (y < height) {
        val n = minOf(strip, height - y)
        for (i in 0 until width * n) {
            val v = pixels[y * width + i].toInt() and 0xFF
            row[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        bmp.setPixels(row, 0, width, 0, y, width, n)
        y += n
    }
    return bmp
}

/**
 * This page turned by [degrees] about its centre (positive is clockwise), same size, corners filled white.
 * Matches PageImage.rotate. Used for OCR and for drawing the page in the source view, so both agree. Recycles this.
 */
fun Bitmap.rotatedOnWhite(degrees: Float): Bitmap {
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out)
    c.drawColor(Color.WHITE)
    c.rotate(degrees, width / 2f, height / 2f)
    c.drawBitmap(this, 0f, 0f, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
    recycle()
    return out
}

/** Tilts smaller than this are left alone: rows stay well within layout's line tolerance across a page. */
const val MIN_SKEW = 0.2f

/**
 * OCR for pages with no text layer: render, clean up, straighten, then ML Kit's
 * bundled Latin model. Call from a background thread; [read] blocks while ML Kit works.
 */
class AndroidOcr(file: File) : Closeable {
    private val pages = AndroidPdfPages(file)
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /**
     * Reads one file page. A two-up spread comes back as its two halves ("12L", "12R"); sheet music and blank
     * pages come back typed, without words.
     */
    fun read(index: Int, id: String): List<PageWords> {
        val (pw, ph) = pages.size(index)
        val aspect = pw.toFloat() / ph
        val whole = pages.bitmap(index).let { b -> b.toGray().also { b.recycle() } }
        if (!PageTypes.isSpread(aspect)) return listOf(readImage(whole, index, id, aspect))
        val cut = (pages.spreadCut(index) * whole.width).toInt().coerceIn(1, whole.width - 1)
        return listOf(
            readImage(PageTypes.crop(whole, 0, cut), index, id + "L", aspect * cut / whole.width),
            readImage(PageTypes.crop(whole, cut, whole.width), index, id + "R", aspect * (whole.width - cut) / whole.width),
        )
    }

    private fun readImage(raw: GrayImage, index: Int, id: String, aspect: Float): PageWords {
        val t0 = SystemClock.elapsedRealtime()
        val normal = PageImage.normalise(raw)
        // White-on-black headings read far better inverted.
        val clean = PageImage.invertDarkBands(normal)
        if (PageImage.inkFraction(clean) < 0.001f) {
            Log.i(TAG, "page $id: blank, ${SystemClock.elapsedRealtime() - t0}ms")
            return PageWords(id, index, PageKind.BLANK, aspect, emptyList())
        }
        val skew = PageImage.skewDegrees(clean).let { if (kotlin.math.abs(it) < MIN_SKEW) 0f else it }
        // Sheet music is kept as an image and never read for dialogue.
        val ts = SystemClock.elapsedRealtime()
        val staves = PageTypes.staves(normal, skew)
        val stavesMs = SystemClock.elapsedRealtime() - ts
        if (PageTypes.isMusic(staves)) {
            Log.i(TAG, "page $id: music, ${staves.staves} staves, ${SystemClock.elapsedRealtime() - t0}ms")
            return PageWords(id, index, PageKind.MUSIC, aspect, emptyList(), skew)
        }
        val t1 = SystemClock.elapsedRealtime()
        // Straightened natively; the source view straightens its drawing the same way.
        val bmp = clean.toBitmap().let { if (skew == 0f) it else it.rotatedOnWhite(-skew) }
        val text = try { Tasks.await(recognizer.process(InputImage.fromBitmap(bmp, 0))) } finally { bmp.recycle() }
        val elements = text.textBlocks.asSequence()
            .flatMap { it.lines }.flatMap { it.elements }
            .mapNotNull { e ->
                val r = e.boundingBox ?: return@mapNotNull null
                OcrElement(e.text, r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat(), e.confidence)
            }.toList()
        val words = OcrWords.words(elements, clean.width, clean.height)
        val t2 = SystemClock.elapsedRealtime()
        Log.i(TAG, "page $id: ${words.size} words, skew $skew°, prepare ${t1 - t0}ms (staves ${stavesMs}ms), straighten and recognise ${t2 - t1}ms")
        return PageWords(id, index, if (words.isEmpty()) PageKind.BLANK else PageKind.OCR, aspect, words, skew)
    }

    override fun close() { recognizer.close(); pages.close() }

    companion object {
        /** Bump when rendering, clean-up or the recogniser changes, so cached pages are read again. */
        const val VERSION = 5
    }
}

/**
 * OCR'd pages, saved per file so a re-import or a retried import does not read the same pages again
 * (each stage writes to disk so an import can resume). Keyed by the file's contents.
 * Only the most recent few files are kept; the cache can always be rebuilt.
 */
class AndroidOcrCache(context: Context) {
    private val root = File(context.filesDir, "ocr")

    fun forFile(file: File): Entry {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        val key = digest.digest().joinToString("") { "%02x".format(it) }.take(32) + "-v${AndroidOcr.VERSION}"
        val dir = File(root, key).apply { mkdirs(); setLastModified(System.currentTimeMillis()) }
        prune(keep = 6)
        return Entry(dir)
    }

    class Entry(private val dir: File) {
        /** The pages read from file page [index]: one, or two for a split spread. */
        fun get(index: Int): List<PageWords>? = File(dir, "$index.json").takeIf { it.isFile }
            ?.let { runCatching { WordsJson.decodePages(it.readText()) }.getOrNull() }

        fun put(index: Int, pages: List<PageWords>) {
            val tmp = File(dir, "$index.json.tmp")
            tmp.writeText(WordsJson.encode(pages))
            tmp.renameTo(File(dir, "$index.json"))
        }
    }

    private fun prune(keep: Int) {
        root.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.lastModified() }?.drop(keep)
            ?.forEach { it.deleteRecursively() }
    }
}
