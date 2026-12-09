package tech.dukedigital.linewise.model

import kotlinx.serialization.Serializable

/** The dates a production works toward, in the order they come. */
@Serializable
enum class ShowDateKind { OFF_BOOK, OPENING, CLOSING }

/**
 * One of a script's show dates: a calendar day, counted in days since 1970-01-01, with no time of day and no time
 * zone, so "12 February" stays 12 February wherever the phone is. Shared in packages with the script.
 */
@Serializable
data class ShowDate(val kind: ShowDateKind, val day: Long)

object ShowDates {
    /** The next date still to come (today counts), for the library card; null once the run has closed. */
    fun next(dates: List<ShowDate>, today: Long): ShowDate? =
        dates.filter { it.day >= today }.minWithOrNull(compareBy<ShowDate> { it.day }.thenBy { it.kind.ordinal })

    /**
     * How many lines a day learn all of [linesLeft] by the off-book date: rounded up, and all of them when it is today.
     * Null without an off-book date still to come, or with nothing left to learn.
     */
    fun pace(dates: List<ShowDate>, today: Long, linesLeft: Int): Int? {
        val offBook = dates.firstOrNull { it.kind == ShowDateKind.OFF_BOOK }?.day ?: return null
        if (offBook < today || linesLeft <= 0) return null
        val days = (offBook - today).coerceAtLeast(1)
        return ((linesLeft + days - 1) / days).toInt()
    }

    /** The user's lines not yet known: never tried, or tried and still weak. */
    fun linesLeft(lines: Collection<ItemId>, scores: Map<ItemId, Double>): Int =
        lines.count { id -> scores[id]?.let { it < tech.dukedigital.linewise.knowledge.Knowledge.WEAK } ?: true }

    /**
     * What a package update would change in the receiver's dates: each kind the sender set that differs from the
     * receiver's, with the receiver's own (null when they have none). The receiver's dates are never replaced without
     * their say, and a date the sender cleared is never cleared here.
     */
    fun changes(mine: List<ShowDate>, theirs: List<ShowDate>): List<DateChange> = theirs.mapNotNull { t ->
        val m = mine.firstOrNull { it.kind == t.kind }
        if (m?.day == t.day) null else DateChange(t.kind, m?.day, t.day)
    }.sortedBy { it.kind.ordinal }

    data class DateChange(val kind: ShowDateKind, val mine: Long?, val theirs: Long)
}
