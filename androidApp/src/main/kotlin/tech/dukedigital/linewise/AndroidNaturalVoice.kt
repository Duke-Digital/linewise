package tech.dukedigital.linewise

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.util.Log
import androidx.core.content.edit
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.rehearsal.Upcoming
import tech.dukedigital.linewise.rehearsal.Voice
import tech.dukedigital.linewise.rehearsal.VoiceCatalog
import tech.dukedigital.linewise.rehearsal.VoiceOption
import tech.dukedigital.linewise.voices.Clip
import tech.dukedigital.linewise.voices.ClipShaping
import tech.dukedigital.linewise.voices.ModelDownloader
import tech.dukedigital.linewise.voices.ModelState
import tech.dukedigital.linewise.voices.NaturalVoice
import tech.dukedigital.linewise.voices.NaturalVoices
import tech.dukedigital.linewise.voices.SpeechText
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * The downloaded Supertonic model through sherpa-onnx. Loaded on first use (about 1 s on the
 * S24 Ultra, up to 11 s on the Tab A) and released after [IDLE_MILLIS] without work, since it holds a few hundred MB.
 * Lines are made one at a time on one thread, in the order they are asked for.
 */
class NeuralEngine(
    private val modelDir: File,
    private val scope: CoroutineScope,
    /** Where this phone's measured speed is kept between runs; null keeps it in memory only. */
    private val prefs: android.content.SharedPreferences? = null,
) {
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "linewise-voices") }.asCoroutineDispatcher()
    private var tts: OfflineTts? = null
    private var idle: Job? = null

    /**
     * How long this phone takes to make a second of speech, averaged over recent lines (estimates, and whether
     * runs need their voices made ahead). Null until a line has been made.
     */
    @Volatile var realTimeFactor: Double? = prefs?.getFloat(KEY_RTF, -1f)?.takeIf { it > 0 }?.toDouble()
        private set

    /** Speaker [sid] saying [text], shaped for playback; null if the model is missing or fails. */
    suspend fun generate(text: String, sid: Int): Clip? = withContext(thread) {
        idle?.cancel()
        try {
            val t = tts ?: load().also { tts = it }
            val start = System.nanoTime()
            val audio = t.generateWithConfig(SpeechText.prepare(text), GenerationConfig(sid = sid, speed = 1f, extra = mapOf("lang" to "en")))
            val clip = ClipShaping.shape(Clip(audio.samples, audio.sampleRate))
            val took = (System.nanoTime() - start) / 1e9
            Log.d(TAG, "made %.1f s in %.1f s (voice %d): %s".format(clip.seconds, took, sid, text.take(50)))
            if (clip.seconds > 0.5) {
                val rtf = took / clip.seconds
                realTimeFactor = realTimeFactor?.let { 0.8 * it + 0.2 * rtf } ?: rtf
                prefs?.edit { putFloat(KEY_RTF, realTimeFactor!!.toFloat()) }
            }
            clip
        } catch (e: Throwable) {
            Log.w(TAG, "Could not make a line", e)
            null
        } finally {
            idle = scope.launch { delay(IDLE_MILLIS); release() }
        }
    }

    private fun load(): OfflineTts {
        val start = System.nanoTime()
        fun f(name: String) = File(modelDir, name).path
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = f("duration_predictor.int8.onnx"), textEncoder = f("text_encoder.int8.onnx"),
                    vectorEstimator = f("vector_estimator.int8.onnx"), vocoder = f("vocoder.int8.onnx"),
                    ttsJson = f("tts.json"), unicodeIndexer = f("unicode_indexer.bin"), voiceStyle = f("voice.bin"),
                ),
                // Two threads: as fast as four on the S24 Ultra, and it leaves cores for listening.
                numThreads = 2, debug = false,
            ),
        )
        return OfflineTts(assetManager = null, config = config).also {
            Log.i(TAG, "Voices loaded in ${(System.nanoTime() - start) / 1_000_000} ms")
        }
    }

    suspend fun release() = withContext(thread) {
        tts?.release()
        tts = null
    }

    companion object {
        const val TAG = "Linewise.Voices"
        const val IDLE_MILLIS = 120_000L
        private const val KEY_RTF = "realTimeFactor"
    }
}

