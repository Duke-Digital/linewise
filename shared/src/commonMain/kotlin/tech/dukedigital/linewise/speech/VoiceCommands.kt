package tech.dukedigital.linewise.speech

/**
 * Spoken commands (asked 2026-12-01): with the headset microphone in use, the headset is in its call
 * profile and its taps no longer reach the media session, so the user says what the taps would do. "Line" is the
 * theatre's own call for a prompt.
 */
enum class VoiceCommand {
    /** The next words of the user's line; again, the rest of it. */
    LINE,
    /** The cue again (on the user's turn), or the line again. */
    AGAIN,
    /** Past the user's line. */
    SKIP,
    /** The line before. */
    BACK,
    /** Pause, still listening for [GO]. */
    HOLD,
    /** Carry on after [HOLD]. */
    GO,
}

object VoiceCommands {
    /** What the recogniser writes (upper case, no punctuation), as one or two words, and the command it is. */
    private val PHRASES: Map<List<String>, VoiceCommand> = buildMap {
        fun say(command: VoiceCommand, vararg phrases: String) = phrases.forEach { put(it.split(' '), command) }
        say(VoiceCommand.LINE, "LINE", "LINE PLEASE", "PROMPT")
        say(VoiceCommand.AGAIN, "AGAIN", "REPEAT", "ONE MORE")
        say(VoiceCommand.SKIP, "SKIP", "SKIP IT", "NEXT")
        say(VoiceCommand.BACK, "BACK", "GO BACK")
        say(VoiceCommand.HOLD, "HOLD", "HOLD PLEASE", "PAUSE")
        say(VoiceCommand.GO, "GO ON", "RESUME", "PLAY", "CONTINUE", "CARRY ON")
    }

    /** A command must follow at least this much quiet after any earlier word, so it is not the end of a sentence. */
    const val GAP_BEFORE_MILLIS = 700L

    /** A command found at the end of what was heard, and how many of the heard words it takes. */
    data class Found(val command: VoiceCommand, val words: Int)

    /**
     * The command said on its own at the end of [heard]: its one or two words come at the start of listening or after
     * [GAP_BEFORE_MILLIS] of quiet. The caller waits for quiet after it. When [line] (the words of the user's line not
     * yet said, as [Normalise.keys] gives them) starts with the same word, it is the line and not a command: a line
     * that is "Hold!" is said, not obeyed.
     */
    fun trailing(heard: Heard, line: List<String> = emptyList(), allowed: Set<VoiceCommand> = VoiceCommand.entries.toSet()): Found? {
        val words = heard.words
        for (n in 2 downTo 1) {
            if (words.size < n) continue
            val tail = words.takeLast(n)
            val command = PHRASES[tail.map { it.text.uppercase() }] ?: continue
            if (command !in allowed) continue
            val before = words.getOrNull(words.size - n - 1)
            if (before != null && tail.first().startMillis - before.startMillis < GAP_BEFORE_MILLIS) continue
            if (line.isNotEmpty() && Normalise.keys(tail.first().text).any { it == line.first() }) continue
            return Found(command, n)
        }
        return null
    }
}
