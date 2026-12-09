package tech.dukedigital.linewise.harness

import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File

/**
 * Voice bake-off: speaks each line of a text file with one model and several of its voices, writes one WAV
 * per voice (lines joined with a short gap) and prints the real-time factor (generation time / audio length).
 *
 * `tts <kokoro|supertonic|kitten|pocket> <model dir> <lines.txt> <out dir> [voices, comma-separated] [threads]`
 *
 * Voices are speaker numbers, except for Pocket TTS, which clones each voice from a reference WAV: give WAV paths or
 * folders of them.
 */
object Tts {
    fun run(args: List<String>) {
        val kind = args[0]
        val dir = File(args[1])
        val lines = File(args[2]).readLines().map { it.trim() }.filter { it.isNotEmpty() }
        val out = File(args[3]).apply { mkdirs() }
        // A folder stands for every WAV in it (Pocket TTS reference voices).
        val voices = (args.getOrNull(4)?.split(',')?.map { it.trim() } ?: listOf("0")).flatMap { v ->
            File(v).takeIf { it.isDirectory }?.listFiles { f -> f.extension == "wav" }?.sortedBy { it.name }?.map { it.path } ?: listOf(v)
        }
        val threads = args.getOrNull(5)?.toInt() ?: 2

        val model = OfflineTtsModelConfig.builder().setNumThreads(threads).setDebug(false)
        when (kind) {
            "kokoro" -> model.setKokoro(
                OfflineTtsKokoroModelConfig.builder()
                    .setModel(dir.listFiles()!!.first { it.name.startsWith("model") && it.name.endsWith(".onnx") }.path)
                    .setVoices(dir.resolve("voices.bin").path)
                    .setTokens(dir.resolve("tokens.txt").path)
                    .setLexicon((dir.resolve("lexicon-plus.txt").takeIf { it.exists() } ?: dir.resolve("lexicon-us-en.txt")).path)
                    .setLang("en-us")
                    .build(),
            )
            "kitten" -> model.setKitten(
                OfflineTtsKittenModelConfig.builder()
                    .setModel(dir.resolve("model.onnx").path)
                    .setVoices(dir.resolve("voices.bin").path)
                    .setTokens(dir.resolve("tokens.txt").path)
                    .apply { dir.resolve("lexicon.txt").takeIf { it.exists() }?.let { setLexicon(it.path) } }
                    .build(),
            )
            "supertonic" -> model.setSupertonic(
                OfflineTtsSupertonicModelConfig.builder()
                    .setDurationPredictor(dir.resolve("duration_predictor.int8.onnx").path)
                    .setTextEncoder(dir.resolve("text_encoder.int8.onnx").path)
                    .setVectorEstimator(dir.resolve("vector_estimator.int8.onnx").path)
                    .setVocoder(dir.resolve("vocoder.int8.onnx").path)
                    .setTtsJson(dir.resolve("tts.json").path)
                    .setUnicodeIndexer(dir.resolve("unicode_indexer.bin").path)
                    .setVoiceStyle(dir.resolve("voice.bin").path)
                    .build(),
            )
            "pocket" -> model.setPocket(
                com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig.builder()
                    .setLmFlow(dir.resolve("lm_flow.int8.onnx").path)
                    .setLmMain(dir.resolve("lm_main.int8.onnx").path)
                    .setEncoder(dir.resolve("encoder.onnx").path)
                    .setDecoder(dir.resolve("decoder.int8.onnx").path)
                    .setTextConditioner(dir.resolve("text_conditioner.onnx").path)
                    .setVocabJson(dir.resolve("vocab.json").path)
                    .setTokenScoresJson(dir.resolve("token_scores.json").path)
                    .build(),
            )
            else -> error("Unknown model kind '$kind'")
        }
        val t0 = System.nanoTime()
        val tts = OfflineTts(OfflineTtsConfig.builder().setModel(model.build()).build())
        println("$kind: loaded in ${(System.nanoTime() - t0) / 1_000_000} ms, ${tts.numSpeakers} voices, ${tts.sampleRate} Hz, $threads threads")

        for (voice in voices) {
            val reference = if (kind == "pocket") com.k2fsa.sherpa.onnx.WaveReader(voice) else null
            val sid = voice.toIntOrNull() ?: 0
            val label = if (reference != null) File(voice).nameWithoutExtension else "voice$sid"
            val all = ArrayList<Float>()
            var genNs = 0L
            var audioS = 0.0
            for (line in lines) {
                val cfg = GenerationConfig().apply {
                    setSid(sid)
                    setSpeed(1.0f)
                    if (kind == "supertonic") setExtra(mapOf("lang" to "en"))
                    if (reference != null) {
                        setReferenceAudio(reference.samples)
                        setReferenceSampleRate(reference.sampleRate)
                    }
                }
                val g0 = System.nanoTime()
                val audio = tts.generateWithConfig(line, cfg)
                val ns = System.nanoTime() - g0
                val secs = audio.samples.size.toDouble() / audio.sampleRate
                genNs += ns
                audioS += secs
                println("  %s  %5.2fs audio  rtf %.3f  %s".format(label, secs, ns / 1e9 / secs.coerceAtLeast(1e-3), line.take(60)))
                audio.samples.forEach { all.add(it) }
                repeat(audio.sampleRate * 2 / 5) { all.add(0f) } // 0.4 s gap between lines
            }
            println("%s: total rtf %.3f (%.1fs of audio in %.1fs)".format(label, genNs / 1e9 / audioS, audioS, genNs / 1e9))
            val file = out.resolve("$kind-$label.wav")
            com.k2fsa.sherpa.onnx.GeneratedAudio(all.toFloatArray(), tts.sampleRate).save(file.path)
        }
        tts.release()
    }
}