/**
 * Plays generated lines through Linewise's own audio track: speed with the pitch kept
 * natural, a character's pitch offset, and the call route while a headset microphone is in use (media may not be heard
 * on a headset in its call profile).
 */
class ClipPlayer(private val callRoute: () -> Boolean) {
    @Volatile private var track: AudioTrack? = null

    /** Plays [clip] to the end, reporting how far through it is (0 to 1). Cancelling stops it at once. */
    suspend fun play(clip: Clip, speed: Float, pitch: Float, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val total = clip.samples.size
        if (total == 0) return@withContext
        val call = callRoute()
        val attributes = AudioAttributes.Builder()
            .setUsage(if (call) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val format = AudioFormat.Builder().setSampleRate(clip.sampleRate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val minBuffer = AudioTrack.getMinBufferSize(clip.sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format)
            .setBufferSizeInBytes(max(minBuffer, clip.sampleRate * 4 / 4)).setTransferMode(AudioTrack.MODE_STREAM).build()
        track = t
        try {
            t.playbackParams = PlaybackParams().setSpeed(speed.coerceIn(0.5f, 2f)).setPitch(pitch.coerceIn(0.5f, 2f))
            t.play()
            var written = 0
            while (written < total) {
                currentCoroutineContext().ensureActive()
                val n = t.write(clip.samples, written, min(CHUNK, total - written), AudioTrack.WRITE_BLOCKING)
                if (n < 0) break
                written += n
                onProgress(t.playbackHeadPosition.toFloat() / total)
            }
            // A streaming track only starts once its buffer has filled, so a clip shorter than the buffer (the command
            // tone, 0.18 s against 0.25 s) would never be heard: silence after it fills the buffer, and is cut off
            // once the clip itself has played.
            if (written >= total) {
                val pad = FloatArray(t.bufferSizeInFrames)
                var padded = 0
                while (padded < pad.size && t.playbackHeadPosition < total) {
                    val n = t.write(pad, padded, min(CHUNK, pad.size - padded), AudioTrack.WRITE_NON_BLOCKING)
                    if (n <= 0) break
                    padded += n
                }
            }
            // Let the end play out; the guard covers a track that never reports reaching it.
            val deadline = System.nanoTime() + ((clip.seconds / speed + 1.0) * 1e9).toLong()
            while (t.playbackHeadPosition < total && System.nanoTime() < deadline) {
                currentCoroutineContext().ensureActive()
                onProgress(t.playbackHeadPosition.toFloat() / total)
                delay(20)
            }
            onProgress(1f)
        } finally {
            runCatching { t.pause(); t.flush(); t.stop() }
            t.release()
            track = null
        }
    }

    fun stop() {
        track?.let { runCatching { it.pause(); it.flush() } }
    }

    private companion object {
        const val CHUNK = 4096
    }
}

/**
 * Rehearsal's voice: the natural voices for every character when they are downloaded and turned on;
 * otherwise, or if a line cannot be made in time, the phone's own text-to-speech ([system]), which keeps the system
 * voices chosen in the cast screen. Lines about
 * to come are made ahead while the current one plays ([prepare]); a few are kept in memory, more on disk.
 */
/** The tone for a spoken command: 880 Hz then 1320 Hz, each faded in and out, at a quarter of full level. */
private val CHIME: Clip = run {
    val rate = 16_000
    val notes = listOf(880.0 to 0.07, 1320.0 to 0.11)
    val out = ArrayList<Float>()
    for ((hz, seconds) in notes) {
        val n = (rate * seconds).toInt()
        val fade = rate / 100
        for (i in 0 until n) {
            val env = minOf(1f, i / fade.toFloat(), (n - i) / fade.toFloat())
            out += (0.25 * env * kotlin.math.sin(2 * Math.PI * hz * i / rate)).toFloat()
        }
    }
    Clip(out.toFloatArray(), rate)
}

class MixedVoice(
    private val system: AndroidVoice,
    private val model: ModelDownloader,
    private val engine: NeuralEngine,
    private val enabled: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    callRoute: () -> Boolean,
    /** Lines kept on disk per script, and the script being rehearsed (null: memory only). */
    private val store: tech.dukedigital.linewise.voices.ClipStore? = null,
    private val script: () -> tech.dukedigital.linewise.model.ScriptId? = { null },
    /** That script's pronunciation list. Lines are made and stored from the respelled text, so changing an
     * entry remakes only the lines that use the word. */
    private val pronunciations: () -> List<tech.dukedigital.linewise.voices.Pronunciation> = { emptyList() },
) : Voice, VoiceCatalog, tech.dukedigital.linewise.voices.VoiceMaker {
    private val player = ClipPlayer(callRoute)

    /** A character's natural voice, pitch and speed offset; absent when the character uses a system voice. */
    private data class Choice(val voice: NaturalVoice, val pitch: Float, val speedOffset: Float)
    @Volatile private var choices: Map<CharacterId, Choice> = emptyMap()
    private val narrator = Choice(NaturalVoices.NARRATOR, 1f, 0f)

    private val clips = object : LinkedHashMap<String, Clip>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Clip>?) = size > KEEP
    }
    private val making = HashMap<String, Deferred<Clip?>>()

