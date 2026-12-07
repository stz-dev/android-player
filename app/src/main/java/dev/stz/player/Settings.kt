package dev.stz.player

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ostrichbat2k.usbdac.UsbDacPreferences
import java.util.concurrent.CopyOnWriteArraySet

enum class OutputMode { STANDARD, SYSTEM_BIT_PERFECT, USB_DRIVER }

/** App settings; also the settings contract of the USB driver. */
class Settings(context: Context) : UsbDacPreferences {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArraySet<UsbDacPreferences.Listener>()

    private val _outputMode = MutableStateFlow(
        OutputMode.entries.getOrElse(prefs.getInt("outputMode", 0)) { OutputMode.STANDARD }
    )
    val outputModeFlow: StateFlow<OutputMode> = _outputMode.asStateFlow()

    var outputMode: OutputMode
        get() = _outputMode.value
        set(value) {
            if (value == _outputMode.value) return
            prefs.edit().putInt("outputMode", value.ordinal).apply()
            _outputMode.value = value
            listeners.forEach {
                it.onUsbEnabledChanged()
                it.onBitPerfectModeChanged()
            }
        }

    var lastTrackId: Long
        get() = prefs.getLong("lastTrackId", -1)
        set(value) = prefs.edit().putLong("lastTrackId", value).apply()

    var lastPositionMs: Long
        get() = prefs.getLong("lastPositionMs", 0)
        set(value) = prefs.edit().putLong("lastPositionMs", value).apply()

    override val enabled: Boolean get() = outputMode == OutputMode.USB_DRIVER
    override val bitPerfectMode: Boolean get() = outputMode == OutputMode.USB_DRIVER
    override var volumeDb: Int?
        get() = if (prefs.contains("volumeDb")) prefs.getInt("volumeDb", 0) else null
        set(value) {
            val edit = prefs.edit()
            if (value == null) edit.remove("volumeDb") else edit.putInt("volumeDb", value)
            edit.apply()
        }
    override val abxTestMode: Boolean = false
    override val volumeStepPercent: Int = 4
    // Keeps the driver's conservative ceiling: IEMs on a raw DAC get loud quickly.
    override val maxVolumePercent: Int = UsbDacPreferences.DEFAULT_MAX_VOLUME_PERCENT
    override val manualReleaseControl: Boolean = false

    override fun registerListener(listener: UsbDacPreferences.Listener) {
        listeners.add(listener)
    }

    override fun unregisterListener(listener: UsbDacPreferences.Listener) {
        listeners.remove(listener)
    }
}
