package dev.stz.usbaudio

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.os.Handler
import android.os.Looper
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** After this long on pause the DAC stops getting packets, which saves battery. */
private const val STANDBY_MS = 10_000L

/** Rates that belong to the 44.1 kHz family; the rest are taken as 48 kHz ones. */
private fun cdFamily(rate: Int) = rate % 11025 == 0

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

    private val timer = Handler(Looper.getMainLooper())
    private val standby = Runnable { synchronized(this) { if (handle != 0L) NativeDac.standby(handle) } }
    private var copy: ByteBuffer = ByteBuffer.allocateDirect(0)

    /** What the stream runs at now; 0 before the first start. */
    @Volatile var rate = 0
        private set
    @Volatile var bits = 0
        private set
    private var channels = 2

    val isOpen: Boolean get() = handle != 0L

    private fun state(): Int = synchronized(this) { if (handle == 0L) NativeDac.STATE_DEAD else NativeDac.state(handle) }

    val dead: Boolean get() = state() and NativeDac.STATE_DEAD != 0
    val hardwareVolume: Boolean get() = state() and NativeDac.STATE_HARDWARE_VOLUME != 0
    val feedback: Boolean get() = state() and NativeDac.STATE_FEEDBACK != 0
    val underruns: Int get() = synchronized(this) { if (handle == 0L) 0 else NativeDac.underruns(handle) }
    val bufferFrames: Int get() = synchronized(this) { if (handle == 0L) 0 else NativeDac.bufferFrames(handle) }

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

    /** Bits the DAC gets at this rate, or 0 when it cannot play it. */
    @Synchronized
    fun bitsFor(rate: Int, channels: Int): Int = if (handle == 0L) 0 else NativeDac.bitsFor(handle, rate, channels)

    /** Sets up the stream for a new output; returns the DAC's bits, or a negative error. */
    @Synchronized
    fun start(rate: Int, channels: Int): Int {
        if (handle == 0L) return -10
        timer.removeCallbacks(standby)
        val result = NativeDac.start(handle, rate, channels)
        if (result > 0) {
            this.rate = rate
            this.channels = channels
            bits = result
        }
        return result
    }

    @Synchronized
    fun play(): Boolean {
        if (handle == 0L) return false
        timer.removeCallbacks(standby)
        if (state() and NativeDac.STATE_STREAMING == 0 && !NativeDac.resume(handle)) return false
        NativeDac.setPlaying(handle, true)
        return true
    }

    @Synchronized
    fun pause() {
        if (handle == 0L) return
        NativeDac.setPlaying(handle, false)
        timer.removeCallbacks(standby)
        timer.postDelayed(standby, STANDBY_MS)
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

    /** Frames played since the stream was started or dropped. */
    @Synchronized
    fun positionFrames(): Long = if (handle == 0L) 0 else NativeDac.position(handle)

    /**
     * Sets the loudness; [db] is below 0, or negative infinity for silence. Returns true when
     * the DAC's own control does it and the samples go out untouched.
     */
    @Synchronized
    fun setVolume(db: Double): Boolean = handle != 0L && NativeDac.setVolume(handle, db) == 2

    /** The player's own volume (ducking), applied digitally on top. */
    @Synchronized
    fun setPlayerGain(gain: Float) {
        if (handle != 0L) NativeDac.setPlayerGain(handle, gain)
    }

    /** Gives the DAC back to Android. */
    @Synchronized
    fun close() {
        if (handle == 0L) return
        timer.removeCallbacks(standby)
        NativeDac.close(handle)
        handle = 0L
        connection.close()
    }
}