    private fun usable() = enabled.value && model.state.value is ModelState.Installed

    override fun assign(cast: List<Character>, items: List<tech.dukedigital.linewise.model.Item>) {
        system.assign(cast, items)
        choices = choose(cast, items)
    }

    /**
     * A natural voice chosen for the character, or an automatic one that keeps scene partners apart. A system
     * voice chosen in the cast screen applies only while natural voices are off (they were picked before natural voices
     * existed).
     */
    private fun choose(cast: List<Character>, items: List<tech.dukedigital.linewise.model.Item>): Map<CharacterId, Choice> {
        val byId = cast.associateBy { it.id }
        return tech.dukedigital.linewise.voices.VoiceCasting.cast(cast, items).mapValues { (id, cv) ->
            val c = byId.getValue(id)
            Choice(cv.voice, (cv.pitch + c.pitchOffset).coerceIn(0.5f, 2f), c.speedOffset)
        }
    }

    /** What the natural voice is given to say: the line with the script's respellings. */
    private fun spoken(text: String, list: List<tech.dukedigital.linewise.voices.Pronunciation> = pronunciations()) = respeller(list)(text)

    /** The last list's respelling, compiled once (a run's estimate respells every line). */
    @Volatile private var respelling: Pair<List<tech.dukedigital.linewise.voices.Pronunciation>, (String) -> String>? = null
    private fun respeller(list: List<tech.dukedigital.linewise.voices.Pronunciation>): (String) -> String =
        respelling?.takeIf { it.first == list }?.second
            ?: tech.dukedigital.linewise.voices.Respell.compile(list).also { respelling = list to it }

    private fun choiceFor(speaker: CharacterId?): Choice? = if (speaker == null) narrator else choices[speaker]

    private fun key(text: String, voice: NaturalVoice) = "${voice.sid}|$text"

    private fun clipAsync(text: String, voice: NaturalVoice): Deferred<Clip?> = synchronized(clips) {
        val k = key(text, voice)
        clips[k]?.let { return kotlinx.coroutines.CompletableDeferred(it) }
        making[k]?.let { return it }
        scope.async(start = CoroutineStart.LAZY) {
            // On disk from an earlier run, or made now and kept for next time.
            val sc = script()
            val diskKey = tech.dukedigital.linewise.voices.ClipKey.of(text, voice.sid, model.spec.id)
            val c = sc?.let { store?.get(it, diskKey) } ?: engine.generate(text, voice.sid)?.also { made ->
                if (sc != null && store != null) scope.launch { store.put(sc, diskKey, made) }
            }
            synchronized(clips) { making.remove(k); if (c != null) clips[k] = c }
            c
        }.also { making[k] = it; it.start() }
    }

    /** One voice's part of a line said by several at once: what it says, in which voice, when and how loud. */
    private data class Part(val text: String, val choice: Choice, val delayMs: Int, val gain: Float)

