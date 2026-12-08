package dev.stz.player.playback

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** What Android says about the Bluetooth headphones that play now. */
data class BluetoothInfo(val device: String, val codec: String?)

/**
 * Reads the codec of the connected Bluetooth headphones. Since Android 14 an app may not choose
 * the codec (that needs a system permission), so Lucen only shows it.
 */
object BluetoothCodec {
    fun permitted(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // checked in the first line
    suspend fun read(context: Context): BluetoothInfo? {
        if (!permitted(context)) return null
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        val proxy = withTimeoutOrNull(2_000) {
            suspendCancellableCoroutine<BluetoothA2dp?> { done ->
                val listener = object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                        if (done.isActive) done.resume(proxy as? BluetoothA2dp)
                    }

                    override fun onServiceDisconnected(profile: Int) = Unit
                }
                if (!adapter.getProfileProxy(context, listener, BluetoothProfile.A2DP) && done.isActive) done.resume(null)
            }
        } ?: return null
        try {
            val device = proxy.connectedDevices.firstOrNull() ?: return null
            return BluetoothInfo(device.name ?: "Bluetooth", describe(codecConfig(proxy, device)))
        } catch (_: SecurityException) {
            return null
        } finally {
            adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy)
        }
    }

    private fun codecConfig(proxy: BluetoothA2dp, device: BluetoothDevice): Any? = runCatching {
        val status = BluetoothA2dp::class.java.getMethod("getCodecStatus", BluetoothDevice::class.java).invoke(proxy, device)
        status?.javaClass?.getMethod("getCodecConfig")?.invoke(status)
    }.getOrNull()

    private fun Any.number(getter: String): Long? = runCatching {
        (javaClass.getMethod(getter).invoke(this) as Number).toLong()
    }.getOrNull()

    private fun describe(config: Any?): String? {
        config ?: return null
        val type = config.number("getCodecType") ?: return null
        val name = when (type) {
            0L -> "SBC"
            1L -> "AAC"
            2L -> "aptX"
            3L -> "aptX HD"
            4L -> "LDAC"
            5L -> "LC3"
            6L -> "Opus"
            else -> "кодек $type"
        }
        val rate = when (config.number("getSampleRate")) {
            0x1L -> "44,1 кГц"
            0x2L -> "48 кГц"
            0x4L -> "88,2 кГц"
            0x8L -> "96 кГц"
            0x10L -> "176,4 кГц"
            0x20L -> "192 кГц"
            else -> null
        }
        val bits = when (config.number("getBitsPerSample")) {
            0x1L -> "16 бит"
            0x2L -> "24 бита"
            0x4L -> "32 бита"
            else -> null
        }
        val ldac = if (type == 4L) {
            when (config.number("getCodecSpecific1")) {
                1000L -> "990 кбит/с, качество"
                1001L -> "660 кбит/с"
                1002L -> "330 кбит/с"
                1003L -> "битрейт подстраивается"
                else -> null
            }
        } else {
            null
        }
        return listOfNotNull(name, rate, bits, ldac).joinToString(", ")
    }
}
