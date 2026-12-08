package dev.stz.player.playback

import android.media.AudioManager
import kotlinx.coroutines.flow.MutableStateFlow

/** Where the current track goes through the USB driver. */
data class UsbRoute(
    val dacName: String,
    val rate: Int,
    val dacBits: Int,
    /** What the decoder hands over: "16 бит", "float" and so on. */
    val source: String,
    /** The DAC's own volume control does the loudness, so the samples go out untouched. */
    val hardwareVolume: Boolean,
)

/** What the screens show about the sound path of the current track. */
data class OutputStatus(
    /** Name of the decoder in use, for the diagnostics. */
    val decoder: String = "",
    /** Bits per sample of the file, when the file says so. */
    val fileBits: Int? = null,
    val sampleRateHz: Int? = null,
    /** Set while the USB driver plays; null when Android's own output does. */
    val usb: UsbRoute? = null,
    /** Android's output: its rate and sample format, when it is the one playing. */
    val androidRate: Int? = null,
    val androidFormat: String = "",
) {
    companion object {
        val flow = MutableStateFlow(OutputStatus())
    }
}

/**
 * Loudness of the DAC under the driver. Android's volume scale (keys and slider) is spread over
 * the range up to the ceiling, following the shape of Android's own media volume curve, so the
 * whole slider stays usable and its top is the ceiling.
 */
object DacVolume {
    private val curve = listOf(1.0 to -58.0, 20.0 to -40.0, 60.0 to -17.0, 100.0 to 0.0)

    /** dB for a place on Android's scale in percent. */
    fun dbAt(percent: Double): Double {
        if (percent <= 0) return Double.NEGATIVE_INFINITY
        if (percent <= curve.first().first) return curve.first().second
        for (i in 1 until curve.size) {
            val (x1, y1) = curve[i]
            val (x0, y0) = curve[i - 1]
            if (percent <= x1) return y0 + (y1 - y0) * (percent - x0) / (x1 - x0)
        }
        return 0.0
    }

    fun current(audio: AudioManager, ceilingPercent: Int): Double {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val index = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (index <= 0) return Double.NEGATIVE_INFINITY
        return dbAt(index.toDouble() / max * ceilingPercent.coerceIn(1, 100))
    }
}