    /**
     * Who says what for [u], first voice first: its own voice alone, or with [Upcoming.together] the others in their
     * own voices (each voice once), the same words or each a sentence of it. [cast] is where the others' voices come
     * from; [list] the pronunciations.
     */
    private fun partsOf(
        u: Upcoming,
        cast: Map<CharacterId, Choice> = choices,
        list: List<tech.dukedigital.linewise.voices.Pronunciation> = pronunciations(),
    ): List<Part> {
        val main = tech.dukedigital.linewise.voices.NaturalVoices.byId(u.voiceId)?.let { Choice(it, 1f, 0f) }
            ?: (if (u.speaker == null) narrator else cast[u.speaker]) ?: return emptyList()
        val voices = (listOf(main) + u.together.mapNotNull { cast[it] }).distinctBy { it.voice.sid }
            .take(tech.dukedigital.linewise.rehearsal.RehearsalPlan.MAX_VOICES)
        // Dealt out before respelling, as pruning works it out.
        val texts = if (u.split) tech.dukedigital.linewise.voices.Together.parts(u.text, voices.size) else listOf(u.text)
        val split = texts.size > 1
        return voices.take(if (split) texts.size else voices.size).mapIndexed { i, c ->
            Part(spoken(if (split) texts[i] else u.text, list), c, tech.dukedigital.linewise.voices.Together.delayMillis(i, split), tech.dukedigital.linewise.voices.Together.gain(i))
        }
    }

    /**
     * Several voices laid over each other, kept in memory beside the plain lines. Made ahead with the upcoming lines. A
     * voice not made in time is left out rather than holding up the line, and then the mix is not kept, so the next
     * time has every voice.
     */
    private fun mixAsync(parts: List<Part>): Deferred<Clip?> = synchronized(clips) {
        val k = MIX_KEY + parts.joinToString(";") { key(it.text, it.choice.voice) + "@" + it.delayMs }
        clips[k]?.let { return kotlinx.coroutines.CompletableDeferred(it) }
        making[k]?.let { return it }
        scope.async {
            val pending = parts.map { clipAsync(it.text, it.choice.voice) }
            val first = pending.first().await()
            // The others get a moment more once the first is ready.
            val rest = pending.drop(1).map { d -> kotlinx.coroutines.withTimeoutOrNull(OTHERS_GRACE_MILLIS) { d.await() } }
            val got = (listOf(first) + rest).withIndex().filter { it.value != null }
            val c = first?.let {
                tech.dukedigital.linewise.voices.ClipShaping.mix(got.map { it.value!! }, got.map { parts[it.index].delayMs }, got.map { parts[it.index].gain })
            }
            synchronized(clips) { making.remove(k); if (c != null && got.size == parts.size) clips[k] = c }
            c
        }.also { making[k] = it }
    }

    private fun lineAsync(parts: List<Part>): Deferred<Clip?>? = when (parts.size) {
        0 -> null
        1 -> clipAsync(parts[0].text, parts[0].choice.voice)
        else -> mixAsync(parts)
    }

    override fun prepare(upcoming: List<Upcoming>) {
        if (!usable()) return
        val wanted = upcoming.map { partsOf(it) }.filter { it.isNotEmpty() }
        val keys = wanted.flatMap { ps -> ps.map { key(it.text, it.choice.voice) } + (if (ps.size > 1) listOf(MIX_KEY + ps.joinToString(";") { key(it.text, it.choice.voice) + "@" + it.delayMs }) else emptyList()) }.toSet()
        // Lines no longer coming (the user jumped elsewhere) are dropped if not started.
        synchronized(clips) { making.filterKeys { it !in keys }.forEach { (k, d) -> if (!d.isActive) { d.cancel(); making.remove(k) } } }
        wanted.forEach { lineAsync(it) }
    }

