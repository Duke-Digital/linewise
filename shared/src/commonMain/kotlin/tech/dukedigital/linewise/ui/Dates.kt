package tech.dukedigital.linewise.ui

/** A date and time as the phone's locale writes it ("2 Dec 2026, 14:40"). */
expect fun formatDateTime(millis: Long): String

/** A calendar day (days since 1970-01-01) as the phone's locale writes it ("12 Feb 2027"). */
expect fun formatDay(epochDay: Long): String

/** Today in the phone's time zone, as days since 1970-01-01. */
expect fun today(): Long

/** A day of the week, short, in the app's language ("Mon"); 0 is Monday. */
expect fun weekdayShort(weekday: Int): String

/** A day of the week in full ("Monday"), for screen readers; 0 is Monday. */
expect fun weekdayLong(weekday: Int): String

/** The day a week starts on where the user lives: 0 is Monday, 6 Sunday. */
expect fun firstDayOfWeek(): Int

/** A time of day as the user's locale writes it ("18:30", "6:30 PM"). */
expect fun formatTime(minuteOfDay: Int): String

/** Whether the user's locale writes times on a 24-hour clock. */
expect fun is24HourClock(): Boolean
