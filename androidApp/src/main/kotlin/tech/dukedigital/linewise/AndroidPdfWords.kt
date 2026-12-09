package tech.dukedigital.linewise

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import tech.dukedigital.linewise.importer.DocumentWords
import tech.dukedigital.linewise.importer.Glyph
import tech.dukedigital.linewise.importer.ImportException
import tech.dukedigital.linewise.importer.ImportFailure
import tech.dukedigital.linewise.importer.PageKind
import tech.dukedigital.linewise.importer.PageTypes
import tech.dukedigital.linewise.importer.PageWords
import tech.dukedigital.linewise.importer.WordBuilder
import java.io.File
import java.io.IOException

/**
 * Word boxes on Android: the text layer where a page has one (same word building as
 * the JVM harness), otherwise OCR. OCR'd pages are cached, so reading the same file again is quick.
 */
object AndroidPdfWords {
    fun extract(context: Context, file: File, fileName: String, ocrCache: AndroidOcrCache?, onPage: (Int, Int) -> Unit): DocumentWords {
        PDFBoxResourceLoader.init(context.applicationContext)
        val doc = try {
            PDDocument.load(file)
        } catch (e: InvalidPasswordException) {
            throw ImportException(ImportFailure.PASSWORD_PROTECTED, e)
        } catch (e: IOException) {
            throw ImportException(ImportFailure.UNREADABLE, e)
        }
        val t0 = SystemClock.elapsedRealtime()
        var ocr: AndroidOcr? = null
        var renderer: AndroidPdfPages? = null
        var cache: AndroidOcrCache.Entry? = null
        var ocrPages = 0
        try {
            return doc.use {
                val total = doc.numberOfPages
                onPage(0, total)
                val pages = (0 until total).flatMap { i ->
                    val text = page(doc, i)
                    // Sheet music found in the text layer needs no OCR.
                    val read = if (text.kind == PageKind.MUSIC) listOf(text) else if (text.words.isNotEmpty()) {
                        // A two-up spread with a text layer splits like a scanned one, at the same cut.
                        if (!PageTypes.isSpread(text.aspect)) listOf(text)
                        else PageTypes.splitWords(text, (renderer ?: AndroidPdfPages(file).also { renderer = it }).spreadCut(i))
                    } else {
                        ocrPages++
                        val entry = cache ?: ocrCache?.forFile(file).also { cache = it }
                        entry?.get(i)?.takeIf { cached -> cached.isNotEmpty() && cached.all { it.fileIndex == i } }
                            ?: (ocr ?: AndroidOcr(file).also { ocr = it }).read(i, text.id).also { entry?.put(i, it) }
                    }
                    onPage(i + 1, total)
                    read
                }
                Log.i("LinewiseOcr", "$total pages ($ocrPages without a text layer) in ${SystemClock.elapsedRealtime() - t0}ms")
                DocumentWords(fileName, pages)
            }
        } finally {
            ocr?.close()
            renderer?.close()
        }
    }

    private fun page(doc: PDDocument, index: Int): PageWords {
        val page = doc.getPage(index)
        val box = page.cropBox
        val rotated = page.rotation % 180 != 0
        val w = if (rotated) box.height else box.width
        val h = if (rotated) box.width else box.height
        val glyphs = mutableListOf<Glyph>()
        val stripper = object : PDFTextStripper() {
            override fun writeString(text: String, positions: MutableList<TextPosition>) {
                positions.mapTo(glyphs) { it.toGlyph() }
                glyphs += Glyph(" ", 0f, 0f, 0f, 0f, null, false, false, 0f, 0f)
            }
        }
        stripper.sortByPosition = true
        stripper.startPage = index + 1
        stripper.endPage = index + 1
        stripper.getText(doc)
        return WordBuilder.page("${index + 1}", index, glyphs, w, h)
    }

    private fun TextPosition.toGlyph(): Glyph {
        val desc = font?.fontDescriptor
        return Glyph(
            text = unicode, x = xDirAdj, baseline = yDirAdj, width = widthDirAdj, height = heightDir,
            fontName = font?.name,
            italicFlag = desc?.isItalic ?: false,
            boldFlag = (desc?.isForceBold ?: false) || (desc?.fontWeight ?: 0f) >= 600f,
            sizePt = fontSizeInPt, spaceWidth = widthOfSpace,
        )
    }
}
