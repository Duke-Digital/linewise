package tech.dukedigital.linewise

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import tech.dukedigital.linewise.importer.DocumentWords
import tech.dukedigital.linewise.importer.LaidOutText
import tech.dukedigital.linewise.importer.TextFiles
import tech.dukedigital.linewise.importer.TextImport
import tech.dukedigital.linewise.importer.TextLayout
import java.io.File

/**
 * Text scripts on Android: the laid-out pages drawn into a PDF, kept as the script's
 * `sources/<script>.pdf`, so the source view, page thumbnails and the page viewer work as for any PDF. Drawn in
 * Courier Prime, bundled: the system's monospace face is not safe, since a phone's font style can replace it with a
 * proportional one (the S24 with a Samsung font style, 2026-12-08). Each character is drawn at its own place on the grid
 * (0.6 em apart), so the importer's word boxes sit on the drawn words whatever the face measures: stretching a line to fit
 * went wrong at small sizes, where Android rounds the measured advance (5 pt for 5.93, lines 18% too wide).
 */
object AndroidTextPdf {
    fun draw(context: Context, laid: LaidOutText, out: File) {
        val doc = PdfDocument()
        try {
            val paints = HashMap<Int, Paint>()
            fun paint(bold: Boolean, italic: Boolean): Paint = paints.getOrPut((if (bold) 1 else 0) + (if (italic) 2 else 0)) {
                val font = when {
                    bold && italic -> R.font.courier_prime_bold_italic
                    bold -> R.font.courier_prime_bold
                    italic -> R.font.courier_prime_italic
                    else -> R.font.courier_prime
                }
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = runCatching { context.resources.getFont(font) }.getOrElse { Typeface.MONOSPACE }
                    textSize = laid.size
                    color = Color.BLACK
                    isSubpixelText = true
                }
            }
            laid.pages.forEachIndexed { i, page ->
                val info = PdfDocument.PageInfo.Builder(TextLayout.PAGE_WIDTH.toInt(), TextLayout.PAGE_HEIGHT.toInt(), i + 1).create()
                val p = doc.startPage(info)
                val advance = laid.size * TextLayout.ADVANCE
                for (run in page.runs) {
                    val paint = paint(run.bold, run.italic)
                    var i = 0
                    while (i < run.text.length) {
                        // A character outside the basic plane is two chars, and two columns, as the layout counts it.
                        val n = if (run.text[i].isHighSurrogate() && i + 1 < run.text.length) 2 else 1
                        if (!run.text[i].isWhitespace()) p.canvas.drawText(run.text, i, i + n, run.x + i * advance, run.baseline, paint)
                        i += n
                    }
                }
                doc.finishPage(p)
            }
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    /** The PDF drawn beside a text file: `incoming-….txt` draws `incoming-….pdf`, `sources/<id>.fountain` `sources/<id>.pdf`. */
    fun drawnFor(text: File) = File(text.parentFile, text.nameWithoutExtension + ".pdf")
}

/** Word boxes from whatever was picked: a PDF's text layer and OCR, or a text file laid out and drawn. */
object AndroidSourceWords {
    fun extract(context: Context, file: File, sourceName: String, ocrCache: AndroidOcrCache?, onPage: (Int, Int) -> Unit): DocumentWords {
        if (!TextFiles.isText(file.name)) return AndroidPdfWords.extract(context, file, sourceName, ocrCache, onPage)
        onPage(0, 1)
        // The kept file's own name says how to read it; the document keeps the name the user knows.
        val laid = TextImport.layout(file.readBytes(), file.name)
        AndroidTextPdf.draw(context, laid, AndroidTextPdf.drawnFor(file))
        onPage(1, 1)
        return laid.words().copy(sourceName = sourceName)
    }
}
