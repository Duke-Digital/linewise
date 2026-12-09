package tech.dukedigital.linewise.rehearsal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeoutOrNull
import tech.dukedigital.linewise.speech.VoiceCommand
import tech.dukedigital.linewise.speech.VoiceCommands
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tech.dukedigital.linewise.knowledge.LineOutcome
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.speech.Heard
import tech.dukedigital.linewise.speech.LineMatcher
import tech.dukedigital.linewise.speech.ListenFailure
import tech.dukedigital.linewise.speech.SpeechListener

/**
 * The platform's speech output. [speak] suspends until the text has been spoken, and is cancelled to stop it.
 * [onWord] reports the character range being spoken, when the engine provides it (word highlighting).
 */
interface Voice {
    suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit)

    /** [speak] for a line that may have its own voice or be a chorus (group lines); a voice that cannot ignores those. */
    suspend fun speak(line: Upcoming, speed: Float, onWord: (IntRange) -> Unit) = speak(line.text, line.speaker, speed, onWord)

    fun stop()

    /** A short tone: a spoken command was taken. Silent where the platform has no player. */
    suspend fun chime() {}

    /**
     * The lines about to be spoken, the next one first: a voice that generates audio can start on them
     * while the current line plays. Called before each cue; a voice that speaks live ignores it.
     */
    fun prepare(upcoming: List<Upcoming>) {}
}

/**
 * A line the rehearsal is about to speak: its text exactly as it will be passed to [Voice.speak], and who says it.
 * [voiceId] is a natural voice that says it instead of [speaker]'s (a group's own voice). [together] are other
 * characters saying it at the same time in their own voices: the same words, or with [split],
 * each a different sentence of it.
 */
data class Upcoming(
    val text: String,
    val speaker: CharacterId?,
    val voiceId: String? = null,
    val together: List<CharacterId> = emptyList(),
    val split: Boolean = false,
)

/** One listened-for attempt at one of the user's lines: how it went and what voice detection heard (upper case). */
data class LineResult(val item: ItemId, val outcome: LineOutcome, val heard: String)

/**
 * One voice the user can pick for a character. A system voice is shown as "Voice [number] ([region])"; a natural voice
 * by its [name], with [female] and [register].
 */
data class VoiceOption(
    val id: String,
    val number: Int,
    val region: String,
    val name: String? = null,
    val female: Boolean? = null,
    val register: tech.dukedigital.linewise.voices.Register? = null,
)

/** The voices the user can choose from in the cast screen, and a way to hear one. */
interface VoiceCatalog {
    /** The voices rehearsal will use now: the natural voices while they are on, otherwise the phone's own. */
    suspend fun voices(): List<VoiceOption>

    /**
     * Gives each character in the cast its voice: their chosen one, or an automatic one, which keeps characters who
     * talk to each other apart ([items] is the script). Call when the cast or script changes.
     */
    fun assign(cast: List<tech.dukedigital.linewise.model.Character>, items: List<tech.dukedigital.linewise.model.Item> = emptyList())

    /** The phone's own voices, which say lines while natural voices are off or not ready (the same as [voices] without them). */
    suspend fun phoneVoices(): List<VoiceOption> = voices()

    /** Says [text] in [character]'s phone voice. */
    suspend fun samplePhone(
        text: String,
        character: tech.dukedigital.linewise.model.Character,
        cast: List<tech.dukedigital.linewise.model.Character>,
        items: List<tech.dukedigital.linewise.model.Item> = emptyList(),
    ) = sample(text, character, cast, items)

    /** Says [text] as [character] would sound in rehearsal, given the whole [cast] and script for automatic voices. */
    suspend fun sample(
        text: String,
        character: tech.dukedigital.linewise.model.Character,
        cast: List<tech.dukedigital.linewise.model.Character>,
        items: List<tech.dukedigital.linewise.model.Item> = emptyList(),
    )

    /** The voice "Automatic" gives [character], for the cast screen to name it; null when it cannot say. */
    fun automatic(
        character: tech.dukedigital.linewise.model.Character,
        cast: List<tech.dukedigital.linewise.model.Character>,
        items: List<tech.dukedigital.linewise.model.Item>,
    ): VoiceOption? = null

