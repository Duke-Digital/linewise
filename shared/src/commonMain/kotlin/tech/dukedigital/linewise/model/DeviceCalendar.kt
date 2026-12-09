package tech.dukedigital.linewise.model

/**
 * An event for the phone's calendar. [day] is a whole day, counted in days since 1970-01-01
 * like a show date; null leaves the day and time to the person in the calendar's own screen (a rehearsal).
 */
data class CalendarEvent(val title: String, val day: Long?)

/**
 * The phone's calendar, through its own "new event" screen: Linewise hands over the event and the person saves it
 * there, so no calendar permission is needed and nothing is read. Null in the container where there is none.
 */
interface DeviceCalendar {
    /** True when some calendar app can take a new event. */
    fun available(): Boolean
    /** Opens the calendar with [event] filled in; false when no calendar app took it. */
    fun add(event: CalendarEvent): Boolean
}
