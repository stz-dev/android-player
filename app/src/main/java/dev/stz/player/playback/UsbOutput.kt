package dev.stz.player.playback

import android.media.AudioDeviceInfo
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import dev.stz.usbaudio.UsbDac
import dev.stz.usbaudio.UsbDacManager
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.flow.update

private val pcmEncodings = setOf(
    C.ENCODING_PCM_8BIT, C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT,
)

private fun driverFormat(encoding: Int): Int = when (encoding) {
    C.ENCODING_PCM_8BIT -> 0
    C.ENCODING_PCM_16BIT -> 1
    C.ENCODING_PCM_24BIT -> 2
    C.ENCODING_PCM_32BIT -> 3
    else -> 4
}

/**
 * Sends PCM to Lucen's USB driver while a DAC is plugged in and allowed; everything else goes
 * to Android's own output ([android]), which is also where the phone and Bluetooth play.
 */
class UsbAudioOutputProvider(
    private val usb: UsbDacManager,
    android: AudioOutputProvider,
) : ForwardingAudioOutputProvider(android) {
    // Media3 asks for an output again with the same config after every seek and skip, so the
    // configs meant for the driver are remembered (the last few, by identity).
    private val forUsb = ArrayDeque<AudioOutputProvider.OutputConfig>()

    private fun remember(config: AudioOutputProvider.OutputConfig) = synchronized(forUsb) {
        forUsb.addLast(config)
        while (forUsb.size > 8) forUsb.removeFirst()
    }

    private fun isForUsb(config: AudioOutputProvider.OutputConfig) = synchronized(forUsb) { forUsb.any { it === config } }

    private fun isPcm(config: AudioOutputProvider.FormatConfig) =
        MimeTypes.AUDIO_RAW == config.format.sampleMimeType && config.format.pcmEncoding in pcmEncodings

    override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.FormatSupport {
        if (isPcm(formatConfig) && usb.usable()) {
            return AudioOutputProvider.FormatSupport.Builder()
                .setFormatSupportLevel(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY)
                .build()
        }
        return super.getFormatSupport(formatConfig)
    }

    override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
        val format = formatConfig.format
        val dac = if (isPcm(formatConfig)) usb.acquire() else null
        if (dac != null && dac.bitsFor(format.sampleRate, format.channelCount) > 0) {
            val config = AudioOutputProvider.OutputConfig.Builder()
                .setEncoding(format.pcmEncoding)
                .setSampleRate(format.sampleRate)
                .setChannelMask(Util.getAudioTrackChannelConfig(format.channelCount))
                .setBufferSize(dac.bufferFrames.coerceAtLeast(1) * Util.getPcmFrameSize(format.pcmEncoding, format.channelCount))
                .setAudioAttributes(formatConfig.audioAttributes)
                .setAudioSessionId(formatConfig.audioSessionId)
                .setVirtualDeviceId(formatConfig.virtualDeviceId)
                .build()
            remember(config)
            return config
        }
        if (dac != null) {
            // Android plays it, and it can only reach the DAC when the driver lets it go.
            PlaybackLog.add("ЦАП не берёт ${format.sampleRate} Гц, ${format.channelCount} кан.: вывод через Android")
            usb.giveUp("Формат не подходит ЦАПу: ${format.sampleRate} Гц, ${format.channelCount} кан.")
        }
        return super.getOutputConfig(formatConfig)
    }

    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
        if (isForUsb(config)) {
            val dac = usb.acquire() ?: throw AudioOutputProvider.InitializationException()
            try {
                return UsbAudioOutput(usb, dac, config)
            } catch (e: AudioOutputProvider.InitializationException) {
                // The next try goes through Android, which gets the DAC back.
                usb.giveUp("Поток на ЦАП не запустился")
                throw e
            }
        }
        OutputStatus.flow.update { it.copy(usb = null) }
        return super.getAudioOutput(config)
    }
}

/** One output on the USB driver, for one format, as Media3 sees it. */
class UsbAudioOutput(
    private val usb: UsbDacManager,
    private var dac: UsbDac,
    private val config: AudioOutputProvider.OutputConfig,
) : AudioOutput {
    private val listeners = CopyOnWriteArraySet<AudioOutput.Listener>()
    private val channels = Integer.bitCount(config.channelMask).coerceAtLeast(1)
    private val format = driverFormat(config.encoding)
    private var broken = false

    init {
        start()
    }

    private fun start() {
        val bits = dac.start(config.sampleRate, channels)
        if (bits <= 0) {
            PlaybackLog.add("USB: поток не запустился ($bits)")
            throw AudioOutputProvider.InitializationException()
        }
        PlaybackLog.add("USB: ${config.sampleRate} Гц, ${sourceBits(config.encoding)} -> ЦАП $bits бит")
        OutputStatus.flow.update {
            it.copy(usb = UsbRoute(dac.name, config.sampleRate, bits, sourceBits(config.encoding), dac.hardwareVolume))
        }
    }

    /** A DAC given back to Android during a long pause is claimed again here. */
    private fun ensureDac(): Boolean {
        if (dac.isOpen && !dac.dead) return true
        val again = usb.acquire() ?: return false
        dac = again
        return runCatching { start() }.isSuccess
    }

    override fun play() {
        if (!ensureDac() || !dac.play()) {
            broken = true
            return
        }
        listeners.forEach { it.onPositionAdvancing(System.currentTimeMillis()) }
    }

    override fun pause() = dac.pause()

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        if (broken || !dac.isOpen || dac.dead) {
            // Media3 builds a new output after this; without a DAC it goes to Android.
            throw AudioOutput.WriteException(-1, true)
        }
        dac.write(buffer, format, channels)
        return !buffer.hasRemaining()
    }

    override fun flush() = dac.drop()

    override fun stop() = Unit

    override fun release() {
        dac.drop()
        listeners.forEach { it.onReleased() }
    }

    override fun setVolume(volume: Float) = dac.setPlayerGain(volume)

    override fun isOffloadedPlayback() = false

    override fun getAudioSessionId() = config.audioSessionId

    override fun getSampleRate() = config.sampleRate

    override fun getBufferSizeInFrames(): Long = dac.bufferFrames.toLong()

    override fun getPositionUs(): Long = dac.positionFrames() * C.MICROS_PER_SECOND / config.sampleRate

    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT

    override fun isStalled() = false

    override fun addListener(listener: AudioOutput.Listener) {
        listeners.add(listener)
    }

    override fun removeListener(listener: AudioOutput.Listener) {
        listeners.remove(listener)
    }

    override fun setPlaybackParameters(playbackParams: PlaybackParameters) = Unit

    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) = Unit

    override fun setOffloadEndOfStream() = Unit

    override fun attachAuxEffect(effectId: Int) = Unit

    override fun setAuxEffectSendLevel(level: Float) = Unit

    override fun setPreferredDevice(preferredDevice: AudioDeviceInfo?) = Unit
}

fun sourceBits(encoding: Int): String = when (encoding) {
    C.ENCODING_PCM_16BIT -> "16 бит"
    C.ENCODING_PCM_24BIT -> "24 бита"
    C.ENCODING_PCM_32BIT -> "32 бита"
    C.ENCODING_PCM_FLOAT -> "float"
    else -> "8 бит"
}
