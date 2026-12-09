package tech.dukedigital.linewise

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.PathParser
import tech.dukedigital.linewise.ui.theme.CoverDesign
import java.io.ByteArrayOutputStream

/** Draws a script's generated cover (CoverDesign) as PNG bytes for the media session's artwork. */
object CoverArt {
    private var cached: Pair<String, ByteArray>? = null

    /** The cover for [title]; the last one is kept, since a run asks for it on every line. */
    @Synchronized
    fun png(title: String): ByteArray {
        cached?.let { (t, bytes) -> if (t == title) return bytes }
        val bytes = render(title)
        cached = title to bytes
        return bytes
    }

    private fun render(title: String): ByteArray {
        val s = CoverDesign.SIZE
        val f = s.toFloat()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val base = CoverDesign.colour(title)
        val top = CoverDesign.lighter(base, CoverDesign.GRADIENT_LIFT)
        c.drawRect(0f, 0f, f, f, Paint().apply {
            shader = LinearGradient(0f, 0f, f, f, top.toInt(), base.toInt(), Shader.TileMode.CLAMP)
        })
        val m = CoverDesign.MARGIN * f
        // The mark, flush with the top-left margin.
        val scale = CoverDesign.MARK * f / CoverDesign.MARK_EXTENT
        c.save()
        c.translate(m - CoverDesign.MARK_LEFT * scale, m - CoverDesign.MARK_TOP * scale)
        c.scale(scale, scale)
        for ((d, alpha) in CoverDesign.markPaths) {
            c.drawPath(PathParser.createPathFromPathData(d), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; this.alpha = (alpha * 255).toInt() })
        }
        c.restore()
        // The title, as large as fits in the lower part, set from the bottom margin up.
        val width = (f - 2 * m).toInt()
        val room = f - 2 * m - CoverDesign.MARK * f - m
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        var size = CoverDesign.TITLE_MAX * f
        var layout: StaticLayout
        while (true) {
            paint.textSize = size
            layout = StaticLayout.Builder.obtain(title, 0, title.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.05f)
                .setMaxLines(CoverDesign.TITLE_MAX_LINES).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            val fits = layout.height <= room && (0 until layout.lineCount).none { layout.getEllipsisCount(it) > 0 }
            if (fits || size <= CoverDesign.TITLE_MIN * f) break
            size *= 0.92f
        }
        c.save()
        c.translate(m, f - m - layout.height)
        layout.draw(c)
        c.restore()
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); bmp.recycle() }.toByteArray()
    }
}
