package tech.dukedigital.linewise.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class PageRangesTest {
    @Test fun wholePagesRun() = assertEquals("3–5, 9", pageRanges(listOf("9", "3", "4", "5")))

    @Test fun halvesRunOnAcrossSpreads() {
        assertEquals("3–4R, 6", pageRanges(listOf("3", "4L", "4R", "6")))
        assertEquals("4R–5", pageRanges(listOf("4R", "5")))
        assertEquals("4L, 5", pageRanges(listOf("4L", "5")))
        assertEquals("4R–5L", pageRanges(listOf("4R", "5L")))
    }
}
