package tech.dukedigital.linewise.harness

import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import tech.dukedigital.linewise.importer.GrayImage
import tech.dukedigital.linewise.importer.PageImage
import tech.dukedigital.linewise.importer.PageTypes
import java.awt.image.BufferedImage
import java.io.File

/**
 * `harness types`: page typing from page images, as the phone does it before OCR.
 * Renders at 150 dpi, which keeps staff lines as distinct rows; the phone renders at 300 dpi and shrinks.
 */
object Types {
    fun run(which: String, pages: IntRange?) {
        val file = File(which).takeIf { it.isFile } ?: FixtureStore.pdf(Fixture.byKey(which))
        Loader.loadPDF(file).use { doc ->
            val renderer = PDFRenderer(doc)
            val range = pages ?: 1..doc.numberOfPages
            val counts = sortedMapOf<String, Int>()
            for (n in range) {
                val i = n - 1
                val page = doc.getPage(i)
                val box = page.cropBox
                val rotated = page.rotation % 180 != 0
                val w = if (rotated) box.height else box.width
                val h = if (rotated) box.width else box.height
                val textWords = PDFTextStripper().apply { startPage = n; endPage = n }.getText(doc).split(Regex("\\s+")).count { it.isNotBlank() }
                val img = gray(renderer.renderImageWithDPI(i, 150f, ImageType.GRAY))
                val halves = PageTypes.halves(w / h, img)
                val parts = halves.map { (side, part) ->
                    val clean = PageImage.normalise(part)
                    val ink = PageImage.inkFraction(clean)
                    if (ink < 0.001f) return@map "$side blank" to "blank"
                    val skew = PageImage.skewDegrees(clean)
                    val straight = PageImage.rotate(clean, -skew)
                    val s = PageTypes.staves(straight)
                    val kind = if (PageTypes.isMusic(s)) "music" else "text"
                    "$side$kind lines=${s.lines} staves=${s.staves} skew=$skew" to kind
                }
                parts.forEach { counts.merge(it.second, 1, Int::plus) }
                val cut = if (halves.size == 2) " cut %.3f".format(PdfExtract.spreadCut(doc, i)) else ""
                println("%4d %4.0fx%-4.0f aspect %.2f words %4d%s  %s".format(n, w, h, w / h, textWords, cut, parts.joinToString("  |  ") { it.first }))
            }
            println("summary: $counts")
        }
    }

    /**
     * A test PDF for spread splitting, since no fixture has two-up spreads: each pair of [pages] drawn side by
     * side on one landscape page (as a scanner would see an open book), with a small gap and an off-centre cut.
     */
    fun spread(f: Fixture, pages: IntRange, out: File) {
        Loader.loadPDF(FixtureStore.pdf(f)).use { src ->
            val r = PDFRenderer(src)
            org.apache.pdfbox.pdmodel.PDDocument().use { doc ->
                for (a in pages step 2) {
                    val imgs = listOf(a, minOf(a + 1, pages.last)).map { r.renderImageWithDPI(it - 1, 150f, ImageType.GRAY) }
                    val gap = 30; val shift = 40
                    val w = imgs.sumOf { it.width } + gap + shift; val h = imgs.maxOf { it.height }
                    val canvas = BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY)
                    canvas.createGraphics().apply {
                        color = java.awt.Color.WHITE; fillRect(0, 0, w, h)
                        drawImage(imgs[0], 0, 0, null); drawImage(imgs[1], imgs[0].width + gap, 0, null); dispose()
                    }
                    val box = org.apache.pdfbox.pdmodel.common.PDRectangle(w * 72f / 150, h * 72f / 150)
                    val page = org.apache.pdfbox.pdmodel.PDPage(box)
                    doc.addPage(page)
                    val x = org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc, canvas)
                    org.apache.pdfbox.pdmodel.PDPageContentStream(doc, page).use { it.drawImage(x, 0f, 0f, box.width, box.height) }
                }
                doc.save(out)
            }
        }
        println("Wrote $out")
    }

    fun gray(img: BufferedImage): GrayImage {
        val r = img.raster
        val bytes = ByteArray(img.width * img.height)
        for (y in 0 until img.height) for (x in 0 until img.width) bytes[y * img.width + x] = r.getSample(x, y, 0).toByte()
        return GrayImage(img.width, img.height, bytes)
    }
}
