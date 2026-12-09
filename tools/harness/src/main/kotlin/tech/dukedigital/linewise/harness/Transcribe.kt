package tech.dukedigital.linewise.harness

import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.WaveReader
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.speech.Heard
import tech.dukedigital.linewise.speech.SpeechListener
import tech.dukedigital.linewise.speech.Tokens
import java.io.File

/**
 * The bundled speech model on the JVM. The model folder is the one packed into the APK; Gradle passes
 * it as `linewise.speechModel`.
 */
object SpeechModel {
    val recognizer: OnlineRecognizer by lazy {
        val dir = File(System.getProperty("linewise.speechModel") ?: error("linewise.speechModel is not set; run through Gradle"))
        val model = OnlineModelConfig.builder()
            .setTransducer(
                OnlineTransducerModelConfig.builder()
                    .setEncoder(dir.resolve("encoder.onnx").path)
                    .setDecoder(dir.resolve("decoder.onnx").path)
                    .setJoiner(dir.resolve("joiner.onnx").path)
                    .build(),
            )
            .setTokens(dir.resolve("tokens.txt").path)
            .setNumThreads(2) // As on the phone.
            .setDebug(false)
            .build()
        OnlineRecognizer(OnlineRecognizerConfig.builder().setOnlineModelConfig(model).setDecodingMethod("modified_beam_search").build())
    }
}

/** A [SpeechListener] that "hears" a WAV file, fed in 100 ms chunks as the phone's microphone would be. */
class WavListener(private val file: File) : SpeechListener {
    override suspend fun prepare() { SpeechModel.recognizer }

    override fun listen(): Flow<Heard> = flow {
        val recognizer = SpeechModel.recognizer
        val wave = WaveReader(file.path)
        val rate = wave.sampleRate
        val samples = wave.samples
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(FloatArray((rate * Tokens.LEAD_IN_MILLIS / 1000).toInt()), rate)
            emit(Heard.Nothing) // The "microphone" is live.
            var last = Heard.Nothing
            suspend fun decode() {
                while (recognizer.isReady(stream)) recognizer.decode(stream)
                val r = recognizer.getResult(stream)
                val heard = Heard(Tokens.words(r.tokens, r.timestamps))
                if (heard != last) { last = heard; emit(heard) }
            }
            val chunk = rate / 10
            var i = 0
            while (i < samples.size) {
                stream.acceptWaveform(samples.copyOfRange(i, minOf(i + chunk, samples.size)), rate)
                decode()
                i += chunk
            }
            // Trailing silence lets the model finish the last word, as a pause would on the phone.
            stream.acceptWaveform(FloatArray(rate * 4 / 5), rate)
            decode()
        } finally {
            stream.release()
        }
    }

    val seconds: Double get() = WaveReader(file.path).let { it.samples.size.toDouble() / it.sampleRate }
}

/** The harness's `transcribe` command: what the model hears in each file, with word start times and speed. */
object Transcribe {
    fun run(files: List<File>) = runBlocking {
        require(files.isNotEmpty()) { "transcribe <wav...>" }
        SpeechModel.recognizer
        for (file in files) {
            val listener = WavListener(file)
            val start = System.nanoTime()
            val heard = listener.listen().last()
            val took = (System.nanoTime() - start) / 1e9
            println("${file.name}: %.1f s of audio, real-time factor %.3f".format(listener.seconds, took / listener.seconds))
            println("  ${heard.text}")
            println("  " + heard.words.joinToString(" ") { "${it.text}@%.2f".format(it.startMillis / 1000.0) })
        }
    }
}

/**
 * The harness's `match` command: plays a recording against one line as rehearsal would, and says when the line
 * would have passed, or how far it got.
 */
object MatchLine {
    fun run(file: File, line: String, strictness: tech.dukedigital.linewise.speech.Strictness) = runBlocking {
        val matcher = tech.dukedigital.linewise.speech.LineMatcher(line, strictness)
        var passedAt: Long? = null
        var last = Heard.Nothing
        WavListener(file).listen().collect { heard ->
            last = heard
            if (passedAt == null && matcher.match(heard).passed) passedAt = heard.words.lastOrNull()?.startMillis ?: 0
        }
        val m = matcher.match(last)
        println("Line:  ${matcher.words.joinToString(" ") { if (m.heard[matcher.words.indexOf(it)]) it.key else "[${it.key}]" }}")
        println("Heard: ${last.text.lowercase()}")
        println("Cover %.2f, end reached: %s".format(m.cover, m.reachedEnd))
        println(passedAt?.let { "PASSED at the word starting %.2f s".format(it / 1000.0) } ?: "NOT PASSED")
    }
}

/**
 * Scores the turns a debug build saved (files/recordings: a WAV and a .txt with the line per turn):
 * for each, whether the line passed, how much was heard and what. `recordings <folder> [strictness]`
 */
object Recordings {
    fun run(dir: File, strictness: tech.dukedigital.linewise.speech.Strictness) = runBlocking {
        val turns = dir.listFiles { f -> f.extension == "wav" }.orEmpty().sortedBy { it.name }
            .mapNotNull { wav -> File(dir, wav.nameWithoutExtension + ".txt").takeIf { it.exists() }?.let { wav to it.readText().trim() } }
        var passed = 0
        for ((wav, line) in turns) {
            val matcher = tech.dukedigital.linewise.speech.LineMatcher(line, strictness)
            var ok = false
            var last = Heard.Nothing
            WavListener(wav).listen().collect { heard -> last = heard; if (!ok && matcher.match(heard).passed) ok = true }
            val m = matcher.match(last)
            if (ok) passed++
            println("%s %-6s cover %.2f  %s".format(wav.nameWithoutExtension, if (ok) "PASS" else "FAIL", m.cover, line.take(70)))
            if (!ok) println("    heard: ${last.text.lowercase()}")
        }
        println("$passed of ${turns.size} passed ($strictness)")
    }
}
