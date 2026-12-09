package tech.dukedigital.linewise.importer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FurnitureTest {
    private fun page(i: Int, header: String): PageWords {
        val words = mutableListOf<Word>()
        fun row(text: String, x: Float, y: Float) {
            var cx = x
            text.split(' ').forEach { w -> words += Word(w, cx, y - 14f, cx + w.length * 9f, y); cx += w.length * 9f + 6f }
        }
        row(header, 300f, 60f)
        row("Body text line one on page $i.", 200f, 300f)
        row("Body text line two.", 200f, 323f)
        row("${i + 10}", 490f, 960f)
        return PageWords("${i + 1}", i, PageKind.TEXT, 0.77f, words)
    }

    @Test fun removesRunningHeadersAndPageNumbersDespiteOcrNoise() {
        val headers = listOf("THE SAMPLE PLAY", "THE SAMPLE PLAY", "THE SAMPIE PLAY", "THE SAMPLE PLAY", "THE SAMPLE PLAY", "THE SAMPLE PLAY")
        val pages = headers.mapIndexed { i, h -> Layout.lines(page(i, h)) }
        val r = Furniture.remove(pages)
        assertTrue(r.pages.all { ls -> ls.size == 2 && ls.all { it.text.startsWith("Body") } })
        assertEquals((0..5).associate { "${it + 1}" to it + 10 }, r.printedNumbers)
    }

    @Test fun aHeaderOnFewPagesIsKept() {
        val pages = (0..5).map { i -> Layout.lines(page(i, if (i < 2) "A ONE-OFF TITLE" else "Some line $i varies a lot ${"x".repeat(i * 5)}")) }
        val r = Furniture.remove(pages)
        assertTrue(r.pages.take(2).all { ls -> ls.any { it.text == "A ONE-OFF TITLE" } })
    }

    @Test fun pageNumbersReadThroughOcrNoise() {
        assertEquals("Page 47", Furniture.numberText("Puge 47"))
        assertEquals("Page 17", Furniture.numberText("Page I7"))
        assertEquals("– 33 –", Furniture.numberText("– 3 3 –"))
        assertEquals("Part 2", Furniture.numberText("Part 2"))
        assertEquals("Act 2", Furniture.numberText("Act 2"))
    }
}
