package tech.dukedigital.linewise

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.data.PageImages
import tech.dukedigital.linewise.importer.PageTypes
import tech.dukedigital.linewise.model.ScriptId

/**
 * Original pages for the source view, drawn from each script's kept PDF with Android's PdfRenderer.
 * OCR'd pages are rotated by minus their skew so they match the boxes read from the straightened page.
 */
class AndroidPageImages(private val sources: AndroidSources) : PageImages {
    private val lock = Mutex()
    private val cache = LruCache<String, ImageBitmap>(4)

    override suspend fun pageIds(script: ScriptId): List<String>? = withContext(Dispatchers.IO) {
        if (!sources.has(script)) return@withContext null
        lock.withLock {
            runCatching {
                AndroidPdfPages(sources.file(script)).use { pdf ->
                    (0 until pdf.count).flatMap { i ->
                        val (w, h) = pdf.size(i)
                        if (PageTypes.isSpread(w.toFloat() / h)) listOf("${i + 1}L", "${i + 1}R") else listOf("${i + 1}")
                    }
                }
            }.getOrNull()
        }
    }

    override suspend fun render(script: ScriptId, page: String, widthPx: Int, skew: Float): ImageBitmap? = withContext(Dispatchers.IO) {
        if (!sources.has(script)) return@withContext null
        val key = "${script.value}/$page/$widthPx/$skew"
        cache.get(key)?.let { return@withContext it }
        // Page IDs are 1-based file pages, plus "L" or "R" for a half of a split spread.
        val side = page.lastOrNull()?.takeIf { it == 'L' || it == 'R' }
        val index = (page.trimEnd('L', 'R').toIntOrNull() ?: return@withContext null) - 1
        val bmp = lock.withLock {
            runCatching {
                AndroidPdfPages(sources.file(script)).use { pdf ->
                    if (index !in 0 until pdf.count) return@use null
                    val (w, _) = pdf.size(index)
                    // A half is drawn from the whole spread at twice the width, then cut where the importer cut it.
                    val scale = if (side != null) 2 else 1
                    val whole = pdf.bitmap(index, dpi = (widthPx * scale * 72f / w).toInt().coerceAtLeast(36), maxSide = widthPx * scale * 2)
                    if (side == null) whole else {
                        val cut = (pdf.spreadCut(index) * whole.width).toInt().coerceIn(1, whole.width - 1)
                        val half = if (side == 'L') Bitmap.createBitmap(whole, 0, 0, cut, whole.height)
                            else Bitmap.createBitmap(whole, cut, 0, whole.width - cut, whole.height)
                        if (half !== whole) whole.recycle()
                        half
                    }
                }
            }.getOrNull()
        } ?: return@withContext null
        val out = if (skew == 0f) bmp else bmp.rotatedOnWhite(-skew)
        out.asImageBitmap().also { cache.put(key, it) }
    }
}
