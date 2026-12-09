package tech.dukedigital.linewise

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import tech.dukedigital.linewise.model.ScriptId
import tech.dukedigital.linewise.voices.Clip
import tech.dukedigital.linewise.voices.ClipStore
import java.io.File
import java.nio.ByteOrder

/**
 * Generated lines on disk: files/clips/<script>/<key>.m4a, AAC at 64 kbit/s (about 8 KB per
 * second of speech; uncompressed would be ten times that). Not backed up: they can be made again.
 */
class AndroidClipStore(context: Context) : ClipStore {
    private val root = File(context.filesDir, "clips")
    private val _sizes = MutableStateFlow(scan())
    override val sizes: StateFlow<Map<ScriptId, Long>> = _sizes.asStateFlow()

    private fun dir(script: ScriptId) = File(root, script.value)
    private fun file(script: ScriptId, key: String) = File(dir(script), "$key.m4a")

    private fun scan(): Map<ScriptId, Long> =
        root.listFiles()?.filter { it.isDirectory }?.associate { d -> ScriptId(d.name) to (d.listFiles()?.sumOf { it.length() } ?: 0L) }
            ?.filterValues { it > 0 } ?: emptyMap()

    override suspend fun get(script: ScriptId, key: String): Clip? = withContext(Dispatchers.IO) {
        val f = file(script, key)
        if (!f.exists()) return@withContext null
        try {
            Aac.decode(f)
        } catch (e: Exception) {
            Log.w(TAG, "Unreadable clip, removed: ${f.name}", e)
            f.delete()
            null
        }
    }

    override suspend fun has(script: ScriptId, key: String) = withContext(Dispatchers.IO) { file(script, key).exists() }

    override suspend fun put(script: ScriptId, key: String, clip: Clip) = withContext(Dispatchers.IO) {
        if (clip.samples.isEmpty()) return@withContext
        val d = dir(script).apply { mkdirs() }
        // Written aside and renamed, so a half-written file is never read as a clip.
        val tmp = File(d, "$key.part")
        try {
            Aac.encode(clip, tmp)
            tmp.renameTo(file(script, key))
            _sizes.value = _sizes.value + (script to (d.listFiles { f -> f.extension == "m4a" }?.sumOf { it.length() } ?: 0L))
        } catch (e: Exception) {
            Log.w(TAG, "Could not store a clip", e)
            tmp.delete()
        }
    }

    override suspend fun clear(script: ScriptId) = withContext(Dispatchers.IO) {
        dir(script).deleteRecursively()
        _sizes.value = _sizes.value - script
    }

    override suspend fun retain(script: ScriptId, keep: Set<String>): Long = withContext(Dispatchers.IO) {
        val d = dir(script)
        val stale = d.listFiles { f -> f.extension == "m4a" && f.nameWithoutExtension !in keep } ?: return@withContext 0L
        var freed = 0L
        for (f in stale) { val n = f.length(); if (f.delete()) freed += n }
        if (stale.isNotEmpty()) {
            val left = d.listFiles { f -> f.extension == "m4a" }?.sumOf { it.length() } ?: 0L
            _sizes.value = if (left > 0) _sizes.value + (script to left) else _sizes.value - script
            Log.i(TAG, "Pruned ${stale.size} stored lines ($freed bytes) from ${script.value}, ${keep.size} wanted")
        }
        freed
    }

    private companion object {
        const val TAG = "Linewise.Clips"
    }
}

/** AAC-LC in an MP4 container through the platform's codecs: mono, the clip's own sample rate, 64 kbit/s. */
object Aac {
    private const val MIME = MediaFormat.MIMETYPE_AUDIO_AAC
    // Short waits: each frame (about 23 ms of audio) goes through a dequeue, so long ones add up to seconds.
    private const val TIMEOUT_US = 1_000L

    fun encode(clip: Clip, out: File) {
        val format = MediaFormat.createAudioFormat(MIME, clip.sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }
        val codec = MediaCodec.createEncoderByType(MIME)
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            // 16-bit PCM in: every AAC encoder takes it, not all take floats.
            val pcm = ShortArray(clip.samples.size) { (clip.samples[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
            var read = 0
            var inputDone = false
            var track = -1
            val info = MediaCodec.BufferInfo()
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!.order(ByteOrder.LITTLE_ENDIAN)
                        val n = minOf(buf.capacity() / 2, pcm.size - read)
                        buf.asShortBuffer().put(pcm, read, n)
                        val timeUs = read * 1_000_000L / clip.sampleRate
                        read += n
                        if (read >= pcm.size) {
                            codec.queueInputBuffer(i, 0, n * 2, timeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n * 2, timeUs, 0)
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                    o >= 0 -> {
                        val buf = codec.getOutputBuffer(o)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && track >= 0) {
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    fun decode(file: File): Clip {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.path)
        val trackIndex = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MIME }
        extractor.selectTrack(trackIndex)
        val format = extractor.getTrackFormat(trackIndex)
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val codec = MediaCodec.createDecoderByType(MIME)
        val out = ArrayList<FloatArray>()
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    o >= 0 -> {
                        if (info.size > 0) {
                            val shorts = codec.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) }
                                .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val frames = shorts.remaining() / channels
                            // Mono out: the first channel if the decoder upmixed.
                            out += FloatArray(frames) { shorts.get(it * channels) / 32768f }
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            extractor.release()
        }
        val all = FloatArray(out.sumOf { it.size })
        var p = 0
        for (a in out) { a.copyInto(all, p); p += a.size }
        return Clip(all, rate)
    }
}
