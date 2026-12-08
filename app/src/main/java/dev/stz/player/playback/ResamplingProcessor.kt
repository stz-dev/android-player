package dev.stz.player.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Converts the rate only when the output cannot take the file's own: [targetRate] gets the
 * file's rate and returns the one to send, which is usually the same, and then nothing is
 * touched. Float stays float, so FLAC keeps its 24 bits; 16-bit is rounded back with dither.
 */
class ResamplingProcessor(private val targetRate: (Int) -> Int) : BaseAudioProcessor() {
    private var resampler: Resampler? = null
    private var tail: FloatArray? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        val target = targetRate(inputAudioFormat.sampleRate)
        if (target <= 0 || target == inputAudioFormat.sampleRate || !Resampler.supports(inputAudioFormat.sampleRate, target)) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        PlaybackLog.add("частота ${inputAudioFormat.sampleRate} -> $target: ЦАП не берёт частоту файла")
        return AudioProcessor.AudioFormat(target, inputAudioFormat.channelCount, encoding)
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
        val ordered = inputBuffer.order(ByteOrder.nativeOrder())
        val samples = if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
            val floats = ordered.asFloatBuffer()
            FloatArray(floats.remaining()) { floats.get() }
        } else {
            val shorts = ordered.asShortBuffer()
            FloatArray(shorts.remaining()) { shorts.get().toFloat() }
        }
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
        if (outputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
            val buffer = replaceOutputBuffer(samples.size * 4)
            for (sample in samples) buffer.putFloat(sample)
            buffer.flip()
            return
        }
        val buffer = replaceOutputBuffer(samples.size * 2)
        for (sample in samples) {
            // Triangular dither: rounding back to 16 bits leaves noise instead of distortion.
            val dither = Random.nextFloat() - Random.nextFloat()
            buffer.putShort((sample + dither).roundToInt().coerceIn(-32768, 32767).toShort())
        }
        buffer.flip()
    }
}