    /** Says [text] exactly as written in a natural voice, for trying a respelling; nothing without them. */
    suspend fun sayAsWritten(text: String) {}

    /** Whether rehearsal is using the natural voices now (downloaded and turned on). */
    val natural: Boolean get() = false

    /**
     * Says [line] as rehearsal would: in its own voice if it has one, as a chorus if it is one (a group's lines).
     * A catalog without those says it as [Upcoming.speaker].
     */
    suspend fun sampleLine(line: Upcoming, cast: List<tech.dukedigital.linewise.model.Character>, items: List<tech.dukedigital.linewise.model.Item> = emptyList()) {
        cast.firstOrNull { it.id == line.speaker }?.let { sample(line.text, it, cast, items) }
    }

    fun stopSample()
}

enum class Phase { IDLE, SPEAKING, WAITING, DONE }

data class RehearsalState(
    val cues: List<Cue> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val phase: Phase = Phase.IDLE,
    /** While waiting on the user's line: how long the whole wait is, and how much is left. */
    val waitTotalMillis: Long = 0,
    val waitLeftMillis: Long = 0,
    /** The word being spoken in the current line, when known. */
    val word: IntRange? = null,
    /** The user tapped to reveal their masked line. */
    val revealed: Boolean = false,
    /** The user's turn is listening for the line (voice detection), not timed. */
    val listening: Boolean = false,
    /** While listening: the part of the line heard so far, as a character range of the cue's text. */
    val said: IntRange? = null,
    /** Inside [said]: line words not heard (misheard or skipped), as character ranges of the cue's text. */
    val missed: List<IntRange> = emptyList(),
    /** Hints given on this turn: 0 none, 1 the next words, 2 the whole line. */
    val hint: Int = 0,
    /** With a hint, the line may be shown up to here (a character index of the cue's text), even when masked. */
    val hintThrough: Int? = null,
    /** Paused by a spoken "hold": still listening, for a few minutes, for "go on". */
    val heldByVoice: Boolean = false,
    /** Why the last turn fell back to a timed wait, until listening works again. */
    val listenProblem: tech.dukedigital.linewise.speech.ListenFailure.Reason? = null,
    val settings: RehearsalSettings = RehearsalSettings(),
    /** A weak spots run: only these of the user's lines, each with its cue. Null for a normal run. */
    val only: Set<ItemId>? = null,
) {
    val current: Cue? get() = cues.getOrNull(index)
}

/**
 * Runs a rehearsal. Partner lines are spoken; the user's lines are listened for or get a timed
 * wait, or are spoken at the user's speed in Listen mode. Cue-only mode speaks only the partner line before each of
 * the user's lines. Directions are skipped unless the narrator is on; headings are
 * shown, not spoken. Every control works at any moment: the running step is cancelled and the loop resumes.
 */
