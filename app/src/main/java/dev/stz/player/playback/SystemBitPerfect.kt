package dev.stz.player.playback

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow

/** What actually happens to the current track on its way out. */
data class OutputStatus(
    val sourceBits: Int? = null,
    val sampleRateHz: Int? = null,
    val systemMessage: String = "",
    val systemBitPerfect: Boolean = false,
    /** Name of the decoder in use, for the diagnostics. */
    val decoder: String = "",
    /** Whether the decoder hands over more than 16 bits. */
    val decodedHighRes: Boolean = false,
) {
    companion object {
        val flow = MutableStateFlow(OutputStatus())
    }
}

/** Android 14+ bit-perfect mixer mode for USB outputs. */
class SystemBitPerfect(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)

    private val mediaAttributes = android.media.AudioAttributes.Builder()
        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private fun usbOutput(): AudioDeviceInfo? =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }

    /** Asks for bit-perfect output in exactly this PCM format. Returns success and an explanation. */
    fun apply(sampleRateHz: Int, channels: Int, encoding: Int): Pair<Boolean, String> {
        if (Build.VERSION.SDK_INT < 34) return false to "Нужен Android 14 или новее"
        return apply34(sampleRateHz, channels, encoding)
    }

    @RequiresApi(34)
    private fun apply34(sampleRateHz: Int, channels: Int, encoding: Int): Pair<Boolean, String> {
        val device = usbOutput() ?: return false to "USB ЦАП не найден"
        val bitPerfect = audioManager.getSupportedMixerAttributes(device)
            .filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
        if (bitPerfect.isEmpty()) {
            return false to "Телефон не предлагает bit-perfect для этого ЦАПа"
        }
        val match = bitPerfect.firstOrNull {
            it.format.sampleRate == sampleRateHz &&
                it.format.channelCount == channels &&
                it.format.encoding == encoding
        }
        if (match == null) {
            clear()
            return false to "Нет bit-perfect формата ${describe(sampleRateHz, encoding)}"
        }
        val accepted = audioManager.setPreferredMixerAttributes(mediaAttributes, device, match)
        return if (accepted) {
            true to "Bit-perfect: ${describe(sampleRateHz, encoding)}"
        } else {
            false to "Система отклонила запрос bit-perfect"
        }
    }

    fun clear() {
        if (Build.VERSION.SDK_INT < 34) return
        val device = usbOutput() ?: return
        audioManager.clearPreferredMixerAttributes(mediaAttributes, device)
    }

    /** Everything the phone reports for the connected DAC, for the diagnostics screen. */
    fun describeSupport(): String {
        if (Build.VERSION.SDK_INT < 34) return "Android ниже 14: системного bit-perfect нет"
        return describeSupport34()
    }

    @RequiresApi(34)
    private fun describeSupport34(): String {
        val device = usbOutput() ?: return "USB ЦАП не подключён (или занят USB-драйвером)"
        val all = audioManager.getSupportedMixerAttributes(device)
        val lines = all.map {
            val kind = if (it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) {
                "bit-perfect"
            } else {
                "обычный"
            }
            "$kind: ${describe(it.format.sampleRate, it.format.encoding)}, каналов ${it.format.channelCount}"
        }
        return buildString {
            appendLine(device.productName)
            if (lines.isEmpty()) append("Телефон не сообщает ни одного формата микшера")
            else append(lines.joinToString("\n"))
        }
    }

    private fun describe(sampleRateHz: Int, encoding: Int): String {
        val bits = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> "16 бит"
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24 бит"
            AudioFormat.ENCODING_PCM_32BIT -> "32 бит"
            AudioFormat.ENCODING_PCM_FLOAT -> "float"
            else -> "формат $encoding"
        }
        return "${sampleRateHz / 1000.0} кГц, $bits"
    }
}
