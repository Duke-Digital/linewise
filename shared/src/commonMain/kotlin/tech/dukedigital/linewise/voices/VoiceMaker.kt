package tech.dukedigital.linewise.voices

import kotlinx.coroutines.flow.StateFlow
import tech.dukedigital.linewise.rehearsal.Upcoming

/** Making a run's voices before it is played. */
interface VoiceMaker {
    val state: StateFlow<MakeState>

    /** What making [lines] ahead would take, or null when the natural voices are not in use. */
    suspend fun estimate(lines: List<Upcoming>): MakeEstimate?

    /** Makes and stores every line of [lines] not stored yet, in the background. */
    fun start(lines: List<Upcoming>)
    fun cancel()
}

sealed interface MakeState {
    data object Idle : MakeState
    data class Running(val done: Int, val total: Int) : MakeState
    /** [run] counts finished runs, so two runs that made the same number of lines are still two changes of state. */
    data class Finished(val made: Int, val run: Int = 0) : MakeState
}

/**
 * [missing] of [total] lines still to make: about [speechSeconds] of speech, [makeSeconds] on this phone and [bytes]
 * stored. [slow] when this phone makes voices slower than they play, so a run would fall back to the system voice.
 */
data class MakeEstimate(val total: Int, val missing: Int, val speechSeconds: Double, val makeSeconds: Double, val bytes: Long, val slow: Boolean) {
    companion object {
        /** Supertonic says about 14.5 characters a second at normal speed (measured on the bake-off lines). */
        const val CHARS_PER_SECOND = 14.5
        /** Stored AAC, measured on the S24 Ultra: 8.2 KB per second of speech. */
        const val BYTES_PER_SECOND = 8_400L
        /** Until this phone has made a few lines, assume the S24 Ultra's speed. */
        const val DEFAULT_REAL_TIME_FACTOR = 0.45
        /** Slower than this, lines cannot be made while the one before plays. */
        const val SLOW = 0.9
    }
}
