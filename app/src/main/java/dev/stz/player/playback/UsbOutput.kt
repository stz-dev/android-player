package dev.stz.player.playback

import android.media.AudioDeviceInfo
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import dev.stz.usbaudio.DacProfile
import dev.stz.usbaudio.UsbDac
import dev.stz.usbaudio.UsbDacManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

    // Android reports its outputs changing whenever the driver takes the DAC or gives it back,
    // and Media3 answers that by rebuilding the output from the current position. While the
    // driver plays, those reports are about the driver's own doing, so they are held back.
    private val listeners = HashMap<AudioOutputProvider.Listener, AudioOutputProvider.Listener>()

    override fun addListener(listener: AudioOutputProvider.Listener) {
        val filtered = AudioOutputProvider.Listener {
            if (usb.usable()) {
                PlaybackLog.add("Android сообщил о смене выходов: пропущено, играет драйвер")
            } else {
                listener.onFormatSupportChanged()
            }
        }
        synchronized(listeners) { listeners[listener] = filtered }
        super.addListener(filtered)
    }

    override fun removeListener(listener: AudioOutputProvider.Listener) {
        val filtered = synchronized(listeners) { listeners.remove(listener) } ?: return
        super.removeListener(filtered)
    }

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
        val profile = if (isPcm(formatConfig)) usb.profile() else null
        if (profile != null && profile.bitsFor(format.sampleRate, format.channelCount) > 0) {
            val config = AudioOutputProvider.OutputConfig.Builder()
                .setEncoding(format.pcmEncoding)
                .setSampleRate(format.sampleRate)
                .setChannelMask(Util.getAudioTrackChannelConfig(format.channelCount))
                .setBufferSize(UsbAudioOutput.bufferFrames(format.sampleRate) * Util.getPcmFrameSize(format.pcmEncoding, format.channelCount))
                .setAudioAttributes(formatConfig.audioAttributes)
                .setAudioSessionId(formatConfig.audioSessionId)
                .setVirtualDeviceId(formatConfig.virtualDeviceId)
                .build()
            remember(config)
            return config
        }
        if (profile != null) {
            // Android plays it, and it can only reach the DAC when the driver lets it go.
            PlaybackLog.add("ЦАП не берёт ${format.sampleRate} Гц, ${format.channelCount} кан.: вывод через Android")
            usb.giveUp("Формат не подходит ЦАПу: ${format.sampleRate} Гц, ${format.channelCount} кан.")
        }
        return super.getOutputConfig(formatConfig)
    }

    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
        // The DAC is not claimed here: the output takes it when it starts playing.
        val profile = if (isForUsb(config)) usb.profile() else null
        if (profile != null) return UsbAudioOutput(usb, profile, config)
        OutputStatus.flow.update { it.copy(usb = null) }
        return super.getAudioOutput(config)
    }
}

/**
 * One output on the USB driver, for one format, as Media3 sees it. It holds the DAC only while
 * playing: a pause gives it back to Android, keeping the samples that were not played yet,
 * and play claims it again and plays those first, so nothing is lost or repeated.
 */