class RehearsalEngine(
    private val scope: CoroutineScope,
    private val voice: Voice,
    /** Voice detection; null where the platform has none, and then every turn is timed. */
    private val listener: SpeechListener? = null,
) {
    private val _state = MutableStateFlow(RehearsalState())
    val state: StateFlow<RehearsalState> = _state.asStateFlow()
    private var job: Job? = null
    /** Listening for "go on" after a spoken "hold". */
    private var resumeJob: Job? = null
    /** For Cue-only mode: the cues it plays (see [RehearsalPlan.cueOnly]). */
    private var cueOnly = BooleanArray(0)
    /** For a weak spots run: the cues it plays. */
    private var focus: BooleanArray? = null
    /** Lines the user started over while saying them, in this run (by cue index). */
    private val restarted = HashSet<Int>()

    private val _outcomes = MutableSharedFlow<LineResult>(extraBufferCapacity = 64)
    /** How each of the user's lines went, when it was listened for. */
    val outcomes: SharedFlow<LineResult> = _outcomes.asSharedFlow()
    /** Everything heard so far on the current turn, for the attempt record when the user skips. */
    private var heardThisTurn = Heard.Nothing

    private val _practised = MutableSharedFlow<ItemId>(extraBufferCapacity = 64)
    /** Each of the user's lines whose turn ran to the end, by voice or timer (not skipped): for practice days. */
    val practised: SharedFlow<ItemId> = _practised.asSharedFlow()

    /**
     * Loads a run. With [only], it is a weak spots run: just those of the user's lines, each with its cue, and
     * [startAt] moves on to the first of them.
     */
    fun load(cues: List<Cue>, settings: RehearsalSettings, startAt: Int = 0, only: Set<ItemId>? = null) {
        stopLoop()
        cueOnly = RehearsalPlan.cueOnly(cues)
        focus = only?.let { o -> RehearsalPlan.cueOnly(cues) { it.item in o } }
        restarted.clear()
        var start = startAt.coerceIn(0, (cues.size - 1).coerceAtLeast(0))
        focus?.let { f -> start = (start until cues.size).firstOrNull { f[it] && cues[it].kind == Cue.Kind.LINE } ?: start }
        _state.value = RehearsalState(cues, start, settings = settings.clamped(), only = only)
        // A generating voice starts on the first lines now, before play is pressed (it loads its model too).
        voice.prepare(upcoming(start, _state.value.settings))
    }

    fun updateSettings(settings: RehearsalSettings) {
        _state.value = _state.value.copy(settings = settings.clamped())
    }

    fun play() {
        stopResumeListening()
        val s = _state.value
        if (s.cues.isEmpty()) return
        if (s.phase == Phase.DONE) { restarted.clear(); _state.value = s.copy(index = 0, phase = Phase.IDLE) }
        _state.value = _state.value.copy(playing = true)
        // Whoever watches "playing" may have paused straight away (audio focus refused): then no loop.
        if (_state.value.playing) startLoop()
    }

    fun pause() = halt(held = false)

    /** Pauses; [held] says a spoken "hold" listens on, set in the same change so the headset microphone is kept. */
    private fun halt(held: Boolean) {
        resumeJob?.cancel()
        resumeJob = null
        stopLoop()
        _state.value = _state.value.copy(playing = false, heldByVoice = held, phase = if (_state.value.phase == Phase.DONE) Phase.DONE else Phase.IDLE, word = null, listening = false, said = null, missed = emptyList(), hint = 0, hintThrough = null)
    }

    fun toggle() = if (_state.value.playing) pause() else play()

    /** Moves to a cue; keeps playing if it was playing. */
    fun jumpTo(index: Int) {
        val s = _state.value
        if (s.cues.isEmpty()) return
        // Going back while saying a line (Repeat line, or back to its cue) means starting it over.
        if (s.listening && index <= s.index) restarted += s.index
        val wasPlaying = s.playing
        stopLoop()
        _state.value = s.copy(index = index.coerceIn(0, s.cues.lastIndex), phase = Phase.IDLE, word = null, revealed = false, waitLeftMillis = 0, waitTotalMillis = 0, listening = false, said = null, missed = emptyList(), hint = 0, hintThrough = null)
        if (wasPlaying) { _state.value = _state.value.copy(playing = true); if (_state.value.playing) startLoop() }
    }

    fun next() = jumpTo(nextPlayable(_state.value.index + 1, forward = true) ?: _state.value.index)
    fun previous() = jumpTo(nextPlayable(_state.value.index - 1, forward = false) ?: 0)
    fun restartLine() = jumpTo(_state.value.index)

    /**
     * Again (car and drive mode): on the user's line, back to the cue before it, so the cue is heard
     * again and then the line is waited for again; on anyone else's line, that line from its start. While paused it
     * plays as well: otherwise, paused on a partner's line, Again would move nowhere and say nothing.
     */
    fun again() {
        if (_state.value.current?.mine == true) previous() else restartLine()
        if (!_state.value.playing) play()
    }

    /** To the next act, scene or song heading after the current cue; nothing when there is none. */
    fun nextScene() {
        val s = _state.value
        val i = (s.index + 1 until s.cues.size).firstOrNull { s.cues[it].kind == Cue.Kind.HEADING } ?: return
        jumpTo(i)
    }

    /** While waiting on the user: done, move on (tap to skip). */
    fun skipWait() {
        val s = _state.value
        if (s.phase != Phase.WAITING) return
        s.current?.takeIf { s.listening }?.let { _outcomes.tryEmit(LineResult(it.item, LineOutcome.SKIPPED, heardThisTurn.text)) }
        val n = nextPlayable(s.index + 1, forward = true)
        if (n != null) { jumpTo(n); return }
        // Nothing after it is played: the rehearsal is over (not the same line again).
        stopLoop()
        _state.value = s.copy(playing = false, phase = Phase.DONE, word = null, waitLeftMillis = 0, waitTotalMillis = 0, listening = false, said = null, missed = emptyList(), hint = 0, hintThrough = null)
    }

    fun reveal() { _state.value = _state.value.copy(revealed = true) }

    fun stop() {
        stopResumeListening()
        stopLoop()
        _state.value = _state.value.copy(playing = false, phase = Phase.IDLE, word = null)
    }

    private fun stopResumeListening() {
        resumeJob?.cancel()
        resumeJob = null
        if (_state.value.heldByVoice) _state.value = _state.value.copy(heldByVoice = false)
    }

    /**
     * A spoken "hold": pause, then listen for up to [RESUME_LISTEN_MILLIS] for "go on" (or "again" or "back", which
     * also carry on). Pressing play or pause meanwhile ends the listening.
     */
    fun pauseByVoice() {
        halt(held = listener != null)
        if (listener == null) return
        resumeJob = scope.launch {
            val c = withTimeoutOrNull(RESUME_LISTEN_MILLIS) { listenForCommand(setOf(VoiceCommand.GO, VoiceCommand.AGAIN, VoiceCommand.BACK)) }
            resumeJob = null
            _state.value = _state.value.copy(heldByVoice = false)
            when (c) {
                VoiceCommand.GO -> { voice.chime(); play() }
                VoiceCommand.AGAIN -> { voice.chime(); again(); play() }
                VoiceCommand.BACK -> { voice.chime(); previous(); play() }
                else -> {}
            }
        }
    }

    /**
     * Listens until one of [allowed] is said on its own and followed by quiet; null when listening fails. Used where
     * the line is not being listened for: while held, and during partner lines with the headset microphone.
     */
    private suspend fun listenForCommand(allowed: Set<VoiceCommand>): VoiceCommand? = coroutineScope {
        val l = listener ?: return@coroutineScope null
        val latest = MutableStateFlow(Heard.Nothing)
        var failed = false
        val hearing = launch {
            try { l.listen().collect { latest.value = it } } catch (e: ListenFailure) { failed = true }
        }
        var heard = Heard.Nothing
        var still = 0L
        try {
            while (!failed) {
                delay(TICK)
                val now = latest.value
                if (now != heard) { heard = now; still = 0 } else still += TICK
                if (still >= COMMAND_QUIET) VoiceCommands.trailing(heard, allowed = allowed)?.let { return@coroutineScope it.command }
            }
            null
        } finally {
            hearing.cancel()
        }
    }

    /** Listens for commands while partners speak; runs across their lines until the user's turn, a stop or a jump. */
    private var partnerCommands: Job? = null

    private fun stopPartnerCommands() {
        partnerCommands?.cancel()
        partnerCommands = null
    }

    /**
     * With the headset (or car) microphone, which does not hear the voices, commands work while partners speak too
     *; on the phone's own microphone it would hear their lines. One listener spans a run of
     * partner lines: a headset microphone opened afresh takes up to a second to give real audio (seen on Galaxy Buds,
     * 2026-12-07), which swallowed commands on short lines, and one said as a line ended was lost with its listener.
     */
    private fun listenThroughPartners(settings: RehearsalSettings) {
        val l = listener
        if (l == null || !settings.voiceDetection || !settings.voiceCommands || !l.hearsOnlyTheUser) return stopPartnerCommands()
        if (partnerCommands?.isActive == true) return
        partnerCommands = scope.launch {
            val c = listenForCommand(setOf(VoiceCommand.HOLD, VoiceCommand.AGAIN, VoiceCommand.BACK, VoiceCommand.SKIP)) ?: return@launch
            // Detached first, so the jump the command makes does not cancel its own tone.
            if (partnerCommands === coroutineContext[Job]) partnerCommands = null
            voice.chime()
            when (c) {
                VoiceCommand.AGAIN -> again()
                VoiceCommand.BACK -> previous()
                VoiceCommand.SKIP -> if (_state.value.phase == Phase.WAITING) skipWait() else next()
                VoiceCommand.HOLD -> pauseByVoice()
                else -> {}
            }
        }
    }

    /** A command heard during the run (not while held): a tone, then what it asks. Ends the current turn. */
    private suspend fun obey(c: VoiceCommand) {
        voice.chime()
        when (c) {
            VoiceCommand.AGAIN -> again()
            VoiceCommand.BACK -> previous()
            VoiceCommand.SKIP -> if (_state.value.phase == Phase.WAITING) skipWait() else next()
            VoiceCommand.HOLD -> pauseByVoice()
            VoiceCommand.LINE, VoiceCommand.GO -> return
        }
        // Each of these moved or stopped the run, which cancels this turn.
        awaitCancellation()
    }

    private fun startLoop() {
        job?.cancel()
        heardSome = false
        job = scope.launch {
            while (isActive) {
                val s = _state.value
                // Never runs on while paused, whatever paused it.
                if (!s.playing) return@launch
                val cue = s.cues.getOrNull(s.index)
                if (cue == null) {
                    stopPartnerCommands()
                    _state.value = s.copy(playing = false, phase = Phase.DONE, word = null)
                    return@launch
                }
                voice.prepare(upcoming(s.index, s.settings))
                run(cue, s.settings)
                // A stopped loop (pause, Again, a jump) never moves on, even if a voice let the stop pass.
                if (!isActive) return@launch
                // Advance only if nothing moved us meanwhile.
                val now = _state.value
                if (now.index == s.index) _state.value = now.copy(index = s.index + 1, revealed = false, word = null, phase = Phase.IDLE, listening = false, said = null, missed = emptyList(), hint = 0, hintThrough = null)
            }
        }
    }

    /** Whether the cue at [index] is played in the current mode; Cue-only passes over most of the script. */
    fun plays(index: Int): Boolean {
        focus?.let { return it.getOrElse(index) { true } }
        return _state.value.settings.mode != RehearsalMode.CUE_ONLY || cueOnly.getOrElse(index) { true }
    }

    /** What a cue does when its turn comes: nothing, the user's turn, or a line spoken by someone. */
    private sealed interface Turn {
        data object Silent : Turn
        data object User : Turn
        data class Spoken(
            val speaker: CharacterId?, val mine: Boolean, val voiceId: String? = null,
            val together: List<CharacterId> = emptyList(), val split: Boolean = false,
        ) : Turn
    }

    private fun turnOf(index: Int, cue: Cue, settings: RehearsalSettings): Turn {
        if (!plays(index)) return Turn.Silent
        return when (cue.kind) {
            Cue.Kind.HEADING -> Turn.Silent
            Cue.Kind.DIRECTION -> if (settings.readDirections || (settings.readMyDirections && cue.aboutMe)) Turn.Spoken(null, false) else Turn.Silent
            Cue.Kind.LINE -> when {
                cue.sung && settings.skipSung && !cue.mine -> Turn.Silent
                cue.mine && settings.mode != RehearsalMode.LISTEN && !(cue.shared && settings.partnersSayShared) -> Turn.User
                cue.mine && settings.mode == RehearsalMode.LISTEN -> together(cue, settings, cue.speakers, Turn.Spoken(cue.speakers.firstOrNull(), true))
                // A shared line spoken by a partner: the first speaker the user does not play.
                else -> together(cue, settings, cue.speakers.filter { it !in cue.mySpeakers }, Turn.Spoken(cue.partner, false))
            }
        }
    }

    /**
     * A line said by several of [voices] at once, in up to [RehearsalPlan.MAX_VOICES] of their own voices: a named
     * group's line when the group says so, another shared line ("ALL", "FARMER, WIFE") when the setting does, and a
     * line marked as different sentences always. Otherwise one voice says it, a group's own voice where it has one.
     */
    private fun together(cue: Cue, settings: RehearsalSettings, voices: List<CharacterId>, t: Turn.Spoken): Turn.Spoken {
        val many = voices.size >= 2
        val chorus = many && (cue.split || (cue.group?.chorus ?: settings.chorusShared))
        val others = if (chorus) voices.filter { it != t.speaker }.take(RehearsalPlan.MAX_VOICES - 1) else emptyList()
        return t.copy(voiceId = cue.group?.voiceId, together = others, split = cue.split && others.isNotEmpty())
    }

    /** Every line the loaded run would speak, in order: what making voices ahead makes. */
    fun spokenLines(): List<Upcoming> = upcoming(0, _state.value.settings, Int.MAX_VALUE, Int.MAX_VALUE)

    /** The next [UPCOMING] lines to be spoken from [from] on, for [Voice.prepare]. */
    private fun upcoming(from: Int, settings: RehearsalSettings, max: Int = UPCOMING, scan: Int = UPCOMING_SCAN): List<Upcoming> {
        val cues = _state.value.cues
        val out = ArrayList<Upcoming>(minOf(max, cues.size))
        var i = from
        while (i < cues.size && out.size < max && i - from < scan) {
            val t = turnOf(i, cues[i], settings)
            if (t is Turn.Spoken) out += Upcoming(cues[i].spoken(settings.readAsides).first, t.speaker, t.voiceId, t.together, t.split)
            i++
        }
        return out
    }

    /** Whether anything has been heard in this run yet: the first line comes without a pause. */
    private var heardSome = false

    private suspend fun run(cue: Cue, settings: RehearsalSettings) {
        when (val t = turnOf(_state.value.index, cue, settings)) {
            Turn.Silent -> return
            Turn.User -> { stopPartnerCommands(); waitFor(cue, settings); _practised.tryEmit(cue.item); heardSome = true }
            is Turn.Spoken -> {
                val speed = if (t.mine) settings.mySpeed else settings.partnerSpeed
                listenThroughPartners(settings)
                if (heardSome && !cue.cutShort && settings.lineGapMillis > 0) delay((settings.lineGapMillis / speed).toLong())
                speak(cue, t, speed)
                heardSome = true
            }
        }
    }

    private suspend fun speak(cue: Cue, t: Turn.Spoken, speed: Float) {
        _state.value = _state.value.copy(phase = Phase.SPEAKING, word = null)
        val (text, map) = cue.spoken(_state.value.settings.readAsides)
        if (text.isBlank()) return
        // A line that gets cut off stops shortly into its last word, so the next cue comes straight in.
        val lastWord = if (cue.cutShort) Regex("""[\p{L}\p{N}'’]+""").findAll(text).lastOrNull()?.range?.first else null
        try {
            coroutineScope {
                var cutter: Job? = null
                lateinit var speaking: Job
                speaking = launch {
                    voice.speak(Upcoming(text, t.speaker, t.voiceId, t.together, t.split), speed) { range ->
                        // The voice reports positions in the spoken text; highlight the same word in the displayed line.
                        val first = map.getOrNull(range.first) ?: return@speak
                        val last = map.getOrNull(range.last.coerceAtMost(map.size - 1)) ?: return@speak
                        _state.value = _state.value.copy(word = first..last)
                        if (lastWord != null && range.first >= lastWord && cutter == null) {
                            // Cancelling the speech (not this scope) stops the voice and moves on.
                            cutter = this@coroutineScope.launch { delay((CUT_INTO_LAST_WORD / speed).toLong()); speaking.cancel() }
                        }
                    }
                }
                speaking.join()
                cutter?.cancel()
            }
        } finally {
            _state.value = _state.value.copy(word = null)
        }
    }

    /** The user's turn: listened for when voice detection can run, otherwise timed. */
    private suspend fun waitFor(cue: Cue, settings: RehearsalSettings) {
        if (listener != null && settings.voiceDetection) {
            try {
                val hints = listenFor(cue, settings, listener)
                val outcome = listOfNotNull(
                    LineOutcome.FIRST_TRY,
                    LineOutcome.REPEATED.takeIf { _state.value.index in restarted },
                    LineOutcome.HINT.takeIf { hints >= 1 },
                    LineOutcome.FULL_HINT.takeIf { hints >= 2 },
                ).minBy { it.score }
                _outcomes.tryEmit(LineResult(cue.item, outcome, heardThisTurn.text))
                if (_state.value.listenProblem != null) _state.value = _state.value.copy(listenProblem = null)
                return
            } catch (e: ListenFailure) {
                // The timer takes over when voice detection is unavailable or fails.
                _state.value = _state.value.copy(listening = false, said = null, listenProblem = e.reason)
            }
        }
        timedWait(cue, settings)
    }

    /**
     * Listens until the line is said. It passes when the matcher says so, or when
     * most of it has been heard and the user then stops (an ending the model never gets). The microphone is open
     * only during the user's turn, so partner lines are not heard (echo).
     */
    /** Returns how many hints were given (0, 1 or 2). */
    private suspend fun listenFor(cue: Cue, settings: RehearsalSettings, listener: SpeechListener): Int {
        val (text, map) = cue.spoken(false)
        val matcher = LineMatcher(text, settings.strictness)
        // "Listening" shows, and the turn's clock starts, once the microphone delivers audio (see SpeechListener.listen):
        // a Bluetooth headset can take a second or two to switch to its call profile.
        _state.value = _state.value.copy(phase = Phase.WAITING, listening = false, said = null, hint = 0, hintThrough = null, waitTotalMillis = 0, waitLeftMillis = 0)
        heardThisTurn = Heard.Nothing
        val latest = MutableStateFlow(Heard.Nothing)
        var live = false
        // Words heard before a spoken hint closed the microphone; the line carries on from them.
        val earlier = ArrayList<tech.dukedigital.linewise.speech.HeardWord>()
        var hint = 0
        coroutineScope {
            fun hear() = launch {
                listener.listen().collect {
                    if (!live) { live = true; _state.value = _state.value.copy(listening = true) }
                    latest.value = it
                }
            }
            var hearing = hear()
            var heard = Heard.Nothing
            // Time since the line last moved on (a word of it heard), not since any word: music or chatter near the
            // microphone keeps giving words, and quiet measured from those never came, so a misheard line got neither
            // its hint nor its pass on quiet (found with loud music on the Tab A, 2026-12-02).
            var quiet = 0L
            var progress: List<Boolean>? = null
            var passedFor = -1L
            // Time since any word changed, for a spoken command (which must be followed by quiet).
            var still = 0L
            while (true) {
                delay(TICK)
                if (!live) continue
                val now = Heard(earlier + latest.value.words)
                if (now != heard) { heard = now; heardThisTurn = now; still = 0 } else still += TICK
                val m = matcher.match(heard)
                if (m.heard != progress) { progress = m.heard; quiet = 0 } else quiet += TICK
                // The line fills in to the furthest word heard; a long sentence would wait too long for whole chunks.
                val through = m.heard.lastIndexOf(true)
                val said = if (through >= 0) map.getOrNull(0)?.let { a -> map.getOrNull(matcher.words[through].range.last)?.let { b -> a..b } } else null
                val missed = (0 until through.coerceAtLeast(0)).filter { !m.heard[it] }.mapNotNull { k ->
                    val r = matcher.words[k].range
                    map.getOrNull(r.first)?.let { a -> map.getOrNull(r.last)?.let { b -> a..b } }
                }
                if (said != _state.value.said || missed != _state.value.missed) _state.value = _state.value.copy(said = said, missed = missed)
                suspend fun giveHint() {
                    hint++
                    quiet = 0
                    // The next few words from the first not yet said, then the rest of the line. (Not from after the
                    // furthest word heard: a stray word from music that matched the line's last word left nothing to show.)
                    val from = m.heard.indexOfFirst { !it }.takeIf { it >= 0 } ?: (through + 1)
                    val rest = matcher.words.drop(from)
                    val shown = if (hint == 1) rest.take(HINT_WORDS) else rest
                    val hintText = shown.lastOrNull()?.let { last -> text.substring(shown.first().range.first, last.range.last + 1) }
                    _state.value = _state.value.copy(
                        hint = hint,
                        hintThrough = shown.lastOrNull()?.let { map.getOrNull(it.range.last) } ?: _state.value.hintThrough,
                    )
                    if (settings.speakHints && hintText != null) {
                        hearing.cancel(); hearing.join()
                        earlier += latest.value.words
                        latest.value = Heard.Nothing
                        voice.speak(hintText, cue.mySpeakers.firstOrNull() ?: cue.speakers.firstOrNull(), settings.mySpeed) {}
                        hearing = hear()
                    }
                }
                // A spoken command, said on its own and followed by quiet, unless the line itself goes on with it.
                if (settings.voiceCommands && still >= COMMAND_QUIET && passedFor < 0) {
                    val ahead = m.heard.indexOfFirst { !it }.takeIf { it >= 0 }?.let { i -> matcher.words.drop(i).map { it.key } }.orEmpty()
                    val found = VoiceCommands.trailing(heard, ahead)
                    if (found != null && found.command != VoiceCommand.GO) {
                        // The command's words are not part of the line: listen on without them.
                        hearing.cancel(); hearing.join()
                        val kept = heard.words.dropLast(found.words)
                        earlier.clear(); earlier += kept
                        latest.value = Heard.Nothing
                        heard = Heard(kept); heardThisTurn = heard
                        if (found.command == VoiceCommand.LINE) {
                            voice.chime()
                            if (hint < 2) giveHint()
                            hearing = hear()
                            continue
                        }
                        obey(found.command)
                    }
                }
                if (m.passed && passedFor < 0) passedFor = 0
                if (passedFor >= 0) {
                    // A cut-off line: the partner comes straight in on the last words (interruptions).
                    // Otherwise a moment for the last word to finish.
                    if (cue.cutShort || passedFor >= END_GRACE) break
                    passedFor += TICK
                } else if (heard.words.isNotEmpty() && quiet >= QUIET_PASS &&
                    (m.cover >= settings.strictness.cover || m.reachedEnd && m.cover >= finishedFloor(settings))
                ) {
                    // Most of the line and then quiet; or the user reached the end and stopped, with a word or two
                    // misheard on the way (a short line can fall just under the threshold and would wait forever).
                    break
                } else if (settings.hints && hint < 2 && quiet >= HINT_AFTER) {
                    giveHint()
                }
            }
            hearing.cancel()
        }
        _state.value = _state.value.copy(listening = false, said = null, missed = emptyList(), hintThrough = null)
        return hint
    }

    /** A line whose end was heard passes on quiet with this much of it heard. */
    private fun finishedFloor(settings: RehearsalSettings) = maxOf(0.5, settings.strictness.cover - FINISHED_SLACK)

    /** A countdown sized to the line, slower when the user's speed is slower. */
    private suspend fun timedWait(cue: Cue, settings: RehearsalSettings) {
        val total = (cue.expectedMillis * settings.waitMultiplier / settings.mySpeed).toLong().coerceAtLeast(settings.minWaitMillis)
        var left = total
        _state.value = _state.value.copy(phase = Phase.WAITING, waitTotalMillis = total, waitLeftMillis = left)
        while (left > 0) {
            val step = minOf(TICK, left)
            delay(step)
            left -= step
            _state.value = _state.value.copy(waitLeftMillis = left)
        }
        _state.value = _state.value.copy(waitLeftMillis = 0, waitTotalMillis = 0)
    }

    private fun nextPlayable(from: Int, forward: Boolean): Int? {
        val cues = _state.value.cues
        var i = from
        while (i in cues.indices) {
            if (cues[i].kind == Cue.Kind.LINE && plays(i)) return i
            i += if (forward) 1 else -1
        }
        return null
    }

    private fun stopLoop() {
        stopPartnerCommands()
        job?.cancel()
        job = null
        voice.stop()
    }

    companion object {
        /** How many lines ahead a generating voice is told about, and how far to look for them. */
        const val UPCOMING = 4
        private const val UPCOMING_SCAN = 40
        private const val TICK = 100L
        /** After a line passes, how long its last word is given to finish. */
        const val END_GRACE = 300L
        /** Enough of the line heard, then this much quiet: the user has finished. */
        const val QUIET_PASS = 1_500L
        /** How far under the strictness threshold a finished line may fall and still pass on quiet. */
        const val FINISHED_SLACK = 0.25
        /** Quiet this long without the line passing is a stall: the next hint comes. */
        const val HINT_AFTER = 4_000L
        /** Quiet after a spoken command before it is taken (so "line" is not the start of a sentence). */
        const val COMMAND_QUIET = 600L
        /** How long a spoken "hold" keeps listening for "go on". */
        const val RESUME_LISTEN_MILLIS = 10 * 60 * 1000L
        /** A first hint gives this many words. */
        const val HINT_WORDS = 3
        /** How far into its last word a cut-off line is stopped, at normal speed. */
        const val CUT_INTO_LAST_WORD = 200L
    }
}
