package tech.dukedigital.linewise.harness

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import tech.dukedigital.linewise.importer.DocumentWords
import tech.dukedigital.linewise.importer.Glyph
import tech.dukedigital.linewise.importer.PageImage
import tech.dukedigital.linewise.importer.PageKind
import tech.dukedigital.linewise.importer.PageTypes
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import tech.dukedigital.linewise.importer.PageWords
import tech.dukedigital.linewise.importer.WordBuilder
import java.io.File

/**
 * Text-layer extraction with Apache PDFBox. The Android app uses PdfBox-Android and the same
 * shared [WordBuilder]. Pages without a text layer come back as [PageKind.BLANK]; OCR fills them in.
 */
object PdfExtract {
    fun extract(pdf: File): DocumentWords = Loader.loadPDF(pdf).use { doc ->
        DocumentWords(pdf.name, (0 until doc.numberOfPages).flatMap { i ->
            val page = extractPage(doc, i)
            // Two-up spreads split as on the phone (AndroidPdfPages.spreadCut): cut found on a small drawing.
            if (page.kind != PageKind.TEXT || !PageTypes.isSpread(page.aspect)) listOf(page)
            else PageTypes.splitWords(page, spreadCut(doc, i))
        })
    }

    fun spreadCut(doc: PDDocument, index: Int): Float {
        val r = PDFRenderer(doc)
        val box = doc.getPage(index).cropBox
        val img = r.renderImage(index, minOf(1f, 1000f / maxOf(box.width, box.height)), ImageType.GRAY)
        val g = Types.gray(img)
        return PageTypes.gutter(PageImage.normalise(g)).toFloat() / g.width
    }

    private fun extractPage(doc: PDDocument, index: Int): PageWords {
        val page = doc.getPage(index)
        val box = page.cropBox
        val rotated = page.rotation % 180 != 0
        val w = if (rotated) box.height else box.width
        val h = if (rotated) box.width else box.height
        val glyphs = mutableListOf<Glyph>()
        val stripper = object : PDFTextStripper() {
            override fun writeString(text: String, positions: List<TextPosition>) {
                positions.mapTo(glyphs) { it.toGlyph() }
                glyphs += Glyph(" ", 0f, 0f, 0f, 0f, null, false, false, 0f, 0f) // word break between runs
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
