package dev.stz.player.ui

import dev.stz.player.playback.PlaybackLog
import dev.stz.player.playback.Route
import dev.stz.player.playback.currentRoute
import androidx.compose.material3.Switch
import android.content.ClipData
import android.content.ClipboardManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.stz.player.OutputMode
import dev.stz.player.playback.OutputStatus
import dev.stz.player.playback.SystemBitPerfect
import dev.stz.usbdac.UsbAudioManager
import kotlin.math.roundToInt

/** One honest line about the output path of the current track. */
@Composable
fun outputLabel(model: PlayerViewModel): String {
    val prefs by model.app.settings.flow.collectAsState()
    val status by OutputStatus.flow.collectAsState()
    val route by model.app.usb.playbackRoute.collectAsState()
    val bits = status.sourceBits
    return when (prefs.outputMode) {
        OutputMode.STANDARD -> "Обычный вывод Android"
        OutputMode.SYSTEM_BIT_PERFECT -> when {
            status.systemBitPerfect && bits != null && bits > 16 -> "Файл $bits бит урезан до 16: не bit-perfect"
            else -> status.systemMessage.ifEmpty { "Системный bit-perfect: ждёт воспроизведения" }
        }
        OutputMode.USB_DRIVER -> when (val r = route) {
            is UsbAudioManager.PlaybackRoute.Direct ->
                if (bits != null && bits > 16 && !status.decodedHighRes) {
                    "USB-драйвер: файл $bits бит декодирован в 16"
                } else {
                    "USB-драйвер: напрямую, ${r.sampleRateHz / 1000.0} кГц, ЦАП ${r.bitDepth ?: "?"} бит"
                }
            is UsbAudioManager.PlaybackRoute.Fallback -> "USB-драйвер не активен: обычный вывод"
            UsbAudioManager.PlaybackRoute.Switching -> "USB-драйвер: переключение"
        }
    }
}

fun title(mode: OutputMode) = when (mode) {
    OutputMode.STANDARD -> "Обычный"
    OutputMode.SYSTEM_BIT_PERFECT -> "Системный bit-perfect"
    OutputMode.USB_DRIVER -> "USB-драйвер (эксперимент)"
}

private fun description(mode: OutputMode, hiRes: Boolean) = when (mode) {
    OutputMode.STANDARD -> "Звук идёт через микшер Android"
    OutputMode.SYSTEM_BIT_PERFECT -> "Android 14+, только 16 бит. Зависит от прошивки телефона"
    OutputMode.USB_DRIVER -> if (hiRes) "Напрямую на ЦАП в обход Android, FLAC до 24 бит" else "Напрямую на ЦАП в обход Android, 16 бит"
}

