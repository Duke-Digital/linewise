package tech.dukedigital.linewise.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShowDatesTest {
    private val offBook = ShowDate(ShowDateKind.OFF_BOOK, 110)
    private val opening = ShowDate(ShowDateKind.OPENING, 130)
    private val closing = ShowDate(ShowDateKind.CLOSING, 140)
    private val all = listOf(closing, opening, offBook)

    @Test fun nextIsTheFirstStillToCome() {
        assertEquals(offBook, ShowDates.next(all, 100))
        assertEquals(offBook, ShowDates.next(all, 110), "today still counts")
        assertEquals(opening, ShowDates.next(all, 111))
        assertNull(ShowDates.next(all, 141), "after closing")
        assertEquals(offBook, ShowDates.next(listOf(ShowDate(ShowDateKind.OPENING, 110), offBook), 100), "same day: in the order they come")
    }

    @Test fun paceRoundsUpToReachOffBook() {
        assertEquals(10, ShowDates.pace(all, 100, 100))
        assertEquals(11, ShowDates.pace(all, 100, 101))
        assertEquals(7, ShowDates.pace(all, 110, 7), "off book today: everything left")
        assertNull(ShowDates.pace(all, 111, 7), "off book has passed")
        assertNull(ShowDates.pace(all, 100, 0), "nothing left to learn")
        assertNull(ShowDates.pace(listOf(opening), 100, 50), "no off-book date")
    }

    @Test fun linesLeftCountsUntriedAndWeak() {
        val a = ItemId("a"); val b = ItemId("b"); val c = ItemId("c")
        assertEquals(2, ShowDates.linesLeft(listOf(a, b, c), mapOf(a to 1.0, b to 0.5)))
    }

    @Test fun updateOffersOnlyWhatDiffersAndNeverClears() {
        val mine = listOf(ShowDate(ShowDateKind.OFF_BOOK, 105), opening)
        val theirs = listOf(offBook, opening, closing)
        assertEquals(
            listOf(ShowDates.DateChange(ShowDateKind.OFF_BOOK, 105, 110), ShowDates.DateChange(ShowDateKind.CLOSING, null, 140)),
            ShowDates.changes(mine, theirs),
        )
        assertEquals(emptyList(), ShowDates.changes(mine, emptyList()), "a sender without dates leaves the user's alone")
    }
}
