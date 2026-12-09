package dev.stz.usbaudio

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Rates that belong to the 44.1 kHz family; the rest are taken as 48 kHz ones. */
private fun cdFamily(rate: Int) = rate % 11025 == 0

/** Rates looked at when a DAC lists none of its own (a continuous range). */
private val commonRates = listOf(
    8000, 11025, 16000, 22050, 24000, 32000, 44100, 48000, 88200, 96000,
    176400, 192000, 352800, 384000, 705600, 768000,
)

/**
 * What a DAC can play, remembered after it was claimed once, so that the player can plan an
 * output while the DAC belongs to Android.
 */
class DacProfile internal constructor(
    val deviceName: String,
    val name: String,
    val info: String,
    val rates: List<Int>,
    private val bits: Map<Long, Int>,
) {
    /** Bits the DAC gets at this rate, or 0 when it cannot play it. */
    fun bitsFor(rate: Int, channels: Int): Int = bits[key(rate, channels)] ?: 0

    /**
     * The rate to send a file at [sourceRate] with: its own when the DAC takes it, otherwise
     * the nearest the DAC has in the same family (88.2 kHz goes to 44.1, 192 to 96), so that
     * the conversion is as gentle as it can be.
     */
    fun fitRate(sourceRate: Int): Int {
        if (sourceRate in rates || rates.isEmpty()) return sourceRate
        val family = rates.filter { cdFamily(it) == cdFamily(sourceRate) }.ifEmpty { rates }
        return family.filter { it <= sourceRate }.maxOrNull() ?: family.min()
    }

    internal companion object {
        fun key(rate: Int, channels: Int) = rate.toLong() * 16 + channels
    }
}

/**
 * A DAC claimed from Android. Every call goes to the native driver under one lock, so the
 * playback thread, the volume and the closing never step on each other.
 */
class UsbDac internal constructor(
    val device: UsbDevice,
    private val connection: UsbDeviceConnection,
    private var handle: Long,
) {
    val name: String = device.productName?.trim().orEmpty().ifEmpty { "USB ЦАП" }
    val info: String = NativeDac.info(handle)
    val rates: List<Int> = NativeDac.rates(handle).toList()

    val profile: DacProfile = run {
        val bits = HashMap<Long, Int>()
        for (rate in (rates + commonRates).distinct()) {
            for (channels in 1..8) {
                val b = NativeDac.bitsFor(handle, rate, channels)
                if (b > 0) bits[DacProfile.key(rate, channels)] = b
            }
        }
        DacProfile(device.deviceName, name, info, rates, bits)
    }

    private var copy: ByteBuffer = ByteBuffer.allocateDirect(0)

    /** What the stream runs at now; 0 before the first start. */
    @Volatile var rate = 0
        private set
    @Volatile var bits = 0
        private set

    val isOpen: Boolean get() = handle != 0L

    private fun state(): Int = synchronized(this) { if (handle == 0L) NativeDac.STATE_DEAD else NativeDac.state(handle) }

    val dead: Boolean get() = state() and NativeDac.STATE_DEAD != 0
    /** True when the volume is full and the samples go out exactly as decoded. */
    val untouched: Boolean get() = state() and NativeDac.STATE_UNTOUCHED != 0
    val feedback: Boolean get() = state() and NativeDac.STATE_FEEDBACK != 0
    val underruns: Int get() = synchronized(this) { if (handle == 0L) 0 else NativeDac.underruns(handle) }

    /** Sets up the stream for a new output; returns the DAC's bits, or a negative error. */
    @Synchronized
    fun start(rate: Int, channels: Int): Int {
        if (handle == 0L) return -10
        val result = NativeDac.start(handle, rate, channels)
        if (result > 0) {
            this.rate = rate
            bits = result
        }
        return result
    }

    @Synchronized
    fun play(): Boolean {
        if (handle == 0L) return false
        if (state() and NativeDac.STATE_STREAMING == 0 && !NativeDac.resume(handle)) return false
        NativeDac.setPlaying(handle, true)
        return true
    }

    @Synchronized
    fun pause() {
        if (handle != 0L) NativeDac.setPlaying(handle, false)
    }

    /** Drops everything not yet played (seek, skip, stop). */
    @Synchronized
    fun drop() {
        if (handle != 0L) NativeDac.drop(handle)
    }

    /**
     * Queues as much of [buffer] as fits and moves its position past what was taken.
     * [format] is one of the NativeDac formats.
     */
    @Synchronized
    fun write(buffer: ByteBuffer, format: Int, channels: Int): Int {
        if (handle == 0L || !buffer.hasRemaining()) return 0
        val taken = if (buffer.isDirect) {
            NativeDac.write(handle, buffer, buffer.position(), buffer.remaining(), format, channels)
        } else {
            if (copy.capacity() < buffer.remaining()) copy = ByteBuffer.allocateDirect(buffer.remaining()).order(ByteOrder.nativeOrder())
            copy.clear()
            copy.put(buffer.duplicate())
            NativeDac.write(handle, copy, 0, buffer.remaining(), format, channels)
        }
        buffer.position(buffer.position() + taken)
        return taken
    }

    /**
     * Takes out the samples that wait in the driver and have not been played, so that they
     * can be played after the DAC is claimed again, in the DAC's own channel count.
     */
    @Synchronized
    fun takeUnplayed(): IntArray = if (handle == 0L) IntArray(0) else NativeDac.takeUnplayed(handle)

    /** Puts back samples from [takeUnplayed], before anything new. */
    @Synchronized
    fun restore(samples: IntArray) {
        if (handle == 0L || samples.isEmpty()) return
        val buffer = ByteBuffer.allocateDirect(samples.size * 4).order(ByteOrder.nativeOrder())
        buffer.asIntBuffer().put(samples)
        NativeDac.write(handle, buffer, 0, buffer.capacity(), NativeDac.FORMAT_32, 0)
    }

    /** Frames played since the stream was started or dropped. */
    @Synchronized
    fun positionFrames(): Long = if (handle == 0L) 0 else NativeDac.position(handle)

    /**
     * Sets the loudness by scaling the samples; [db] is 0 or below, or negative infinity for
     * silence. The DAC's own volume control is never touched. Returns true at full volume,
     * when the samples go out untouched.
     */
    @Synchronized
    fun setVolume(db: Double): Boolean = handle != 0L && NativeDac.setVolume(handle, db) == 2

    /** The player's own volume (ducking), applied digitally on top. */
    @Synchronized
    fun setPlayerGain(gain: Float) {
        if (handle != 0L) NativeDac.setPlayerGain(handle, gain)
    }

    /** What went over USB and whether the samples were changed, for the report. */
    @Synchronized
    fun stats(): String = if (handle == 0L) "" else NativeDac.stats(handle)

    /** Gives the DAC back to Android. */
    @Synchronized
    fun close() {
        if (handle == 0L) return
        NativeDac.close(handle)
        handle = 0L
        connection.close()
    }
}
