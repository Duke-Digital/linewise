package tech.dukedigital.linewise

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import tech.dukedigital.linewise.model.Reminder
import tech.dukedigital.linewise.model.Reminders
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Practice reminder alarms. Each reminder has one alarm, at its next time. A window of a few
 * minutes lets the phone batch it with other wake-ups; exact alarms need a special permission and a reminder does
 * not need to be on the minute.
 */
object ReminderScheduler {
    private const val WINDOW_MILLIS = 5 * 60_000L
    private const val PREFS = "reminders"
    private const val KEY_SCHEDULED = "scheduled"

    /** Sets each reminder's next alarm and cancels those of reminders gone or switched off. */
    @Synchronized
    fun schedule(context: Context, reminders: List<Reminder>) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val zone = ZoneId.systemDefault()
        val now = java.time.ZonedDateTime.now(zone)
        val today = now.toLocalDate().toEpochDay()
        val minuteNow = now.hour * 60 + now.minute
        val scheduled = mutableSetOf<String>()
        for (r in reminders) {
            val day = Reminders.next(r, today, minuteNow) ?: continue
            val at = LocalDate.ofEpochDay(day).atTime(LocalTime.of(r.minute / 60, r.minute % 60)).atZone(zone).toInstant().toEpochMilli()
            alarms.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MILLIS, fire(context, r.id))
            scheduled += r.id
            android.util.Log.i("Linewise.Remind", "Reminder ${r.id} next at ${java.time.Instant.ofEpochMilli(at)}")
        }
        prefs.getStringSet(KEY_SCHEDULED, emptySet()).orEmpty().filter { it !in scheduled }.forEach { gone -> alarms.cancel(fire(context, gone)) }
        prefs.edit().putStringSet(KEY_SCHEDULED, scheduled).apply()
    }

    /** One alarm per reminder: told apart by its data URI, which also carries the reminder's ID. */
    fun fire(context: Context, id: String): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_FIRE).setData(Uri.fromParts("linewise-reminder", id, null)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
