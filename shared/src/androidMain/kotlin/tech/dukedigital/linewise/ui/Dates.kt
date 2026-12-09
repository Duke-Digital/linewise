package tech.dukedigital.linewise.ui

import java.text.DateFormat
import java.util.Date

actual fun formatDateTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

actual fun formatDay(epochDay: Long): String =
    java.time.LocalDate.ofEpochDay(epochDay).format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))

actual fun today(): Long = java.time.LocalDate.now().toEpochDay()

actual fun weekdayShort(weekday: Int): String =
    java.time.DayOfWeek.of(weekday + 1).getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())

actual fun weekdayLong(weekday: Int): String =
    java.time.DayOfWeek.of(weekday + 1).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())

actual fun firstDayOfWeek(): Int = java.time.temporal.WeekFields.of(java.util.Locale.getDefault()).firstDayOfWeek.value - 1

/**
 * The phone's own 12- or 24-hour setting (Settings > Date and time), which can differ from what its language
 * suggests. Set by the app at start-up, since it needs a context; until then, the language decides.
 */
@Volatile var systemClock24Hour: (() -> Boolean)? = null

actual fun is24HourClock(): Boolean = systemClock24Hour?.invoke()
    ?: ((java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) as? java.text.SimpleDateFormat)?.toPattern()?.contains('H') ?: false)

actual fun formatTime(minuteOfDay: Int): String {
    // The locale's own way of writing an hour and minute, on the clock the user chose ("18:30", "6:30 PM", "18 h 30").
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), if (is24HourClock()) "Hm" else "hma")
    return java.time.LocalTime.of(minuteOfDay / 60, minuteOfDay % 60).format(java.time.format.DateTimeFormatter.ofPattern(pattern))
}