    override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) =
        speak(Upcoming(text, speaker), speed, onWord)

    override suspend fun speak(line: Upcoming, speed: Float, onWord: (IntRange) -> Unit) {
        val text = line.text
        val speaker = line.speaker
        val parts = if (usable()) partsOf(line) else emptyList()
        if (parts.isEmpty()) return system.speak(text, speaker, speed, onWord)
        val choice = parts.first().choice
        // A line not ready in time (a slow phone, or the first line after a jump) is said by the system voice, so the
        // run never stalls; the natural version carries on being made for next time.
        val clip = kotlinx.coroutines.withTimeoutOrNull(WAIT_MILLIS) { lineAsync(parts)?.await() }
        if (clip == null) {
            android.util.Log.d(NeuralEngine.TAG, "not ready in time, system voice: ${text.take(50)}")
            return system.speak(text, speaker, speed, onWord)
        }
        val words = Regex("""[\p{L}\p{N}'’]+""").findAll(text).map { it.range }.toList()
        var shown = -1
        player.play(clip, speed + choice.speedOffset, choice.pitch) { f ->
            // No word timings from the model: the highlight moves through the line in proportion to its length.
            val at = (f * text.length).toInt()
            val w = words.indexOfLast { it.first <= at }
            if (w >= 0 && w != shown) { shown = w; onWord(words[w]) }
        }
    }

    override fun stop() {
        player.stop()
        system.stop()
    }

    /** A soft two-note rise (about a fifth of a second) for a spoken command taken, played like any line. */
    override suspend fun chime() {
        player.play(CHIME, 1f, 1f) {}
    }

    // Making a run's voices ahead.

    private val _make = kotlinx.coroutines.flow.MutableStateFlow<tech.dukedigital.linewise.voices.MakeState>(tech.dukedigital.linewise.voices.MakeState.Idle)
    override val state: StateFlow<tech.dukedigital.linewise.voices.MakeState> = _make
    private var making_: Job? = null
    private var runs = 0

    /** The lines of [lines] spoken in a natural voice, with their storage keys. */
    private fun keyed(lines: List<Upcoming>, list: List<tech.dukedigital.linewise.voices.Pronunciation> = pronunciations()) = lines.flatMap { u ->
        partsOf(u, list = list).map { p -> Triple(p.text, p.choice.voice, tech.dukedigital.linewise.voices.ClipKey.of(p.text, p.choice.voice.sid, model.spec.id)) }
    }.distinctBy { it.third }

    /**
     * Deletes [script]'s stored lines that nothing in it would say now (pruning): [lines] is every
     * line it could speak ([tech.dukedigital.linewise.rehearsal.RehearsalPlan.everySpoken]), keyed with the voices from
     * the last [assign] and [list], the script's own pronunciations (passed in, since the followed list may still be
     * another script's). Skipped while natural voices are off or the model is missing, when keys cannot be worked out.
     */
    suspend fun prune(script: tech.dukedigital.linewise.model.ScriptId, lines: List<Upcoming>, list: List<tech.dukedigital.linewise.voices.Pronunciation>): Long {
        if (!usable() || store == null) return 0
        return store.retain(script, withContext(Dispatchers.Default) { keyed(lines, list).map { it.third }.toSet() })
    }

    override suspend fun estimate(lines: List<Upcoming>): tech.dukedigital.linewise.voices.MakeEstimate? {
        val sc = script() ?: return null
        if (!usable() || store == null) return null
        // Every line of the run: off the main thread, which opens the rehearsal screen meanwhile.
        val all = withContext(Dispatchers.Default) { keyed(lines) }
        val missing = withContext(Dispatchers.IO) { all.filter { !store.has(sc, it.third) } }
        val speech = missing.sumOf { it.first.length } / tech.dukedigital.linewise.voices.MakeEstimate.CHARS_PER_SECOND
        val rtf = engine.realTimeFactor ?: tech.dukedigital.linewise.voices.MakeEstimate.DEFAULT_REAL_TIME_FACTOR
        return tech.dukedigital.linewise.voices.MakeEstimate(
            total = all.size, missing = missing.size, speechSeconds = speech, makeSeconds = speech * rtf,
            bytes = (speech * tech.dukedigital.linewise.voices.MakeEstimate.BYTES_PER_SECOND).toLong(),
            slow = rtf > tech.dukedigital.linewise.voices.MakeEstimate.SLOW,
        )
    }

    override fun start(lines: List<Upcoming>) {
        val sc = script() ?: return
        if (!usable() || store == null || making_?.isActive == true) return
        making_ = scope.launch {
            val todo = keyed(lines).filter { !store.has(sc, it.third) }
            var made = 0
            _make.value = tech.dukedigital.linewise.voices.MakeState.Running(0, todo.size)
            try {
                for ((i, line) in todo.withIndex()) {
                    val (text, voice, k) = line
                    // A line the run has meanwhile made or stored is not made twice.
                    if (!store.has(sc, k)) {
                        engine.generate(text, voice.sid)?.let { store.put(sc, k, it); made++ }
                    }
                    _make.value = tech.dukedigital.linewise.voices.MakeState.Running(i + 1, todo.size)
                }
                _make.value = tech.dukedigital.linewise.voices.MakeState.Finished(made, ++runs)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _make.value = tech.dukedigital.linewise.voices.MakeState.Idle
                throw e
            }
        }
    }

    override fun cancel() {
        making_?.cancel()
        making_ = null
        _make.value = tech.dukedigital.linewise.voices.MakeState.Idle
    }

    override suspend fun voices(): List<VoiceOption> =
        if (usable()) NaturalVoices.ALL.map(::option) else system.voices()

    private fun option(v: NaturalVoice) = VoiceOption(v.id, v.sid + 1, "", v.name, v.female, v.register)

    override suspend fun phoneVoices(): List<VoiceOption> = system.voices()

    override suspend fun samplePhone(text: String, character: Character, cast: List<Character>, items: List<tech.dukedigital.linewise.model.Item>) =
        system.sample(text, character, cast, items)

    override fun automatic(character: Character, cast: List<Character>, items: List<tech.dukedigital.linewise.model.Item>): VoiceOption? {
        if (!usable()) return null
        val auto = character.copy(voiceId = null)
        return tech.dukedigital.linewise.voices.VoiceCasting.cast(cast.map { if (it.id == auto.id) auto else it }, items)[auto.id]?.voice?.let(::option)
    }

    override suspend fun sample(text: String, character: Character, cast: List<Character>, items: List<tech.dukedigital.linewise.model.Item>) {
        // [character] may carry a voice being tried from the list rather than the one saved.
        val choice = choose(cast.map { if (it.id == character.id) character else it }, items)[character.id]
        if (!usable() || choice == null) return system.sample(text, character, cast, items)
        val clip = clipAsync(spoken(text), choice.voice).await() ?: return system.sample(text, character, cast, items)
        player.play(clip, 1f + choice.speedOffset, choice.pitch) {}
    }

    override suspend fun sampleLine(line: Upcoming, cast: List<Character>, items: List<tech.dukedigital.linewise.model.Item>) {
        if (!usable()) return super.sampleLine(line, cast, items)
        val parts = partsOf(line, choose(cast, items))
        if (parts.isEmpty()) return super.sampleLine(line, cast, items)
        val clip = lineAsync(parts)?.await() ?: return
        player.play(clip, 1f + parts.first().choice.speedOffset, parts.first().choice.pitch) {}
    }

    override suspend fun sayAsWritten(text: String) {
        if (!usable()) return system.sayAsWritten(text)
        // Not kept: a respelling being tried changes with every keystroke.
        val clip = engine.generate(text, NaturalVoices.NARRATOR.sid) ?: return
        player.play(clip, 1f, 1f) {}
    }

    override val natural: Boolean get() = usable()

    override fun stopSample() {
        player.stop()
        system.stopSample()
    }

    private companion object {
        /** Generated lines kept in memory: the next few and the last few, for going back a line. */
        const val KEEP = 24
        /** Marks a mix of several voices among the lines kept in memory. */
        const val MIX_KEY = "mix|"
        /** How much longer the other voices of a line said together may take once the first is ready. */
        const val OTHERS_GRACE_MILLIS = 400L
        /** How long a line due now may take to be ready before the system voice says it instead. */
        const val WAIT_MILLIS = 3_000L
    }
}
