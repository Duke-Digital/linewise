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

actual fun formatTime(minuteOfDay: Int): String =
    java.time.LocalTime.of(minuteOfDay / 60, minuteOfDay % 60).format(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT))

actual fun is24HourClock(): Boolean =
    (java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) as? java.text.SimpleDateFormat)?.toPattern()?.contains('H') ?: false
