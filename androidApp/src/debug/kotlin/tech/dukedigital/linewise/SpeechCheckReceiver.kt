package tech.dukedigital.linewise

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import tech.dukedigital.linewise.speech.Heard
import tech.dukedigital.linewise.speech.LineMatcher
import tech.dukedigital.linewise.speech.Strictness
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Debug only. Checks voice detection without anyone speaking:
 *
 *   adb shell am broadcast -a tech.dukedigital.linewise.SPEECH_CHECK -p tech.dukedigital.linewise.debug \
 *       --es line "Hi, Linda. Is Art as tough as I hear?" [--es say "what is spoken, if not the line"] \
 *       [--es wav /path/in/app/files.wav] [--es strictness NORMAL] [--es voice <tts voice name>]
 *       [--es model <folder in the app's files with encoder/decoder/joiner.onnx, tokens.txt>] [--es threads 2]
 *
 * The phone's text-to-speech says [say] (or the line) into a WAV file, or a pushed WAV is used; it is run through
 * the model as the microphone would be and matched against the line. Results go to logcat, tag Linewise.Check.
 */
class SpeechCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val line = intent.getStringExtra("line") ?: return log("No --es line given")
        val say = intent.getStringExtra("say") ?: line
        val strictness = intent.getStringExtra("strictness")?.let { runCatching { Strictness.valueOf(it.uppercase()) }.getOrNull() } ?: Strictness.NORMAL
        val wavPath = intent.getStringExtra("wav")
        val voiceName = intent.getStringExtra("voice")
        val modelDir = intent.getStringExtra("model")?.let { File(context.filesDir, it) }
        val threads = intent.getStringExtra("threads")?.toIntOrNull() ?: 2
        val app = context.applicationContext as LinewiseApplication
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val wav = wavPath?.let(::File) ?: synthesize(context, say, voiceName)
                val (samples, rate) = readWav(wav)
                val listener = app.container.speech as AndroidSpeechListener
                val matcher = LineMatcher(line, strictness)
                var passedAt: Long? = null
                var last = Heard.Nothing
                val took = listener.transcribe(samples, rate, modelDir, threads) { heard ->
                    last = heard
                    if (passedAt == null && matcher.match(heard).passed) passedAt = heard.words.lastOrNull()?.startMillis
                }
                val audio = samples.size.toDouble() / rate
                val m = matcher.match(last)
                log("Audio %.1f s at %d Hz, model took %.2f s (real-time factor %.3f)".format(audio, rate, took, took / audio))
                log("Heard: ${last.text}")
                log("Line:  " + matcher.words.indices.joinToString(" ") { k -> if (m.heard[k]) matcher.words[k].key else "[${matcher.words[k].key}]" })
                log("Cover %.2f, end reached %s, %s".format(m.cover, m.reachedEnd, passedAt?.let { "PASSED at %.2f s".format(it / 1000.0) } ?: "NOT PASSED ($strictness)"))
            } catch (e: Throwable) {
                Log.e(TAG, "Speech check failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun synthesize(context: Context, text: String, voiceName: String?): File {
        val ready = CompletableDeferred<Boolean>()
        val tts = TextToSpeech(context.applicationContext) { ready.complete(it == TextToSpeech.SUCCESS) }
        try {
            check(withTimeout(10_000) { ready.await() }) { "Text-to-speech did not start" }
            voiceName?.let { n -> tts.voices?.firstOrNull { it.name == n }?.let { tts.voice = it } }
            log("Voice: ${tts.voice?.name}")
            val done = CompletableDeferred<Boolean>()
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) { done.complete(true) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String) { done.complete(false) }
            })
            val file = File(context.cacheDir, "speech-check.wav")
            tts.synthesizeToFile(text, Bundle(), file, "check")
            check(withTimeout(30_000) { done.await() }) { "Text-to-speech failed" }
            return file
        } finally {
            tts.shutdown()
        }
    }

    /** 16-bit PCM WAV, mono or the first channel, as floats. */
    private fun readWav(file: File): Pair<FloatArray, Int> {
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var rate = 16_000
        var channels = 1
        var bits = 16
        while (pos + 8 <= b.limit()) {
            val id = String(ByteArray(4) { b.get(pos + it) }, Charsets.US_ASCII)
            val size = b.getInt(pos + 4)
            if (id == "fmt ") {
                channels = b.getShort(pos + 10).toInt()
                rate = b.getInt(pos + 12)
                bits = b.getShort(pos + 22).toInt()
            } else if (id == "data") {
                check(bits == 16) { "Only 16-bit WAV, not $bits" }
                val end = minOf(pos + 8 + size, b.limit())
                val frames = (end - pos - 8) / (2 * channels)
                return FloatArray(frames) { k -> b.getShort(pos + 8 + k * 2 * channels) / 32768f } to rate
            }
            pos += 8 + size + (size and 1)
        }
        error("No audio in ${file.path}")
    }

    private fun log(text: String) { Log.i(TAG, text) }

    private companion object {
        const val TAG = "Linewise.Check"
    }
}
