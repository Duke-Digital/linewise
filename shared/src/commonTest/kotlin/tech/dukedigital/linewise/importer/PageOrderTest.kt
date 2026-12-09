package tech.dukedigital.linewise.importer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PageOrderTest {
    private val ids = (1..8).map { "$it" }

    @Test fun inOrderNumbersNeedNothing() {
        val r = PageOrder.check(ids, mapOf("3" to 1, "4" to 2, "5" to 3, "6" to 4, "7" to 5, "8" to 6))
        assertFalse(r.reordered); assertEquals(ids, r.proposed); assertTrue(r.missingNumbers.isEmpty())
    }

    @Test fun swappedPagesAreProposedInPrintedOrder() {
        // File pages 5 and 6 carry printed 4 and 3. Front matter (1, 2) has no numbers and stays first.
        val r = PageOrder.check(ids, mapOf("3" to 1, "4" to 2, "5" to 4, "6" to 3, "7" to 5, "8" to 6))
        assertTrue(r.reordered)
        assertEquals(listOf("1", "2", "3", "4", "6", "5", "7", "8"), r.proposed)
    }

    @Test fun unnumberedPageTravelsWithThePageBeforeIt() {
        val r = PageOrder.check(ids, mapOf("1" to 1, "2" to 2, "3" to 5, "5" to 3, "6" to 4, "7" to 6, "8" to 7))
        // File page 4 (no number) follows printed 5, so it moves with it.
        assertEquals(listOf("1", "2", "5", "6", "3", "4", "7", "8"), r.proposed)
    }

    @Test fun reportsMissingAndDuplicateNumbers() {
        val r = PageOrder.check(ids, mapOf("1" to 1, "2" to 2, "3" to 2, "4" to 5, "5" to 6))
        assertEquals(listOf(3, 4), r.missingNumbers)
        assertEquals(listOf(2), r.duplicateNumbers)
    }

    @Test fun aMisreadNumberIsNotAMovedPage() {
        // OCR read 40 as 49: the page sits between 39 and 41, so nothing is out of order.
        val r = PageOrder.check(ids, mapOf("1" to 37, "2" to 38, "3" to 39, "4" to 49, "5" to 41, "6" to 42, "7" to 43, "8" to 44))
        assertFalse(r.reordered)
        assertTrue(r.missingNumbers.isEmpty())
    }

    @Test fun tooFewNumbersTrustsFileOrder() {
        val r = PageOrder.check(ids, mapOf("4" to 9))
        assertFalse(r.reordered)
    }

    @Test fun unreadableNumbersOnPagesInTheirPlaceAreNotMissing() {
        // File pages 3 and 4 have no readable number but sit where printed 2..5 leave room for exactly two.
        val r = PageOrder.check(ids, mapOf("2" to 1, "3" to 2, "6" to 5, "7" to 6, "8" to 7))
        assertTrue(r.missingNumbers.isEmpty(), "missing ${r.missingNumbers}")
        // A real gap: nothing between printed 2 and 5.
        val gap = PageOrder.check(ids, mapOf("2" to 1, "3" to 2, "4" to 5, "5" to 6, "6" to 7, "7" to 8))
        assertEquals(listOf(3, 4), gap.missingNumbers)
    }

    @Test fun theReportKnowsThePageBeforeAGap() {
        val r = PageOrder.check(ids, mapOf("2" to 1, "3" to 2, "4" to 5, "5" to 6, "6" to 7, "7" to 8))
        assertEquals("3", r.pageBefore(3))
        assertEquals(5, r.printed["4"])
    }

    @Test fun pagesCanBePutInAChosenOrder() {
        val doc = DocumentWords("x", (1..4).map { PageWords("$it", it - 1, PageKind.TEXT, 0.77f, emptyList()) })
        assertEquals(listOf("3", "1", "2", "4"), doc.inOrder(listOf("3", "1")).pages.map { it.id })
        assertEquals(listOf("1", "2", "3", "4"), doc.inOrder(null).pages.map { it.id })
    }

    @Test fun movingABlockOfPages() {
        val o = (1..8).map { "$it" }
        assertEquals(listOf("1", "5", "6", "2", "3", "4", "7", "8"), PageArrange.move(o, setOf("5", "6"), "1"))
        assertEquals(listOf("5", "6", "1", "2", "3", "4", "7", "8"), PageArrange.move(o, setOf("5", "6"), null))
        assertEquals(listOf("1", "2", "3", "4", "7", "8", "5", "6"), PageArrange.move(o, setOf("5", "6"), "8"))
        // After a page inside the block itself: lands after the nearest unmoved page before it.
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8"), PageArrange.move(o, setOf("5", "6"), "6"))
    }

    @Test fun gapsInTheNumbering() {
        val printed = mapOf("1" to 1, "2" to 2, "4" to 7, "5" to 8)
        assertEquals(mapOf("2" to 3..6), PageArrange.gaps(listOf("1", "2", "3", "4", "5"), printed))
    }
}