@Composable
fun OutputScreen(model: PlayerViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    val overlay = LocalOverlay.current
    val prefs by model.app.settings.flow.collectAsState()
    val devices by model.app.usb.devices.collectAsState()
    val log by model.app.usb.diagnosticLog.collectAsState()
    var details by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val mode = prefs.outputMode
    val status = outputLabel(model)
    val route = remember(devices, refresh, mode) { currentRoute(context.getSystemService(AudioManager::class.java)) }
    val playing by OutputStatus.flow.collectAsState()
    val systemInfo = remember(mode, devices, refresh) { SystemBitPerfect(context).describeSupport() }
    val dacName = devices.firstOrNull()?.displayName ?: remember(devices, refresh) {
        context.getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE }
            ?.productName?.toString()
    }

    val report = buildString {
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        appendLine("Режим: ${title(mode)}")
        appendLine("Статус: $status")
        appendLine("Декодер: ${playing.decoder.ifEmpty { "ещё не запускался" }}, больше 16 бит: ${playing.decodedHighRes}")
        appendLine("--- Журнал переключения")
        appendLine(PlaybackLog.text())
        appendLine("--- Система")
        appendLine(systemInfo)
        appendLine("--- USB-драйвер")
        devices.forEach { appendLine("${it.displayName}, доступ: ${if (it.hasPermission) "есть" else "нет"}") }
        // Moving the slider writes dozens of volume lines; one of each kind is enough.
        val volume = Regex("User set volume|STREAM_MUSIC changed")
        var shown = 0
        var lastVolume = ""
        for (line in log) {
            val kind = volume.find(line)?.value
            if (kind != null && kind == lastVolume) continue
            lastVolume = kind.orEmpty()
            appendLine(line)
            if (++shown == 60) break
        }
    }

    fun select(option: OutputMode) {
        if (option == mode) return
        if (option == OutputMode.STANDARD) {
            model.app.settings.update { copy(outputMode = option) }
        } else {
            overlay.show {
                SectionTitle("Сначала вынь наушники из ушей")
                Text(
                    "В прямом режиме системное ограничение громкости может не действовать. " +
                        "Включи музыку, убавь громкость и только потом надевай.",
                    Modifier.padding(horizontal = 24.dp),
                )
                MenuRow(null, "Включить") {
                    model.app.settings.update { copy(outputMode = option) }
                    overlay.close()
                }
                MenuRow(null, "Отмена") { overlay.close() }
            }
        }
    }

    GlassScreen("Звук и ЦАП", padding, onBack) {
        item {
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glassPane().padding(20.dp)) {
                Text(dacName ?: "USB ЦАП не подключён", style = MaterialTheme.typography.titleLarge)
                Text(status, color = MaterialTheme.colorScheme.primary)
                devices.filterNot { it.hasPermission }.forEach { device ->
                    Button(onClick = { model.app.usb.requestPermission(device.device) }) { Text("Разрешить доступ") }
                }
                if (mode == OutputMode.USB_DRIVER) {
                    OutlinedButton(onClick = { model.app.usb.retryActivation() }) { Text("Подключить ЦАП заново") }
                }
            }
        }
        item { SectionTitle("Свой ресемплер") }
        item {
            Text(
                "Плеер сам пересчитывает частоту под телефон вместо Android. Включается отдельно " +
                    "для каждого вывода. Сравни на слух: при первом включении убавь громкость.",
                Modifier.padding(start = 24.dp, end = 24.dp, bottom = 10.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        items(Route.entries.size) { index ->
            val option = Route.entries[index]
            val checked = when (option) {
                Route.PHONE -> prefs.resamplePhone
                Route.BLUETOOTH -> prefs.resampleBluetooth
                Route.USB -> prefs.resampleUsb
            }
            fun set(value: Boolean) = model.app.settings.update {
                when (option) {
                    Route.PHONE -> copy(resamplePhone = value)
                    Route.BLUETOOTH -> copy(resampleBluetooth = value)
                    Route.USB -> copy(resampleUsb = value)
                }
            }
            val how = when (option) {
                Route.PHONE -> "Режим вывода: обычный"
                Route.BLUETOOTH -> "Режим вывода: обычный. Кодек выбирается в настройках телефона"
                Route.USB -> "Только в обычном режиме ЦАПа"
            }
            Column(Modifier.segment(index, Route.entries.size) { set(!checked) }) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(if (option == route) "${option.label} · сейчас" else option.label) },
                    supportingContent = { Text(how) },
                    trailingContent = { Switch(checked = checked, onCheckedChange = ::set) },
                )
            }
        }
        item { SectionTitle("Режим вывода для USB ЦАПа") }
        items(OutputMode.entries.size) { index ->
            val option = OutputMode.entries[index]
            Column(Modifier.segment(index, OutputMode.entries.size) { select(option) }) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { RadioButton(selected = mode == option, onClick = null) },
                    headlineContent = { Text(title(option)) },
                    supportingContent = { Text(description(option, prefs.hiRes)) },
                )
            }
        }
        item { SectionTitle("Разрядность") }
        item {
            fun toggle() {
                if (prefs.hiRes) {
                    model.app.settings.update { copy(hiRes = false) }
                } else {
                    overlay.show {
                        SectionTitle("Сначала вынь наушники из ушей")
                        Text(
                            "24 бита ещё не проверены на твоём телефоне, а прошлая попытка дала громкий " +
                                "искажённый звук. Убавь громкость до минимума, включи FLAC и поднеси " +
                                "наушник к уху. Если что-то не так, сразу выключи.",
                            Modifier.padding(horizontal = 24.dp),
                        )
                        MenuRow(null, "Включить") {
                            model.app.settings.update { copy(hiRes = true) }
                            overlay.close()
                        }
                        MenuRow(null, "Отмена") { overlay.close() }
                    }
                }
            }
            Column(Modifier.segment(0, 1) { toggle() }) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text("24 бита для FLAC (проверка)") },
                    supportingContent = { Text("Свой декодер FFmpeg. Не действует в системном bit-perfect; ресемплер на такие FLAC не действует") },
                    trailingContent = { Switch(checked = prefs.hiRes, onCheckedChange = { toggle() }) },
                )
            }
        }
        item { SectionTitle("Потолок громкости ЦАПа") }
        item {
            var preview by remember { mutableStateOf<Int?>(null) }
            fun percent(fraction: Float) = (10 + fraction * 90).roundToInt()
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text("${preview ?: prefs.maxVolumePercent}% · действует в режиме USB-драйвера")
                BigSlider(
                    (prefs.maxVolumePercent - 10) / 90f,
                    onChange = { preview = percent(it) },
                    onDone = {
                        val wanted = percent(it)
                        preview = null
                        if (wanted > 60 && wanted > prefs.maxVolumePercent) {
                            overlay.show {
                                SectionTitle("Поднять потолок до $wanted%?")
                                Text(
                                    "Внутриканальные наушники на прямом ЦАПе могут играть очень громко.",
                                    Modifier.padding(horizontal = 24.dp),
                                )
                                MenuRow(null, "Поднять") {
                                    model.app.settings.update { copy(maxVolumePercent = wanted) }
                                    overlay.close()
                                }
                                MenuRow(null, "Отмена") { overlay.close() }
                            }
                        } else {
                            model.app.settings.update { copy(maxVolumePercent = wanted) }
                        }
                    },
                )
            }
        }
        item {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
                OutlinedButton(onClick = {
                    refresh++
                    details = !details
                }) { Text(if (details) "Скрыть подробности" else "Подробности для отладки") }
                if (details) {
                    OutlinedButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Диагностика", report))
                    }) { Text("Скопировать") }
                    Text(report, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
