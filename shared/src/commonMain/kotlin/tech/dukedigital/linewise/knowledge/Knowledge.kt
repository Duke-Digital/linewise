package tech.dukedigital.linewise.knowledge

import tech.dukedigital.linewise.model.ItemId

/**
 * How one attempt at one of the user's lines went. Recorded only when the line
 * was listened for: a timed wait cannot tell whether the user knew it. [score] orders them, worst first.
 */
enum class LineOutcome(val score: Double) {
    /** Tapped past while it was listening. */
    SKIPPED(0.0),
    /** Needed the whole line as a hint. */
    FULL_HINT(0.25),
    /** Started the line over while saying it. */
    REPEATED(0.4),
    /** Needed the next few words as a hint. */
    HINT(0.6),
    FIRST_TRY(1.0),
}

/** [heard] is what voice detection made of the attempt (upper case, no punctuation); null for attempts from before it was kept. */
data class Attempt(val item: ItemId, val atMillis: Long, val outcome: LineOutcome, val heard: String? = null)

/** The user's knowledge of each line they have tried, from 0 to 1. */
object Knowledge {
    /** The newest attempts count most: the last three, weighted 3, 2 and 1. */
    private val WEIGHTS = doubleArrayOf(3.0, 2.0, 1.0)

    /** Below this a tried line is a weak spot. One hint in the last three tries is still not weak; two are. */
    const val WEAK = 0.75

    /** Each tried line's score, from its attempts in any order. */
    fun scores(attempts: List<Attempt>): Map<ItemId, Double> =
        attempts.groupBy { it.item }.mapValues { (_, a) -> score(a.sortedByDescending { it.atMillis }.map { it.outcome }) }

    /** A line's score from its outcomes, newest first. */
    fun score(newestFirst: List<LineOutcome>): Double {
        val recent = newestFirst.take(WEIGHTS.size)
        if (recent.isEmpty()) return 0.0
        var sum = 0.0; var weight = 0.0
        recent.forEachIndexed { k, o -> sum += o.score * WEIGHTS[k]; weight += WEIGHTS[k] }
        return sum / weight
    }

    fun weak(score: Double?) = score != null && score < WEAK

    /** A "how well do I know it" summary of some of the user's lines. */
    fun summary(lines: Collection<ItemId>, scores: Map<ItemId, Double>): Summary {
        val tried = lines.mapNotNull { scores[it] }
        return Summary(
            lines = lines.size,
            tried = tried.size,
            weak = tried.count { it < WEAK },
            // Lines not tried yet count as not known, so the bar only fills by learning every line.
            known = if (lines.isEmpty()) 0.0 else tried.sum() / lines.size,
        )
    }

    data class Summary(val lines: Int, val tried: Int, val weak: Int, val known: Double)
}
