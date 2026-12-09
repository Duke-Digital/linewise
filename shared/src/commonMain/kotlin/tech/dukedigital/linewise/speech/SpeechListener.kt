package tech.dukedigital.linewise.speech

import kotlinx.coroutines.flow.Flow

/** One word heard, and when it started, in milliseconds from the start of listening. */
data class HeardWord(val text: String, val startMillis: Long)

/** Everything heard so far in one listening session. Words are upper case, with no punctuation. */
data class Heard(val words: List<HeardWord>) {
    val text: String get() = words.joinToString(" ") { it.text }

    companion object {
        val Nothing = Heard(emptyList())
    }
}

/** Why listening could not start or stopped early. */
class ListenFailure(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason { NO_PERMISSION, MIC_UNAVAILABLE, ENGINE, TURNED_OFF }
}

/**
 * On-device speech recognition. Platforms supply it: the bundled
 * sherpa-onnx model on Android, WAV files in the JVM harness.
 */
interface SpeechListener {
    /** Loads the model ahead of the first [listen], so the user's first turn does not wait for it. */
    suspend fun prepare()

    /**
     * True while the microphone in use cannot hear the app's own voices (a headset or car microphone held in its call
     * profile, with echo cancelling): then spoken commands are listened for during partner lines too.
     */
    val hearsOnlyTheUser: Boolean get() = false

    /**
     * Opens the microphone and emits the growing transcript each time it changes, until the collector is
     * cancelled, which closes the microphone. Fails with [ListenFailure].
     *
     * The first emission is [Heard.Nothing], sent once the microphone is actually delivering audio: the user's turn is
     * timed from then (a Bluetooth headset switching to its call profile gives silence for a second or two first).
     */
    fun listen(): Flow<Heard>
}

/** Turns the model's word-piece tokens into words. A token starting with a space starts a new word. */
object Tokens {
    /** Silence fed to the model before the microphone audio: it loses the first words of speech that starts at once. */
    const val LEAD_IN_MILLIS = 500L

    fun words(tokens: Array<String>, seconds: FloatArray): List<HeardWord> {
        val out = ArrayList<HeardWord>()
        val sb = StringBuilder()
        var start = 0L
        fun flush() {
            if (sb.isNotEmpty()) out += HeardWord(sb.toString(), start)
            sb.setLength(0)
        }
        for (i in tokens.indices) {
            val t = tokens[i]
            if (t.isEmpty()) continue
            if (t[0] == ' ' || sb.isEmpty()) {
                flush()
                start = ((seconds.getOrElse(i) { 0f } * 1000).toLong() - LEAD_IN_MILLIS).coerceAtLeast(0)
            }
            sb.append(t.trim())
        }
        flush()
        return out
    }
}
