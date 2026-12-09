package tech.dukedigital.linewise.knowledge

import tech.dukedigital.linewise.model.ItemId

/**
 * What to practise next.
 * A light spaced repetition: a line known on the first try comes back for a refresher after a gap that grows with
 * each first try in a row; weak spots and lines never tried are always waiting.
 */
object Practice {
    const val DAY = 86_400_000L

    /** Days until a refresher, by the run of first tries ending with the newest: 1 or fewer, 2, 3, 4, 5 or more. */
    private val REFRESH_DAYS = intArrayOf(1, 3, 7, 14, 30)

    enum class State {
        /** Never listened for. */
        NEW,
        /** Tried, and scoring under [Knowledge.WEAK]. */
        WEAK,
        /** Known when last tried, and that was long enough ago for a refresher. */
        DUE,
        /** Known, and tried recently enough. */
        KNOWN,
    }

    /** When a tried line wants a refresher, from its attempts newest first. */
    fun dueAt(newestFirst: List<Attempt>): Long {
        val run = newestFirst.takeWhile { it.outcome == LineOutcome.FIRST_TRY }.size
        return newestFirst.first().atMillis + REFRESH_DAYS[(run - 1).coerceIn(0, REFRESH_DAYS.lastIndex)] * DAY
    }

    /** Each tried line's state at [now]; lines missing from the map are [State.NEW]. */
    fun states(attempts: List<Attempt>, now: Long): Map<ItemId, State> =
        attempts.groupBy { it.item }.mapValues { (_, a) ->
            val newest = a.sortedByDescending { it.atMillis }
            when {
                Knowledge.weak(Knowledge.score(newest.map { it.outcome })) -> State.WEAK
                now >= dueAt(newest) -> State.DUE
                else -> State.KNOWN
            }
        }

    /** The earliest time a known line comes due, or null when none is waiting for a refresher. */
    fun nextDue(attempts: List<Attempt>, lines: Collection<ItemId>, now: Long): Long? {
        val wanted = lines.toSet()
        return attempts.filter { it.item in wanted }.groupBy { it.item }.values
            .map { dueAt(it.sortedByDescending { a -> a.atMillis }) }.filter { it > now }.minOrNull()
    }

    enum class Reason { WEAK, DUE, NEW }

    /** Practise [part] next, because [count] of its lines are [reason]. */
    data class Suggestion<T>(val part: T, val reason: Reason, val count: Int)

    /**
     * Picks the part of the script to practise next from [parts] (each with the user's lines in it, in script
     * order): the one with the most weak spots; else the one with the most lines due for a refresher; else the
     * first with lines never tried, so new material is learnt in order. Null when everything is known and fresh.
     */
    fun <T> suggest(parts: List<Pair<T, List<ItemId>>>, states: Map<ItemId, State>): Suggestion<T>? {
        fun count(lines: List<ItemId>, s: State) = lines.count { (states[it] ?: State.NEW) == s }
        for ((reason, state) in listOf(Reason.WEAK to State.WEAK, Reason.DUE to State.DUE)) {
            // maxBy keeps the first of equals, so ties go to the earlier part.
            val best = parts.map { (p, lines) -> p to count(lines, state) }.filter { it.second > 0 }.maxByOrNull { it.second }
            if (best != null) return Suggestion(best.first, reason, best.second)
        }
        return parts.firstOrNull { (_, lines) -> count(lines, State.NEW) > 0 }
            ?.let { (p, lines) -> Suggestion(p, Reason.NEW, count(lines, State.NEW)) }
    }
}
