package dev.stz.usbaudio

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

private const val ACTION_PERMISSION = "dev.stz.usbaudio.PERMISSION"

/**
 * Finds a USB DAC, asks for access to it and claims it from Android when the player needs it.
 *
 * The DAC is held only while music plays: on pause it goes back to Android at once, so that
 * calls, videos and other apps play in the same headphones.
 *
 * [enabled] says whether direct output is switched on; [volumeDb] gives the loudness that a
 * freshly claimed DAC must get before any sound reaches it. The DAC's own volume control is
 * never written; the loudness is made digitally.
 */
class UsbDacManager(
    private val context: Context,
    private val enabled: () -> Boolean,
    private val volumeDb: () -> Double,
) {
    data class State(
        /** A DAC plugged in, whether or not it is claimed. */
        val device: UsbDevice? = null,
        val permitted: Boolean = false,
        /** The DAC when the driver holds it. */
        val dac: UsbDac? = null,
        /** Why direct output does not work, for the screen. */
        val problem: String = "",
    )

    private val usb = context.getSystemService(UsbManager::class.java)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val asked = mutableSetOf<String>()
    private val failed = mutableSetOf<String>()
    private val profiles = HashMap<String, DacProfile>()
    private val main = Handler(Looper.getMainLooper())
    private var pendingRelease: Runnable? = null

    /** The driver's figures from the last time it held a DAC, kept after it is given back. */
    @Volatile var lastStats: String = ""
        private set
    private val lines = ArrayDeque<String>()

    val available: Boolean get() = NativeDac.loaded

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val gone = intent.deviceExtra()
                    if (gone != null && gone.deviceName == _state.value.dac?.device?.deviceName) release("ЦАП отключён")
                    gone?.let {
                        failed.remove(it.deviceName)
                        asked.remove(it.deviceName)
                        synchronized(this@UsbDacManager) { profiles.remove(it.deviceName) }
                    }
                }
                ACTION_PERMISSION -> note(
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) "доступ разрешён" else "доступ не дан"
                )
            }
            scan()
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.deviceExtra(): UsbDevice? = getParcelableExtra(UsbManager.EXTRA_DEVICE)

    fun start() {
        val system = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(context, receiver, system, ContextCompat.RECEIVER_EXPORTED)
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED)
        if (!available) note("драйвер не загрузился")
        scan()
    }

    /** Looks at what is plugged in; asks for access once per plug-in when direct output is on. */
    fun scan() {
        val device = usb.deviceList.values.firstOrNull(::playsAudio)
        val permitted = device != null && usb.hasPermission(device)
        _state.update {
            it.copy(
                device = device,
                permitted = permitted,
                problem = when {
                    device == null -> ""
                    !permitted -> "Нужно разрешить доступ к ЦАПу"
                    device.deviceName in failed -> it.problem
                    else -> ""
                },
            )
        }
        if (device != null && !permitted && enabled() && asked.add(device.deviceName)) requestPermission()
    }

    fun requestPermission() {
        val device = _state.value.device ?: return
        val intent = Intent(ACTION_PERMISSION).setPackage(context.packageName)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        usb.requestPermission(device, pending)
    }

    /** True when a DAC could be claimed right now, without claiming it. */
    fun usable(): Boolean {
        val s = _state.value
        if (s.dac?.isOpen == true && s.dac.dead.not()) return true
        val device = s.device ?: return false
        return available && enabled() && s.permitted && device.deviceName !in failed
    }

    /**
     * The claimed DAC, claiming it first when it is plugged in, allowed and switched on.
     * Called on the playback thread when an output is being set up.
     */
    @Synchronized
    fun acquire(): UsbDac? {
        cancelPendingRelease()
        _state.value.dac?.let { dac ->
            if (dac.isOpen && !dac.dead) return dac
            release("ЦАП перестал отвечать")
        }
        if (!usable()) return null
        val device = _state.value.device ?: return null
        val connection = usb.openDevice(device)
        if (connection == null) {
            fail(device, "Android не открыл ЦАП")
            return null
        }
        val started = SystemClock.elapsedRealtime()
        val handle = NativeDac.open(connection.fileDescriptor)
        if (handle == 0L) {
            connection.close()
            fail(device, "Драйвер не смог занять ЦАП")
            return null
        }
        val dac = UsbDac(device, connection, handle)
        profiles[device.deviceName] = dac.profile
        // Loudness first, sound later.
        dac.setVolume(volumeDb())
        note("ЦАП занят за ${SystemClock.elapsedRealtime() - started} мс: ${dac.name}, ${dac.info}, частоты ${dac.rates}")
        _state.update { it.copy(dac = dac, problem = "") }
        return dac
    }

    /**
     * What the plugged-in DAC can play, without holding it: remembered from the last claim.
     * Only the first time after plugging in is the DAC claimed for a moment to learn it.
     */
    @Synchronized
    fun profile(): DacProfile? {
        if (!usable()) return null
        val device = _state.value.device ?: return null
        profiles[device.deviceName]?.let { return it }
        val held = _state.value.dac != null
        val dac = acquire() ?: return null
        if (!held) release("свойства ЦАПа прочитаны")
        return dac.profile
    }

    /** Gives the DAC back to Android, so that other apps and the system can use it. */
    @Synchronized
    fun release(why: String, only: UsbDac? = null) {
        cancelPendingRelease()
        val dac = _state.value.dac ?: return
        if (only != null && only !== dac) return
        lastStats = dac.stats()
        dac.close()
        note("ЦАП отпущен: $why")
        _state.update { it.copy(dac = null) }
    }

    /**
     * Gives the DAC back after [delayMs] unless it is claimed again before. Media3 closes one
     * output and opens the next on every seek and track change; handing the DAC to Android in
     * between would make Android see the headphones leave and come back each time.
     */
    @Synchronized
    fun releaseSoon(why: String, only: UsbDac?, delayMs: Long = 300) {
        cancelPendingRelease()
        val task = Runnable { release(why, only) }
        pendingRelease = task
        main.postDelayed(task, delayMs)
    }

    @Synchronized
    private fun cancelPendingRelease() {
        pendingRelease?.let(main::removeCallbacks)
        pendingRelease = null
    }

    /** Forgets earlier failures, so the next playback tries the driver again. */
    fun retry() {
        failed.clear()
        _state.update { it.copy(problem = "") }
        scan()
    }

    /** Gives the DAC back and does not claim it again until it is plugged in anew. */
    @Synchronized
    fun giveUp(why: String) {
        val device = _state.value.dac?.device ?: _state.value.device ?: return
        release(why)
        fail(device, why)
    }

    /** Applies the current loudness to a claimed DAC. */
    fun applyVolume(): Boolean? = _state.value.dac?.takeIf { it.isOpen }?.setVolume(volumeDb())

    private fun fail(device: UsbDevice, why: String) {
        failed.add(device.deviceName)
        note(why)
        _state.update { it.copy(problem = why) }
    }

    @Synchronized
    private fun note(text: String) {
        lines.addLast("${SystemClock.elapsedRealtime() / 1000 % 100000} $text")
        while (lines.size > 40) lines.removeFirst()
    }

    /** What the manager and the native driver did, for the diagnostics report. */
    @Synchronized
    fun log(): String = lines.joinToString("\n") + "\n--- драйвер\n" + if (available) NativeDac.log() else "не загружен"

    companion object {
        /** A device with an isochronous output on an AudioStreaming interface plays audio. */
        fun playsAudio(device: UsbDevice): Boolean = (0 until device.interfaceCount).any { i ->
            val face = device.getInterface(i)
            face.interfaceClass == UsbConstants.USB_CLASS_AUDIO && face.interfaceSubclass == 2 &&
                (0 until face.endpointCount).any { e ->
                    val endpoint = face.getEndpoint(e)
                    endpoint.type == UsbConstants.USB_ENDPOINT_XFER_ISOC && endpoint.direction == UsbConstants.USB_DIR_OUT
                }
        }
    }
}
