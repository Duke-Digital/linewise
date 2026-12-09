package tech.dukedigital.linewise.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AnnotationsTest {
    private val id = ItemId("a")
    private val text = "I have lived for fourteen thousand years."

    private fun hl(quote: String, color: HighlightColor = HighlightColor.YELLOW, inText: String = text): Highlight {
        val s = inText.indexOf(quote)
        return Highlight(id, s, s + quote.length, color, quote)
    }

    @Test fun placeKeepsItsRangeWhileTheQuoteIsThere() {
        assertEquals(17 until 25, Annotations.place(hl("fourteen"), text))
    }

    @Test fun placeFollowsTheQuoteWhenTheLineIsReworded() {
        val reworded = "Well, I have lived for fourteen thousand years."
        val r = Annotations.place(hl("fourteen"), reworded)!!
        assertEquals("fourteen", reworded.substring(r))
    }

    @Test fun placeGivesUpWhenTheQuoteIsGone() {
        assertNull(Annotations.place(hl("fourteen"), "I have lived for ten thousand years."))
    }

    @Test fun placePicksTheWholeWordNearestTheOldStart() {
        // "I said no. Then no." with the second "no" marked, then reworded: not the "no" inside "not".
        val r = Annotations.place(Highlight(id, 16, 18, HighlightColor.BLUE, "no"), "I said no. And then not no.")!!
        assertEquals(24, r.first)
    }

    @Test fun markWidensToWholeWords() {
        val out = Annotations.mark(emptyList(), id, text, 19..30, HighlightColor.GREEN)
        assertEquals(listOf("fourteen thousand"), out.map { it.quote })
    }

    @Test fun markOverAnotherSplitsIt() {
        val all = hl("have lived for fourteen")
        val out = Annotations.mark(listOf(all), id, text, text.indexOf("lived").let { it until it + 5 }, HighlightColor.PINK)
        assertEquals(listOf("have" to HighlightColor.YELLOW, "lived" to HighlightColor.PINK, "for fourteen" to HighlightColor.YELLOW),
            out.map { it.quote to it.color })
    }

    @Test fun clearingRemovesOnlyThatRange() {
        val out = Annotations.mark(listOf(hl("have lived")), id, text, text.indexOf("lived").let { it until it + 5 }, null)
        assertEquals(listOf("have"), out.map { it.quote })
    }

    @Test fun clearingTheWholeLineRemovesEverything() {
        val out = Annotations.mark(listOf(hl("have"), hl("years.")), id, text, text.indices, null)
        assertEquals(emptyList(), out)
    }
}
