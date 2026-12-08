package dev.stz.player.playback

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val HALF_TAPS = 64
private const val KAISER_BETA = 10.0

/** Above this the filter table would get too big; such odd rates are left to Android. */
private const val MAX_PHASES = 1280

private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

/**
 * Changes the sample rate with a windowed-sinc (Kaiser) polyphase filter. For music that means
 * flat up to about 20 kHz and roughly 100 dB of rejection above half the sample rate.
 *
 * Works on interleaved samples of any scale. One instance is one continuous piece of audio:
 * call [process] for every chunk and [finish] once at the end.
 */
class Resampler(inRate: Int, outRate: Int, private val channels: Int) {
    private val up = outRate / gcd(inRate, outRate)
    private val down = inRate / gcd(inRate, outRate)

    // Going down, the filter has to be narrower, so it needs proportionally more taps.
    private val half = HALF_TAPS * max(1, (down + up - 1) / up)
    private val table = Array(up) { phase -> filter(phase.toDouble() / up) }

    private var buffer = FloatArray(0)
    private var frames = 0
    private var position = 0
    private var phase = 0
    private var started = false

    private fun filter(fraction: Double): FloatArray {
        // Cycles per input sample; the transition band ends at the lower of the two limits.
        val cutoff = 0.475 * min(1.0, up.toDouble() / down)
        val taps = DoubleArray(half * 2) { i ->
            val t = i - (half - 1) - fraction
            val x = 2 * PI * cutoff * t
            val sinc = if (t == 0.0) 1.0 else sin(x) / x
            val edge = t / half
            2 * cutoff * sinc * bessel(KAISER_BETA * sqrt(max(0.0, 1 - edge * edge))) / bessel(KAISER_BETA)
        }
        val sum = taps.sum()
        return FloatArray(taps.size) { (taps[it] / sum).toFloat() }
    }

    private fun bessel(x: Double): Double {
        var sum = 1.0
        var term = 1.0
        var k = 1
        while (term > 1e-12 * sum) {
            term *= (x / (2 * k)) * (x / (2 * k))
            sum += term
            k++
        }
        return sum
    }

    fun process(input: FloatArray): FloatArray {
        val count = input.size / channels
        if (count == 0) return FloatArray(0)
        if (!started) {
            started = true
            // The filter looks backwards. Continuing the wave past its start avoids a tick
            // between two tracks that run into each other.
            append(mirror(input, 0, half - 1, count, before = true))
            position = half - 1
        }
        append(input)
        return drain()
    }

    fun finish(): FloatArray {
        if (!started) return FloatArray(0)
        append(mirror(buffer, frames - 1, half, frames, before = false))
        val rest = drain()
        started = false
        frames = 0
        phase = 0
        return rest
    }

    /** [length] frames that continue the wave beyond frame [edge], reflected through it. */
    private fun mirror(source: FloatArray, edge: Int, length: Int, available: Int, before: Boolean): FloatArray {
        val result = FloatArray(length * channels)
        for (i in 0 until length) {
            val distance = if (before) length - i else i + 1
            val other = (if (before) edge + distance else edge - distance).coerceIn(0, available - 1)
            for (channel in 0 until channels) {
                result[i * channels + channel] =
                    2 * source[edge * channels + channel] - source[other * channels + channel]
            }
        }
        return result
    }

    private fun append(samples: FloatArray) {
        val needed = frames * channels + samples.size
        if (buffer.size < needed) buffer = buffer.copyOf(needed * 2)
        samples.copyInto(buffer, frames * channels)
        frames += samples.size / channels
    }

    private fun drain(): FloatArray {
        val ready = max(0, frames - half - position)
        val output = FloatArray(((ready.toLong() * up / down).toInt() + 2) * channels)
        var written = 0
        while (position + half < frames) {
            val taps = table[phase]
            val first = (position - half + 1) * channels
            for (channel in 0 until channels) {
                var sum = 0f
                var index = first + channel
                for (tap in taps) {
                    sum += tap * buffer[index]
                    index += channels
                }
                output[written++] = sum
            }
            phase += down
            position += phase / up
            phase %= up
        }
        // Drop what no later output will look at.
        val unused = min(position - half + 1, frames)
        if (unused > 0) {
            buffer.copyInto(buffer, 0, unused * channels, frames * channels)
            frames -= unused
            position -= unused
        }
        return output.copyOf(written)
    }

    companion object {
        fun supports(inRate: Int, outRate: Int): Boolean =
            inRate > 0 && outRate > 0 && inRate != outRate && outRate / gcd(inRate, outRate) <= MAX_PHASES
    }
}
