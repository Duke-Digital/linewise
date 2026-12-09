package tech.dukedigital.linewise

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Debug only. A voice bake-off on the phone: times a neural voice model on a list of lines.
 *
 *   adb shell am broadcast -a tech.dukedigital.linewise.TTS_BENCH -p tech.dukedigital.linewise.debug \
 *       --es kind <kokoro|kitten|supertonic> --es model <folder in the app's files> --es lines <file in the app's files> \
 *       [--es voices 0,5] [--es threads 4]
 *
 * Model folders are laid out as sherpa-onnx's release archives (Kokoro and Kitten with a lexicon). Per line it logs
 * the audio length and real-time factor (generation time / audio length) to logcat, tag Linewise.Bench, and writes
 * one WAV per voice to files/bench/.
 */
class TtsBenchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val kind = intent.getStringExtra("kind") ?: return log("No --es kind given")
        val dir = File(context.filesDir, intent.getStringExtra("model") ?: return log("No --es model given"))
        val lines = File(context.filesDir, intent.getStringExtra("lines") ?: return log("No --es lines given"))
            .readLines().map { it.trim() }.filter { it.isNotEmpty() }
        val voices = intent.getStringExtra("voices")?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: listOf(0)
        val threads = intent.getStringExtra("threads")?.toIntOrNull() ?: 4
        // Not goAsync: Android kills a broadcast still running after 60 s, and a slow device (the Tab A) takes longer.
        // The process keeps running in the background once the broadcast is done.
        CoroutineScope(Dispatchers.Default).launch {
            try {
                bench(kind, dir, lines, voices, threads, File(context.filesDir, "bench").apply { mkdirs() })
            } catch (e: Throwable) {
                Log.e(TAG, "Bench failed", e)
            }
        }
    }

    private fun bench(kind: String, dir: File, lines: List<String>, voices: List<Int>, threads: Int, out: File) {
        fun f(name: String) = dir.resolve(name).path
        val lexicon = (dir.resolve("lexicon-plus.txt").takeIf { it.exists() } ?: dir.resolve("lexicon-us-en.txt")
            .takeIf { it.exists() } ?: dir.resolve("lexicon.txt")).path
        val model = when (kind) {
            "kokoro" -> OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = dir.listFiles()!!.first { it.name.startsWith("model") && it.name.endsWith(".onnx") }.path,
                    voices = f("voices.bin"), tokens = f("tokens.txt"), lexicon = lexicon,
                ),
                numThreads = threads, debug = false,
            )
            "kitten" -> OfflineTtsModelConfig(
                kitten = OfflineTtsKittenModelConfig(model = f("model.onnx"), voices = f("voices.bin"), tokens = f("tokens.txt"), lexicon = lexicon),
                numThreads = threads, debug = false,
            )
            "supertonic" -> OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = f("duration_predictor.int8.onnx"), textEncoder = f("text_encoder.int8.onnx"),
                    vectorEstimator = f("vector_estimator.int8.onnx"), vocoder = f("vocoder.int8.onnx"),
                    ttsJson = f("tts.json"), unicodeIndexer = f("unicode_indexer.bin"), voiceStyle = f("voice.bin"),
                ),
                numThreads = threads, debug = false,
            )
            else -> return log("Unknown kind '$kind'")
        }
        val t0 = System.nanoTime()
        val tts = OfflineTts(assetManager = null, config = OfflineTtsConfig(model = model))
        log("$kind: loaded in ${(System.nanoTime() - t0) / 1_000_000} ms, $threads threads, ${lines.size} lines")
        try {
            for (sid in voices) {
                val all = ArrayList<FloatArray>()
                var genS = 0.0
                var audioS = 0.0
                var rate = 24_000
                for ((i, line) in lines.withIndex()) {
                    val cfg = GenerationConfig(sid = sid, speed = 1f, extra = if (kind == "supertonic") mapOf("lang" to "en") else emptyMap())
                    val g0 = System.nanoTime()
                    val audio = tts.generateWithConfig(line, cfg)
                    val s = (System.nanoTime() - g0) / 1e9
                    rate = audio.sampleRate
                    val secs = audio.samples.size.toDouble() / rate
                    // The first line includes warm-up; report it but leave it out of the total.
                    if (i > 0) { genS += s; audioS += secs }
                    log("  voice %d line %d: %.2f s audio in %.2f s, rtf %.3f%s".format(sid, i + 1, secs, s, s / secs, if (i == 0) " (warm-up)" else ""))
                    all += audio.samples
                    all += FloatArray(rate * 2 / 5)
                }
                log("$kind voice %d: rtf %.3f (%.1f s of audio in %.1f s, warm-up excluded)".format(sid, genS / audioS, audioS, genS))
                com.k2fsa.sherpa.onnx.GeneratedAudio(all.flatMap { it.asIterable() }.toFloatArray(), rate)
                    .save(out.resolve("$kind-voice$sid.wav").path)
            }
        } finally {
            tts.release()
        }
    }

    private fun log(text: String) { Log.i(TAG, text) }

    private companion object {
        const val TAG = "Linewise.Bench"
    }
}
