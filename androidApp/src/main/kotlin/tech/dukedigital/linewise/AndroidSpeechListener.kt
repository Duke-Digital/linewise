package tech.dukedigital.linewise

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.speech.Heard
import tech.dukedigital.linewise.speech.ListenFailure
import tech.dukedigital.linewise.speech.MicChoice
import tech.dukedigital.linewise.speech.SpeechListener
import tech.dukedigital.linewise.speech.Tokens

/**
 * Voice detection with the bundled sherpa-onnx model. The
 * model is read from the APK's assets once, on first use, and kept for the life of the app.
 */
class AndroidSpeechListener(
    private val context: Context,
    private val routes: AndroidAudioRoutes,
    /** The microphone chosen for an output device; null when never chosen. */
    private val choiceFor: suspend (String) -> MicChoice?,
) : SpeechListener {
    private val lock = Mutex()
    private var recognizer: OnlineRecognizer? = null

    override suspend fun prepare() {
        recognizer()
    }

    private suspend fun recognizer(): OnlineRecognizer = lock.withLock {
        recognizer ?: withContext(Dispatchers.Default) {
            try {
                OnlineRecognizer(context.assets, config())
            } catch (e: Throwable) {
                throw ListenFailure(ListenFailure.Reason.ENGINE, e)
            }
        }.also { recognizer = it }
    }

    private var heldForRun = false

    /** The headset's (or car's) microphone is held: it hears the user, not the voices in their ears. */
    override val hearsOnlyTheUser: Boolean get() = routes.headsetHeld

    /**
     * Debug builds only: the line the user is about to say, set by the app once the rehearsal exists. Each listening
     * turn with a line is saved to files/recordings/ as a 16 kHz WAV plus a .txt holding the line, for scoring in the
     * harness (`harness recordings <folder>`). The latest [KEEP_RECORDINGS] turns are kept.
     */
    var currentLine: () -> String? = { null }
    private val debuggable = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0

    /**
     * While a rehearsal plays with the headset microphone chosen for the output in use, the headset stays in its call
     * profile the whole time, not only during the user's turns: the switch takes a second or two and would cut off
     * the start of the user's line (found on Galaxy Buds, 2026-12-01). Called with false when it stops or pauses.
     */
    suspend fun holdForRun(playing: Boolean) = withContext(Dispatchers.Main) {
        if (!playing) {
            if (heldForRun) { routes.releaseHeadset(); heldForRun = false }
            return@withContext
        }
        if (heldForRun) return@withContext
        val output = routes.current() ?: return@withContext
        if (!output.bluetooth || choiceFor(output.id) != MicChoice.HEADSET) return@withContext
        heldForRun = routes.holdHeadset() != null
    }

    @SuppressLint("MissingPermission") // Checked just before.
    override fun listen(): Flow<Heard> = flow {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw ListenFailure(ListenFailure.Reason.NO_PERMISSION)
        }
        val recognizer = recognizer()
        // With sound going to Bluetooth, the user's choice of microphone for that device.
        val output = routes.current()
        val choice = if (output?.bluetooth == true) choiceFor(output.id) ?: MicChoice.PHONE else MicChoice.PHONE
        if (choice == MicChoice.NONE) throw ListenFailure(ListenFailure.Reason.TURNED_OFF)
        val headset = if (choice == MicChoice.HEADSET) routes.holdHeadset() else null
        try {
            record(recognizer, headset ?: routes.builtInMic(), headset != null)
        } finally {
            if (headset != null) routes.releaseHeadset()
        }
    }.flowOn(Dispatchers.IO)

    @SuppressLint("MissingPermission") // Checked by listen().
    private suspend fun kotlinx.coroutines.flow.FlowCollector<Heard>.record(
        recognizer: OnlineRecognizer,
        mic: android.media.AudioDeviceInfo?,
        call: Boolean,
    ) {
        val chunk = SAMPLE_RATE / 10 // 100 ms
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(
                // A headset in its call profile records through the communication source.
                if (call) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, chunk * 2 * 4),
            ).apply { mic?.let { setPreferredDevice(it) } }
        } catch (e: Exception) {
            throw ListenFailure(ListenFailure.Reason.MIC_UNAVAILABLE, e)
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw ListenFailure(ListenFailure.Reason.MIC_UNAVAILABLE)
        }
        // Use the platform's echo cancellation where the device has it.
        val echo = if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } else null
        val stream = recognizer.createStream()
        val line = if (debuggable) currentLine() else null
        val saved = if (line != null) java.io.ByteArrayOutputStream() else null
        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw ListenFailure(ListenFailure.Reason.MIC_UNAVAILABLE)
            stream.acceptWaveform(FloatArray((SAMPLE_RATE * Tokens.LEAD_IN_MILLIS / 1000).toInt()), SAMPLE_RATE)
            val pcm = ShortArray(chunk)
            val samples = FloatArray(chunk)
            var last = Heard.Nothing
            // A headset still switching to its call profile records exact zeros. The turn starts (Heard.Nothing, see
            // SpeechListener.listen) at the first real audio, or after LINK_WAIT_MILLIS if it never comes.
            var live = false
            var waited = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = record.read(pcm, 0, chunk)
                if (n < 0) throw ListenFailure(ListenFailure.Reason.MIC_UNAVAILABLE)
                if (n == 0) continue
                if (!live) {
                    waited += n * 1000L / SAMPLE_RATE
                    if (call && waited < LINK_WAIT_MILLIS && (0 until n).all { pcm[it] == 0.toShort() }) continue
                    if (call && waited > CHUNK_MILLIS) android.util.Log.i("Linewise.Listen", "Headset mic live after $waited ms")
                    live = true
                    emit(Heard.Nothing)
                }
                for (i in 0 until n) samples[i] = pcm[i] / 32768f
                if (saved != null && saved.size() < MAX_RECORDING_BYTES) for (i in 0 until n) { saved.write(pcm[i].toInt() and 0xff); saved.write(pcm[i].toInt() shr 8 and 0xff) }
                stream.acceptWaveform(if (n == chunk) samples else samples.copyOf(n), SAMPLE_RATE)
                while (recognizer.isReady(stream)) recognizer.decode(stream)
                val result = recognizer.getResult(stream)
                val heard = Heard(Tokens.words(result.tokens, result.timestamps))
                if (heard != last) {
                    last = heard
                    emit(heard)
                }
            }
        } finally {
            // What was heard, for checking a line that misbehaves over adb (logcat tag Linewise.Listen). Debug builds only.
            if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) android.util.Log.d("Linewise.Listen", runCatching { recognizer.getResult(stream).text }.getOrDefault("?"))
            runCatching { record.stop() }
            record.release()
            if (saved != null && line != null && saved.size() > 0) runCatching { saveRecording(saved.toByteArray(), line, call) }
            echo?.release()
            stream.release()
        }
    }

    private fun saveRecording(pcm: ByteArray, line: String, headset: Boolean) {
        val dir = java.io.File(context.filesDir, "recordings").apply { mkdirs() }
        val name = java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS", java.util.Locale.US).format(java.util.Date()) + if (headset) "-headset" else "-phone"
        val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(SAMPLE_RATE); putInt(SAMPLE_RATE * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(pcm.size)
        }.array()
        java.io.File(dir, "$name.wav").outputStream().use { it.write(header); it.write(pcm) }
        java.io.File(dir, "$name.txt").writeText(line)
        dir.listFiles { f -> f.extension == "wav" }?.sortedByDescending { it.name }?.drop(KEEP_RECORDINGS)?.forEach {
            it.delete(); java.io.File(dir, it.nameWithoutExtension + ".txt").delete()
        }
    }

    /**
     * Runs recorded audio through the model as the microphone would feed it (100 ms chunks, the same lead-in and a
     * pause after), for the debug speech check. Returns each change of the transcript and the seconds it took.
     */
    suspend fun transcribe(
        samples: FloatArray,
        rate: Int,
        /** A model folder on the phone to try instead of the bundled one (debug speech check). */
        modelDir: java.io.File? = null,
        threads: Int = 2,
        onHeard: (Heard) -> Unit,
    ): Double = withContext(Dispatchers.Default) {
        val recognizer = modelDir?.let { dir ->
            OnlineRecognizer(null, config(dir.path + "/", threads).let { c ->
                c.copy(modelConfig = c.modelConfig.copy(transducer = OnlineTransducerModelConfig(
                    encoder = dir.resolve("encoder.onnx").path, decoder = dir.resolve("decoder.onnx").path, joiner = dir.resolve("joiner.onnx").path,
                ), tokens = dir.resolve("tokens.txt").path))
            })
        } ?: recognizer()
        val stream = recognizer.createStream()
        val start = System.nanoTime()
        try {
            var last = Heard.Nothing
            fun feed(chunk: FloatArray) {
                stream.acceptWaveform(chunk, rate)
                while (recognizer.isReady(stream)) recognizer.decode(stream)
                val r = recognizer.getResult(stream)
                val heard = Heard(Tokens.words(r.tokens, r.timestamps))
                if (heard != last) { last = heard; onHeard(heard) }
            }
            feed(FloatArray((rate * Tokens.LEAD_IN_MILLIS / 1000).toInt()))
            val chunk = rate / 10
            var i = 0
            while (i < samples.size) { feed(samples.copyOfRange(i, minOf(i + chunk, samples.size))); i += chunk }
            feed(FloatArray(rate * 4 / 5))
        } finally {
            stream.release()
            if (modelDir != null) recognizer.release()
        }
        (System.nanoTime() - start) / 1e9
    }

    private fun config(prefix: String = "$MODEL/", threads: Int = 2) = OnlineRecognizerConfig(
        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = "${prefix}encoder.onnx",
                decoder = "${prefix}decoder.onnx",
                joiner = "${prefix}joiner.onnx",
            ),
            tokens = "${prefix}tokens.txt",
            numThreads = threads,
            debug = false,
        ),
        decodingMethod = "modified_beam_search",
    )

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val MODEL = "speech/en-zipformer-2023-06-26"
        const val CHUNK_MILLIS = 100L
        /** The longest wait for a headset's call profile to deliver audio before listening starts anyway. */
        const val LINK_WAIT_MILLIS = 3_000L
        const val KEEP_RECORDINGS = 300
        /** A minute of 16-bit audio at 16 kHz: a turn longer than that is cut short in the saved copy only. */
        const val MAX_RECORDING_BYTES = SAMPLE_RATE * 2 * 60
    }
}
