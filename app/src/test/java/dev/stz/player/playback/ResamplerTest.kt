package dev.stz.player.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class ResamplerTest {
    private fun tone(hz: Double, rate: Int, frames: Int, amplitude: Double = 10_000.0) =
        FloatArray(frames) { (amplitude * sin(2 * PI * hz * it / rate)).toFloat() }

    private fun convert(input: FloatArray, from: Int, to: Int, channels: Int = 1, chunk: Int = input.size): FloatArray {
        val resampler = Resampler(from, to, channels)
        val out = ArrayList<Float>()
        var at = 0
        while (at < input.size) {
            val end = minOf(at + chunk, input.size)
            resampler.process(input.copyOfRange(at, end)).forEach(out::add)
            at = end
        }
        resampler.finish().forEach(out::add)
        return out.toFloatArray()
    }

    private fun rms(samples: FloatArray, from: Int, to: Int): Double =
        sqrt((from until to).sumOf { (samples[it] * samples[it]).toDouble() } / (to - from))

    @Test
    fun toneStaysTheSameTone() {
        for (hz in listOf(100.0, 1_000.0, 10_000.0, 18_000.0)) {
            val out = convert(tone(hz, 44_100, 44_100), 44_100, 48_000)
            val ideal = tone(hz, 48_000, out.size)
            val error = FloatArray(out.size) { out[it] - ideal[it] }
            // Better than 80 dB below the signal, away from the very ends.
            assertTrue("$hz Hz", rms(error, 500, out.size - 500) < 10_000.0 / sqrt(2.0) / 10_000)
        }
    }

    @Test
    fun keepsTheDuration() {
        assertEquals(48_000, convert(FloatArray(44_100), 44_100, 48_000).size)
        assertEquals(48_000, convert(FloatArray(96_000), 96_000, 48_000).size)
    }

    @Test
    fun chunksDoNotChangeTheResult() {
        val stereo = FloatArray(20_000) { if (it % 2 == 0) tone(440.0, 44_100, 10_000)[it / 2] else 0f }
        val whole = convert(stereo, 44_100, 48_000, channels = 2)
        val pieces = convert(stereo, 44_100, 48_000, channels = 2, chunk = 1_234)
        assertArrayEquals(whole, pieces, 0.01f)
        // The silent channel stays silent.
        assertTrue((1 until whole.size step 2).all { abs(whole[it]) < 0.01f })
    }

    @Test
    fun removesWhatCannotBeKept() {
        val out = convert(tone(30_000.0, 96_000, 96_000), 96_000, 48_000)
        assertTrue(rms(out, 500, out.size - 500) < 1.0)
    }

    @Test
    fun leavesEqualAndStrangeRatesAlone() {
        assertFalse(Resampler.supports(48_000, 48_000))
        assertFalse(Resampler.supports(44_099, 48_000))
        assertFalse(Resampler.supports(44_100, 0))
        assertTrue(Resampler.supports(44_100, 48_000))
    }
}
