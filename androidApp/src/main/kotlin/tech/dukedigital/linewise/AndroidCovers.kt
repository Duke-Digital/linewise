package tech.dukedigital.linewise

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.data.CoverPictures
import tech.dukedigital.linewise.model.CoverCrop
import tech.dukedigital.linewise.model.ScriptId
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Cover pictures the user chose (asked 2026-12-02), in the app's own storage: `covers/<script id>-<stamp>.jpg`, scaled
 * down to [MAX_SIDE] on the long side with the photo's rotation applied, so loading one later is cheap. The picker is
 * set by the activity while it is on screen, as for the voice model's zip.
 */
class AndroidCovers(private val context: Context) : CoverPictures {
    private val dir = File(context.filesDir, "covers").apply { mkdirs() }

    /** The activity's photo picker, while it is on screen. */
    @Volatile var picker: (suspend () -> Uri?)? = null

    /** Cropped pictures as drawn, so scrolling back to a card does not decode its picture again. */
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun file(script: ScriptId, stamp: Long) = File(dir, "${script.value}-$stamp.jpg")

    override suspend fun choose(script: ScriptId): Long? {
        val uri = picker?.invoke() ?: return null
        return withContext(Dispatchers.IO) {
            val bmp = runCatching { decode(uri) }.getOrNull() ?: return@withContext null
            val stamp = System.currentTimeMillis()
            val out = file(script, stamp)
            val ok = runCatching { out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) } }.getOrDefault(false)
            bmp.recycle()
            if (ok) stamp else { out.delete(); null }
        }
    }

    /** The picked picture, scaled so its long side is at most [MAX_SIDE], upright. */
    private fun decode(uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder applies the photo's EXIF rotation and reads HEIF, which Samsung cameras save by default.
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val long = max(info.size.width, info.size.height)
                if (long > MAX_SIDE) {
                    val f = MAX_SIDE.toFloat() / long
                    decoder.setTargetSize((info.size.width * f).roundToInt().coerceAtLeast(1), (info.size.height * f).roundToInt().coerceAtLeast(1))
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        val degrees = resolver.openInputStream(uri)?.use { input ->
            when (android.media.ExifInterface(input).getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL,
            )) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        if (degrees == 0f) return raw
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(degrees) }, true).also { if (it !== raw) raw.recycle() }
    }

    override suspend fun load(script: ScriptId, stamp: Long, crop: CoverCrop, widthPx: Int): ImageBitmap? =
        withContext(Dispatchers.IO) { cropped(script, stamp, crop, widthPx, CoverCrop.BANNER_ASPECT)?.asImageBitmap() }

    override suspend fun whole(script: ScriptId, stamp: Long, maxSide: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val f = file(script, stamp)
        if (!f.isFile) return@withContext null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }

    /**
     * The picture cut to [aspect] (width over height) by [crop] and scaled to [widthPx] wide (never up).
     * Null when its file is gone or unreadable.
     */
    fun cropped(script: ScriptId, stamp: Long, crop: CoverCrop, widthPx: Int, aspect: Float): Bitmap? {
        val key = "${script.value}-$stamp-${crop.encode()}-$widthPx-$aspect"
        cache.get(key)?.let { return it }
        val f = file(script, stamp)
        if (!f.isFile) return null
        val src = BitmapFactory.decodeFile(f.path) ?: return null
        val r = crop.region(src.width, src.height, aspect)
        val left = r.left.roundToInt().coerceIn(0, src.width - 1)
        val top = r.top.roundToInt().coerceIn(0, src.height - 1)
        val cw = r.width.roundToInt().coerceIn(1, src.width - left)
        val ch = r.height.roundToInt().coerceIn(1, src.height - top)
        val w = minOf(widthPx, cw).coerceAtLeast(1)
        val h = (w / aspect).roundToInt().coerceAtLeast(1)
        val m = Matrix().apply { setScale(w.toFloat() / cw, h.toFloat() / ch) }
        val out = Bitmap.createBitmap(src, left, top, cw, ch, m, true)
        if (out !== src) src.recycle()
        cache.put(key, out)
        return out
    }

    /** The square cover for the media session's artwork, as JPEG bytes; null when the picture is gone. */
    fun artwork(script: ScriptId, stamp: Long, crop: CoverCrop, size: Int): ByteArray? {
        val bmp = cropped(script, stamp, crop, size, 1f) ?: return null
        return java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    override fun delete(script: ScriptId) {
        dir.listFiles { f -> f.name.startsWith("${script.value}-") }?.forEach { it.delete() }
    }

    override fun prune(inUse: Map<ScriptId, Long>) {
        val keep = inUse.map { (id, stamp) -> file(id, stamp).name }.toSet()
        dir.listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
    }

    companion object {
        /** Long side of a kept picture: sharp across a tablet's card, small enough to load quickly. */
        const val MAX_SIDE = 1600
    }
}
