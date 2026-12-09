package tech.dukedigital.linewise.voices

import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClipShapingTest {
    private val rate = 1000
    /** [lead] ms of silence, [ms] of tone at [level], then [tail] ms of silence. */
    private fun clip(lead: Int, ms: Int, tail: Int, level: Float) = Clip(
        FloatArray(lead) + FloatArray(ms) { level * sin(it * 0.3).toFloat() } + FloatArray(tail), rate,
    )

    @Test fun silenceAtTheEndsIsTrimmedToAShortPad() {
        val out = ClipShaping.shape(clip(700, 500, 600, 0.3f))
        assertEquals(ClipShaping.LEAD_MILLIS + 500 + ClipShaping.TAIL_MILLIS, out.samples.size, 2)
    }

    @Test fun quietAndLoudLinesComeOutEquallyLoud() {
        fun rms(c: Clip) = c.samples.filter { abs(it) > ClipShaping.SILENCE }.let { v -> sqrt(v.sumOf { (it * it).toDouble() } / v.size) }
        val quiet = rms(ClipShaping.shape(clip(0, 500, 0, 0.05f)))
        val loud = rms(ClipShaping.shape(clip(0, 500, 0, 0.6f)))
        assertEquals(quiet, loud, 0.01)
        assertTrue(ClipShaping.shape(clip(0, 500, 0, 0.6f)).samples.all { abs(it) <= ClipShaping.PEAK + 1e-6 })
    }

    @Test fun silenceStaysEmpty() {
        assertEquals(0, ClipShaping.shape(Clip(FloatArray(500), rate)).samples.size)
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) = assertTrue(abs(expected - actual) <= tolerance, "expected $expected±$tolerance, was $actual")

    @Test fun voicesLaidOverEachOtherKeepTheFirstOnesLoudness() {
        fun rms(c: Clip) = c.samples.filter { abs(it) > ClipShaping.SILENCE }.let { v -> sqrt(v.sumOf { (it * it).toDouble() } / v.size) }
        val a = ClipShaping.shape(clip(0, 2000, 0, 0.3f))
        val b = ClipShaping.shape(clip(0, 1500, 0, 0.5f))
        val mixed = ClipShaping.mix(listOf(a, b), listOf(0, 1000), listOf(1f, 0.8f))
        // b starts a second in and runs 1.5 s, so the mix ends at 2.5 s.
        assertEquals(2500, mixed.samples.size)
        assertEquals(rms(a), rms(mixed), 0.02)
        assertTrue(mixed.samples.maxOf { abs(it) } <= ClipShaping.PEAK + 1e-4f)
        assertEquals(a, ClipShaping.mix(listOf(a), listOf(0), listOf(1f)))
    }
}
