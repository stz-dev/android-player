package dev.stz.player.playback

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/** Where music comes out right now. */
enum class Route(val label: String) {
    PHONE("Телефон и провод"),
    BLUETOOTH("Bluetooth"),
    USB("USB ЦАП"),
}

private val usbTypes = setOf(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE)

private val bluetoothTypes = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
)

fun currentRoute(audio: AudioManager): Route {
    val types = if (Build.VERSION.SDK_INT >= 33) {
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        audio.getAudioDevicesForAttributes(media).map { it.type }
    } else {
        // Older Android does not say which device is in use; connected ones win in this order.
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
    }
    return when {
        types.any { it in usbTypes } -> Route.USB
        types.any { it in bluetoothTypes } -> Route.BLUETOOTH
        else -> Route.PHONE
    }
}

/** The name of the device music comes out of: "TANCHJIM BUNNY DSP", "Galaxy Buds3", "Динамик телефона". */
fun currentDeviceName(audio: AudioManager): String {
    val devices = if (Build.VERSION.SDK_INT >= 33) {
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        audio.getAudioDevicesForAttributes(media).toList()
    } else {
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .sortedBy { device ->
                when (device.type) {
                    in usbTypes -> 0
                    in bluetoothTypes -> 1
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> 2
                    else -> 3
                }
            }
    }
    val device = devices.firstOrNull() ?: return "Динамик телефона"
    return when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Динамик телефона"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Проводные наушники"
        else -> device.productName?.toString()?.takeIf { it.isNotBlank() && it != android.os.Build.MODEL } ?: "Динамик телефона"
    }
}
