package tech.dukedigital.linewise

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import java.time.LocalDate
import java.time.ZoneId
import tech.dukedigital.linewise.model.CalendarEvent
import tech.dukedigital.linewise.model.DeviceCalendar

/** "Add to calendar" through the calendar app's insert screen: no permission, nothing read. */
class AndroidCalendar(private val context: Context) : DeviceCalendar {
    private fun intent(event: CalendarEvent): Intent =
        Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, event.title)
            .apply {
                event.day?.let { day ->
                    // An all-day event, given by local noon: calendars that read the time in the phone's zone and
                    // those that read it in UTC both land on the same day (midnight would slip a day in one of them).
                    // No end: the calendar makes it one day long.
                    val noon = LocalDate.ofEpochDay(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, noon)
                }
            }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    override fun available(): Boolean =
        intent(CalendarEvent("", null)).resolveActivity(context.packageManager) != null

    override fun add(event: CalendarEvent): Boolean = try {
        context.startActivity(intent(event))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
