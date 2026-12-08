package dev.stz.player.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Puts [Resampler] into Android's output path, so that Android's mixer gets audio already at its
 * own rate. [targetRate] returns 0 when the samples must stay untouched.
 * Only 16-bit audio reaches processors; Media3 skips them for float output.
 */
class ResamplingProcessor(private val targetRate: () -> Int) : BaseAudioProcessor() {
    private var resampler: Resampler? = null
    private var tail: FloatArray? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val target = targetRate()
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            !Resampler.supports(inputAudioFormat.sampleRate, target)
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return AudioProcessor.AudioFormat(target, inputAudioFormat.channelCount, C.ENCODING_PCM_16BIT)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        tail = null
        val output = outputAudioFormat
        resampler = if (output == AudioProcessor.AudioFormat.NOT_SET) {
            null
        } else {
            Resampler(inputAudioFormat.sampleRate, output.sampleRate, inputAudioFormat.channelCount)
        }
    }

    override fun onReset() {
        resampler = null
        tail = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val current = resampler ?: return
        val shorts = inputBuffer.asShortBuffer()
        val samples = FloatArray(shorts.remaining()) { shorts.get().toFloat() }
        inputBuffer.position(inputBuffer.limit())
        write(current.process(samples))
    }

    override fun onQueueEndOfStream() {
        tail = resampler?.finish()
    }

    // The tail waits until the previous output was taken, or it would overwrite it.
    override fun getOutput(): ByteBuffer {
        val waiting = tail
        if (waiting != null && !hasPendingOutput()) {
            write(waiting)
            tail = null
        }
        return super.getOutput()
    }

    override fun isEnded(): Boolean = tail == null && super.isEnded()

    private fun write(samples: FloatArray) {
        if (samples.isEmpty()) return
        val buffer = replaceOutputBuffer(samples.size * 2)
        for (sample in samples) {
            // Triangular dither: rounding back to 16 bits leaves noise instead of distortion.
            val dither = Random.nextFloat() - Random.nextFloat()
            buffer.putShort((sample + dither).roundToInt().coerceIn(-32768, 32767).toShort())
        }
        buffer.flip()
    }
}
