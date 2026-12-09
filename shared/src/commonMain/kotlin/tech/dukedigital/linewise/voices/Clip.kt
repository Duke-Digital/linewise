package tech.dukedigital.linewise.voices

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/** A generated line: mono samples from -1 to 1. */
class Clip(val samples: FloatArray, val sampleRate: Int) {
    val seconds: Double get() = samples.size.toDouble() / sampleRate
}

/** Shaping a generated line for playback. */
object ClipShaping {
    /** Below this a sample counts as silence. */
    const val SILENCE = 0.01f
    /** Silence kept before the first sound and after the last, so the voice neither clips nor cuts off a breath. */
    const val LEAD_MILLIS = 40
    const val TAIL_MILLIS = 120
    /** Loudness every line is brought to (RMS of its sounding part), and the most a sample may reach. */
    const val TARGET_RMS = 0.1f
    const val PEAK = 0.95f

    /**
     * Trims the silence the model leaves at both ends (about half a second each for Supertonic, which would make every
     * cue late) and brings the line to the same loudness as the others.
     */
    fun shape(c: Clip): Clip {
        val s = c.samples
        val first = s.indexOfFirst { abs(it) > SILENCE }
        if (first < 0) return Clip(FloatArray(0), c.sampleRate)
        val last = s.indexOfLast { abs(it) > SILENCE }
        val from = (first - c.sampleRate * LEAD_MILLIS / 1000).coerceAtLeast(0)
        val to = min(s.size, last + 1 + c.sampleRate * TAIL_MILLIS / 1000)
        val cut = s.copyOfRange(from, to)
        var sum = 0.0
        var n = 0
        var peak = 0f
        for (v in cut) {
            val a = abs(v)
            if (a > peak) peak = a
            if (a > SILENCE) { sum += v * v; n++ }
        }
        val rms = if (n > 0) sqrt(sum / n).toFloat() else 0f
        val gain = if (rms > 0f) min(TARGET_RMS / rms, PEAK / peak) else 1f
        for (i in cut.indices) cut[i] *= gain
        return Clip(cut, c.sampleRate)
    }

    /**
     * Several lines laid over each other (lines several characters say at once): each starts
     * [delaysMs] in at its [gains] level, and the mix is brought to the loudness of the first. All must share a sample
     * rate; others are left out.
     */
    fun mix(clips: List<Clip>, delaysMs: List<Int>, gains: List<Float>): Clip {
        val first = clips.firstOrNull() ?: return Clip(FloatArray(0), 24_000)
        val sr = first.sampleRate
        val laid = clips.indices.filter { clips[it].sampleRate == sr && clips[it].samples.isNotEmpty() }
        if (laid.size <= 1) return first
        val out = FloatArray(laid.maxOf { sr * delaysMs[it] / 1000 + clips[it].samples.size })
        for (i in laid) {
            val start = sr * delaysMs[i] / 1000
            val g = gains[i]
            clips[i].samples.forEachIndexed { k, v -> out[start + k] += g * v }
        }
        fun rms(a: FloatArray): Double { var sum = 0.0; var n = 0; for (v in a) if (abs(v) > SILENCE) { sum += v * v; n++ }; return if (n > 0) sqrt(sum / n) else 0.0 }
        val want = rms(first.samples)
        val got = rms(out)
        val peak = out.maxOf { abs(it) }
        val g = if (got > 0) min((want / got).toFloat(), if (peak > 0) PEAK / peak else 1f) else 1f
        for (i in out.indices) out[i] *= g
        return Clip(out, sr)
    }
}
