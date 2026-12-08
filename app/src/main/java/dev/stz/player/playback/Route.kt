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
