package tech.dukedigital.linewise.knowledge

/**
 * The practice streak (optional and off by default), in its soft form: how many of the last
 * [WINDOW] days the user practised, not an unbroken run, so a day off does not wipe it out. A day counts once
 * [MIN_LINES] of the user's lines were run, by voice or timer. Days are numbered from 1970-01-01, local time.
 */
object PracticeDays {
    const val WINDOW = 7
    const val MIN_LINES = 10

    data class Week(
        /** The last [WINDOW] days, oldest first and ending today: true where the day counted. */
        val days: List<Boolean>,
        /** Lines run today so far. */
        val today: Int,
    ) {
        val practised get() = days.count { it }
    }

    /** From each day's line count (days missing ran none). */
    fun week(lines: Map<Long, Long>, today: Long): Week = Week(
        days = (today - WINDOW + 1..today).map { (lines[it] ?: 0) >= MIN_LINES },
        today = (lines[today] ?: 0).toInt(),
    )
}