class UsbAudioOutput(
    private val usb: UsbDacManager,
    profile: DacProfile,
    private val config: AudioOutputProvider.OutputConfig,
) : AudioOutput {
    private val listeners = CopyOnWriteArraySet<AudioOutput.Listener>()
    private val channels = Integer.bitCount(config.channelMask).coerceAtLeast(1)
    private val format = driverFormat(config.encoding)
    private val main = Handler(Looper.getMainLooper())
    private val park = Runnable { park() }

    private val lock = Any()
    private var dac: UsbDac? = null
    private var playing = false
    private var broken = false
    private var gain = 1f
    /** Frames played under earlier claims of the DAC since the last flush. */
    private var baseFrames = 0L
    /** Samples taken out of the driver at the last pause, in the DAC's channel count. */
    private var unplayed: IntArray? = null

    // Media3 counts the player ready only once the output holds some sound, so before the
    // DAC is claimed the output keeps up to the driver's ring of sound here, in the decoder's
    // format, and hands it to the driver first when playback starts.
    private val frameBytes = Util.getPcmFrameSize(config.encoding, channels)
    private val waiting: ByteBuffer =
        ByteBuffer.allocateDirect(bufferFrames(config.sampleRate) * frameBytes).order(ByteOrder.nativeOrder())

    init {
        PlaybackLog.add("USB: вывод ${config.sampleRate} Гц, ${sourceBits(config.encoding)}; ЦАП займу при старте")
        OutputStatus.flow.update {
            it.copy(
                usb = UsbRoute(
                    profile.name, config.sampleRate, profile.bitsFor(config.sampleRate, channels),
                    sourceBits(config.encoding), it.usb?.untouched ?: false,
                ),
            )
        }
    }

    /** Keeps what fits of [buffer] for the start; true when all of it was kept. */
    private fun keep(buffer: ByteBuffer): Boolean {
        // Room left after the samples saved at the last pause, counted generously.
        val saved = (unplayed?.size ?: 0) / channels * frameBytes
        val room = (waiting.capacity() - saved - waiting.position()) / frameBytes * frameBytes
        val take = minOf(room, buffer.remaining() / frameBytes * frameBytes)
        if (take > 0) {
            val part = buffer.duplicate()
            part.limit(part.position() + take)
            waiting.put(part)
            buffer.position(buffer.position() + take)
        }
        return !buffer.hasRemaining()
    }

    /** Claims the DAC and starts the stream; false when that did not work. */
    private fun claim(): Boolean {
        val held = dac
        if (held != null && held.isOpen && !held.dead) return true
        dac = null
        val claimed = usb.acquire() ?: run {
            PlaybackLog.add("USB: ЦАП не занялся" + usb.state.value.problem.let { if (it.isEmpty()) "" else ": $it" })
            return false
        }
        val bits = claimed.start(config.sampleRate, channels)
        if (bits <= 0) {
            PlaybackLog.add("USB: поток не запустился ($bits)")
            // The next output goes through Android, which gets the DAC back.
            usb.giveUp("Поток на ЦАП не запустился")
            return false
        }
        claimed.setPlayerGain(gain)
        unplayed?.let {
            claimed.restore(it)
            PlaybackLog.add("USB: доиграю ${it.size} сохранённых сэмплов")
        }
        unplayed = null
        if (waiting.position() > 0) {
            waiting.flip()
            val total = waiting.remaining()
            claimed.write(waiting, format, channels)
            PlaybackLog.add("USB: отдал ЦАПу накопленные ${total / frameBytes} кадров" +
                if (waiting.hasRemaining()) ", ${waiting.remaining() / frameBytes} не влезли" else "")
            waiting.clear()
        }
        dac = claimed
        PlaybackLog.add("USB: ${config.sampleRate} Гц, ${sourceBits(config.encoding)} -> ЦАП $bits бит")
        OutputStatus.flow.update {
            it.copy(usb = UsbRoute(claimed.name, config.sampleRate, bits, sourceBits(config.encoding), claimed.untouched))
        }
        return true
    }

    /** On pause: keeps what was not played and gives the DAC back to Android. */
    private fun park() {
        synchronized(lock) {
            val held = dac ?: return
            if (playing) return
            baseFrames += held.positionFrames()
            unplayed = held.takeUnplayed()
            dac = null
            PlaybackLog.add("USB: пауза, ЦАП отдан Android, сохранено ${unplayed?.size ?: 0} сэмплов")
            usb.release("пауза: ЦАП отдан Android", only = held)
        }
    }

    override fun play() {
        main.removeCallbacks(park)
        synchronized(lock) {
            playing = true
            if (!claim() || dac?.play() != true) {
                broken = true
                return
            }
        }
        listeners.forEach { it.onPositionAdvancing(System.currentTimeMillis()) }
    }

    override fun pause() {
        synchronized(lock) {
            playing = false
            dac?.pause()
        }
        // The last packets on their way still play out; then the DAC goes back.
        main.removeCallbacks(park)
        main.postDelayed(park, PARK_DELAY_MS)
    }

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        synchronized(lock) {
            if (broken) throw AudioOutput.WriteException(-1, true)
            // Without the DAC (before the start or on pause) the sound waits here.
            val held = dac ?: return keep(buffer)
            if (!held.isOpen || held.dead) {
                // Media3 builds a new output after this; without a DAC it goes to Android.
                throw AudioOutput.WriteException(-1, true)
            }
            held.write(buffer, format, channels)
            return !buffer.hasRemaining()
        }
    }

    override fun flush() {
        synchronized(lock) {
            dac?.drop()
            unplayed = null
            waiting.clear()
            baseFrames = 0
        }
    }

    override fun stop() = Unit

    override fun release() {
        main.removeCallbacks(park)
        synchronized(lock) {
            dac?.drop()
            // Media3 pauses and closes the output on every seek and track change, then opens the
            // next one at once: the DAC goes back to Android only if nothing claims it soon.
            if (!playing) dac?.let { usb.releaseSoon("вывод закрыт", only = it) }
            dac = null
            unplayed = null
            waiting.clear()
        }
        listeners.forEach { it.onReleased() }
    }

    override fun setVolume(volume: Float) {
        synchronized(lock) {
            gain = volume
            dac?.setPlayerGain(volume)
        }
    }

    override fun isOffloadedPlayback() = false

    override fun getAudioSessionId() = config.audioSessionId

    override fun getSampleRate() = config.sampleRate

    override fun getBufferSizeInFrames(): Long = bufferFrames(config.sampleRate).toLong()

    override fun getPositionUs(): Long = synchronized(lock) {
        (baseFrames + (dac?.positionFrames() ?: 0)) * C.MICROS_PER_SECOND / config.sampleRate
    }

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

    companion object {
        /** How long after a pause the DAC goes back to Android: the packets in flight play out. */
        private const val PARK_DELAY_MS = 150L

        /** The driver's ring: 0.3 s, as kRingSeconds in usb_dac.cpp. */
        fun bufferFrames(rate: Int) = rate * 3 / 10
    }
}

fun sourceBits(encoding: Int): String = when (encoding) {
    C.ENCODING_PCM_16BIT -> "16 бит"
    C.ENCODING_PCM_24BIT -> "24 бита"
    C.ENCODING_PCM_32BIT -> "32 бита"
    C.ENCODING_PCM_FLOAT -> "float"
    else -> "8 бит"
}
