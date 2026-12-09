package tech.dukedigital.linewise.ui.dates

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import tech.dukedigital.linewise.model.CalendarEvent
import tech.dukedigital.linewise.model.DeviceCalendar
import tech.dukedigital.linewise.model.ShowDate
import tech.dukedigital.linewise.model.ShowDateKind
import kotlin.test.Test
import kotlin.test.assertEquals

/** Show dates and rehearsals go to the phone's calendar through its own screen. */
@OptIn(ExperimentalTestApi::class)
class CalendarTest {
    private class FakeCalendar(val there: Boolean = true, val takes: Boolean = true) : DeviceCalendar {
        val added = mutableListOf<CalendarEvent>()
        override fun available() = there
        override fun add(event: CalendarEvent): Boolean { added += event; return takes }
    }

    private val dates = listOf(ShowDate(ShowDateKind.OFF_BOOK, 20_012), ShowDate(ShowDateKind.OPENING, 20_040))

    @Test fun setDatesAndARehearsalGoToTheCalendar() = runDesktopComposeUiTest(1080, 2400) {
        val calendar = FakeCalendar()
        setContent {
            CompositionLocalProvider(LocalCalendar provides calendar) {
                ShowDatesSheet("A Sample Play", dates, onSet = { _, _ -> }, onDismiss = {})
            }
        }
        // One button for each date that is set; closing has none.
        onAllNodesWithContentDescription("to your calendar", substring = true).assertCountEquals(2)
        onAllNodes(hasContentDescription("Add the Opening night date to your calendar")).onFirst().performClick()
        onNodeWithText("Add rehearsal date…").performClick()
        assertEquals(
            listOf(CalendarEvent("A Sample Play: opening night", 20_040), CalendarEvent("A Sample Play: rehearsal", null)),
            calendar.added,
        )
    }

    @Test fun noCalendarAppHidesTheButtons() = runDesktopComposeUiTest(1080, 2400) {
        setContent {
            CompositionLocalProvider(LocalCalendar provides FakeCalendar(there = false)) {
                ShowDatesSheet("A Sample Play", dates, onSet = { _, _ -> }, onDismiss = {})
            }
        }
        onAllNodesWithContentDescription("to your calendar", substring = true).assertCountEquals(0)
        onAllNodes(hasText("Add rehearsal date…")).assertCountEquals(0)
    }

    @Test fun aCalendarThatRefusesSaysSo() = runDesktopComposeUiTest(1080, 2400) {
        setContent {
            CompositionLocalProvider(LocalCalendar provides FakeCalendar(takes = false)) {
                ShowDatesSheet("A Sample Play", dates, onSet = { _, _ -> }, onDismiss = {})
            }
        }
        onNodeWithText("Add rehearsal date…").performClick()
        onNodeWithText("No calendar app on this device takes new events.").assertExists()
    }
}
