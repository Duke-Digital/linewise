package tech.dukedigital.linewise

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.rehearsal.VoiceOption
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * System text-to-speech (the always-available baseline). A character uses the voice chosen in
 * the cast screen; otherwise each gets its own installed voice in cast order, and when there are more
 * characters than voices, voices repeat with a different pitch so neighbours still sound different.
 * Speed is passed per line, and each character's speed and pitch offsets are added to it.
 */
class AndroidVoice(
    context: Context,
    /** The phone's language, not the app's: Android's per-app language setting changes Locale.getDefault(). */
    private val systemLocale: Locale = android.content.res.Resources.getSystem().configuration.locales[0],
    /** True while a Bluetooth headset is held in its call profile for its microphone: speak through the call route. */
    private val callRoute: () -> Boolean = { false },
) :
    tech.dukedigital.linewise.rehearsal.Voice, tech.dukedigital.linewise.rehearsal.VoiceCatalog {
    private val ready = CompletableDeferred<Boolean>()
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
    private val pending = ConcurrentHashMap<String, (Boolean) -> Unit>()
    private val onWord = ConcurrentHashMap<String, (IntRange) -> Unit>()
    private var voices: List<Voice> = emptyList()
    /** A character's voice, pitch and speed offset, as rehearsal will use them. */
    private data class Assignment(val voice: Voice?, val pitch: Float, val speedOffset: Float)
    private var assigned: Map<CharacterId, Assignment> = emptyMap()
    private var counter = 0
    private var locale: Locale = systemLocale
    private var lastCast: Pair<List<Character>, List<tech.dukedigital.linewise.model.Item>>? = null

    /**
     * The open script's language (a BCP 47 tag, `Script.language`), so a script is spoken in its own language whatever
     * the phone or the app is set to; null or unusable: the phone's language. Choosing it picks the voice list again.
     */
    var language: String? = null
        set(value) {
            field = value
            val next = value?.let(Locale::forLanguageTag)?.takeIf { it.language.isNotEmpty() } ?: systemLocale
            if (next == locale) return
            locale = next
            voices = emptyList()
            lastCast?.let { (cast, items) -> assign(cast, items) }
        }

    init {
        useCallRoute(false)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) { pending.remove(id)?.invoke(true); onWord.remove(id) }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { pending.remove(id)?.invoke(false); onWord.remove(id) }
            override fun onError(id: String, errorCode: Int) { pending.remove(id)?.invoke(false); onWord.remove(id) }
            override fun onStop(id: String, interrupted: Boolean) { pending.remove(id)?.invoke(false); onWord.remove(id) }
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) { onWord[id]?.invoke(start until end) }
        })
    }

    /** True once the engine is up and has at least one usable voice. */
    suspend fun available(): Boolean = ready.await() && loadVoices().isNotEmpty()

    private fun loadVoices(): List<Voice> {
        if (voices.isEmpty()) {
            val all = runCatching { tts.voices.orEmpty() }.getOrDefault(emptySet())
            // Offline voices in the script's language first, so rehearsal works in a tunnel.
            voices = all.filter { it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
                .sortedWith(compareBy({ it.locale.country != locale.country }, { it.name }))
        }
        return voices
    }

    override suspend fun voices(): List<VoiceOption> {
        if (!ready.await()) return emptyList()
        return loadVoices().mapIndexed { i, v -> VoiceOption(v.name, i + 1, v.locale.displayCountry.ifEmpty { v.locale.displayName }) }
    }

    override fun assign(cast: List<Character>, items: List<tech.dukedigital.linewise.model.Item>) {
        lastCast = cast to items
        assigned = cast.mapIndexed { i, c -> c.id to choose(i, c) }.toMap()
    }

    /** The automatic choice for the character at [index] in the cast, unless they have a voice of their own. */
    private fun choose(index: Int, c: Character): Assignment {
        val vs = loadVoices()
        val pitches = listOf(1f, 0.85f, 1.15f, 0.75f, 1.25f)
        val own = c.phoneVoiceId?.let { id -> vs.firstOrNull { it.name == id } }
        val (voice, pitch) = when {
            own != null -> own to 1f
            vs.isEmpty() -> null to pitches[index % pitches.size]
            else -> vs[index % vs.size] to pitches[(index / vs.size) % pitches.size]
        }
        return Assignment(voice, (pitch + c.pitchOffset).coerceIn(0.4f, 2f), c.speedOffset)
    }

    /**
     * The open script's pronunciation list. The phone's voice says lines respelled too; where it
     * reports its position, that is mapped back to the printed text for highlighting.
     */
    var pronunciations: () -> List<tech.dukedigital.linewise.voices.Pronunciation> = { emptyList() }

    override suspend fun sample(text: String, character: Character, cast: List<Character>, items: List<tech.dukedigital.linewise.model.Item>) {
        if (!ready.await()) return
        val index = cast.indexOfFirst { it.id == character.id }.coerceAtLeast(0)
        say(tech.dukedigital.linewise.voices.Respell.apply(text, pronunciations()), choose(index, character), 1f) {}
    }

    override suspend fun sayAsWritten(text: String) {
        if (!ready.await()) return
        say(text, Assignment(null, 1f, 0f), 1f) {}
    }

    override fun stopSample() { tts.stop() }

    override suspend fun speak(text: String, speaker: CharacterId?, speed: Float, onWord: (IntRange) -> Unit) {
        if (!ready.await()) return
        val (said, map) = tech.dukedigital.linewise.voices.Respell.applyMapped(text, pronunciations())
        say(said, speaker?.let { assigned[it] } ?: Assignment(null, 1f, 0f), speed) { r ->
            if (map.isEmpty()) return@say
            val first = map[r.first.coerceIn(0, map.size - 1)]
            val last = map[r.last.coerceIn(0, map.size - 1)]
            onWord(minOf(first, last)..maxOf(first, last))
        }
    }

    private var onCallRoute: Boolean? = null

    /** Media normally; the call route while the headset microphone is in use, where media may not be heard. */
    private fun useCallRoute(call: Boolean) {
        if (onCallRoute == call) return
        onCallRoute = call
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(if (call) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
    }

    private suspend fun say(text: String, a: Assignment, speed: Float, onWord: (IntRange) -> Unit) {
        useCallRoute(callRoute())
        val id = "u${counter++}"
        suspendCancellableCoroutine { cont ->
            pending[id] = { if (cont.isActive) cont.resume(Unit) }
            this.onWord[id] = onWord
            cont.invokeOnCancellation { pending.remove(id); this.onWord.remove(id); tts.stop() }
            a.voice?.let { tts.voice = it } ?: run { tts.language = locale }
            tts.setPitch(a.pitch)
            tts.setSpeechRate((speed + a.speedOffset).coerceIn(0.25f, 3f))
            val r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id)
            if (r != TextToSpeech.SUCCESS) { pending.remove(id); if (cont.isActive) cont.resume(Unit) }
        }
    }

    override fun stop() { tts.stop() }

    fun shutdown() { tts.shutdown() }
}
