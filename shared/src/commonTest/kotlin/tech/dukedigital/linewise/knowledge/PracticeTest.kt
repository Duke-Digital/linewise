package tech.dukedigital.linewise.knowledge

import tech.dukedigital.linewise.knowledge.LineOutcome.FIRST_TRY
import tech.dukedigital.linewise.knowledge.LineOutcome.FULL_HINT
import tech.dukedigital.linewise.knowledge.LineOutcome.HINT
import tech.dukedigital.linewise.knowledge.Practice.DAY
import tech.dukedigital.linewise.knowledge.Practice.Reason
import tech.dukedigital.linewise.knowledge.Practice.State
import tech.dukedigital.linewise.model.ItemId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PracticeTest {
    private val a = ItemId("a"); private val b = ItemId("b"); private val c = ItemId("c"); private val d = ItemId("d")

    /** Attempts at [item], oldest first, a day apart, the last at [last]. */
    private fun tries(item: ItemId, last: Long, vararg o: LineOutcome) =
        o.mapIndexed { k, out -> Attempt(item, last - (o.size - 1 - k) * DAY, out) }

    @Test fun refreshersSpreadOutWithEachFirstTryInARow() {
        val t = 100 * DAY
        assertEquals(t + 1 * DAY, Practice.dueAt(tries(a, t, FIRST_TRY).reversed()))
        assertEquals(t + 3 * DAY, Practice.dueAt(tries(a, t, FIRST_TRY, FIRST_TRY).reversed()))
        assertEquals(t + 7 * DAY, Practice.dueAt(tries(a, t, HINT, FIRST_TRY, FIRST_TRY, FIRST_TRY).reversed()))
        assertEquals(t + 30 * DAY, Practice.dueAt(tries(a, t, *Array(9) { FIRST_TRY }).reversed()))
        // A hint last time starts the run again: back tomorrow.
        assertEquals(t + 1 * DAY, Practice.dueAt(tries(a, t, FIRST_TRY, FIRST_TRY, HINT).reversed()))
    }

    @Test fun statesComeFromScoreThenTime() {
        val t = 100 * DAY
        val s = Practice.states(tries(a, t, FULL_HINT) + tries(b, t, FIRST_TRY, FIRST_TRY) + tries(c, t - 5 * DAY, FIRST_TRY, FIRST_TRY), t + DAY)
        assertEquals(mapOf(a to State.WEAK, b to State.KNOWN, c to State.DUE), s)
        assertEquals(t + 3 * DAY, Practice.nextDue(tries(b, t, FIRST_TRY, FIRST_TRY) + tries(c, t - 5 * DAY, FIRST_TRY), listOf(b, c), t + DAY))
    }

    @Test fun weakSpotsFirstThenRefreshersThenNewLinesInOrder() {
        val parts = listOf("one" to listOf(a, b), "two" to listOf(c), "three" to listOf(d))
        assertEquals(Practice.Suggestion("two", Reason.WEAK, 1), Practice.suggest(parts, mapOf(a to State.DUE, c to State.WEAK)))
        assertEquals(Practice.Suggestion("one", Reason.DUE, 2), Practice.suggest(parts, mapOf(a to State.DUE, b to State.DUE, c to State.DUE)))
        // Nothing weak or due: the first part with untried lines.
        assertEquals(Practice.Suggestion("one", Reason.NEW, 1), Practice.suggest(parts, mapOf(a to State.KNOWN)))
        assertEquals(Practice.Suggestion("three", Reason.NEW, 1), Practice.suggest(parts, mapOf(a to State.KNOWN, b to State.KNOWN, c to State.KNOWN)))
        assertNull(Practice.suggest(parts, listOf(a, b, c, d).associateWith { State.KNOWN }))
    }
}

class PracticeDaysTest {
    @Test fun aWeekCountsDaysWithEnoughLines() {
        val w = PracticeDays.week(mapOf(100L to 12L, 103L to 9L, 104L to 10L, 106L to 3L, 90L to 50L), today = 106)
        // Days 100 to 106: 100 and 104 had enough; 103 fell one short; today has 3 so far.
        assertEquals(listOf(true, false, false, false, true, false, false), w.days)
        assertEquals(2, w.practised)
        assertEquals(3, w.today)
    }
}
