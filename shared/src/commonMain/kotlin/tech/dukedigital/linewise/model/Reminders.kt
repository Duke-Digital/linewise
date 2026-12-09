package tech.dukedigital.linewise.model

import tech.dukedigital.linewise.rehearsal.RehearsalScope

/**
 * A practice reminder: on the chosen [days] at [minute] past midnight, local time, a notification
 * offers a rehearsal of [scope]. [label] is the scope's name when it was chosen (null for the whole script). With
 * [untilDay] it stops after that day (days since 1970-01-01), as when it runs daily until off book.
 */
data class Reminder(
    val id: String,
    val script: ScriptId,
    /** Bit 0 is Monday, bit 6 Sunday. */
    val days: Int,
    val minute: Int,
    val scope: RehearsalScope = RehearsalScope.WholeScript,
    val label: String? = null,
    val untilDay: Long? = null,
    val enabled: Boolean = true,
) {
    fun on(weekday: Int) = days and (1 shl weekday) != 0
}

object Reminders {
    const val EVERY_DAY = 0b111_1111
    /** A first reminder's time: early evening, before most rehearsals. */
    const val DEFAULT_MINUTE = 18 * 60

    /** Day of the week of a day counted from 1970-01-01 (a Thursday): 0 is Monday. */
    fun weekday(day: Long): Int = (day + 3).mod(7L).toInt()

    /**
     * When [r] next goes off, as a day and a minute past midnight, after [today] at [minuteNow] (a reminder at this
     * very minute has just gone off, so it is not next). Null when it is off, has no days, or has run its course.
     */
    fun next(r: Reminder, today: Long, minuteNow: Int): Long? {
        if (!r.enabled || r.days and EVERY_DAY == 0) return null
        for (k in 0..7) {
            val day = today + k
            if (r.untilDay != null && day > r.untilDay) return null
            if (k == 0 && r.minute <= minuteNow) continue
            if (r.on(weekday(day))) return day
        }
        return null
    }

    /**
     * True when today already counts as a practice day for the script (the soft streak's threshold, run by voice or
     * timer): a reminder is not needed and stays quiet.
     */
    fun alreadyPractised(linesToday: Long): Boolean = linesToday >= tech.dukedigital.linewise.knowledge.PracticeDays.MIN_LINES

    /** True once a reminder with an end day has passed it: shown as finished, never fired again. */
    fun finished(r: Reminder, today: Long) = r.untilDay != null && r.untilDay < today
}
