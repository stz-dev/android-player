package dev.stz.player.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import dev.stz.player.playback.BluetoothCodec
import dev.stz.player.playback.BluetoothInfo
import dev.stz.player.playback.OutputStatus
import dev.stz.player.playback.PlaybackLog
import dev.stz.player.playback.Route
import dev.stz.player.playback.currentRoute
import kotlin.math.roundToInt

/** "44,1 кГц", "48 кГц": one way of writing a rate across the app. */
fun khz(rate: Int): String {
    // Up to three decimals, trailing zeros dropped: 44,1 · 48 · 11,025.
    val digits = "%.3f".format(rate / 1000.0).trimEnd('0').trimEnd(',', '.')
    return "$digits кГц"
}

/** One honest line about where the current track goes. */
@Composable
fun outputLabel(model: PlayerViewModel): String {
    val status by OutputStatus.flow.collectAsState()
    val usb by model.app.usb.state.collectAsState()
    val route = status.usb
    // The route stays while paused, when the DAC is lent to Android.
    if (route != null && usb.device != null) {
        val file = status.sampleRateHz
        val untouched = route.untouched && (file == null || file == route.rate) && (status.fileBits ?: 16) <= route.dacBits
        val how = when {
            untouched -> "bit-perfect"
            file != null && file != route.rate -> "частота пересчитана из ${khz(file)}"
            !route.untouched -> "громкость цифровая"
            else -> "файл глубже ЦАПа"
        }
        return "Напрямую на ЦАП · ${khz(route.rate)} · ${route.dacBits} бит · $how"
    }
    val rate = status.androidRate ?: return "Вывод ещё не открыт"
    return "Через Android · ${khz(rate)} · ${status.androidFormat}"
}

/**
 * Says plainly whether the music goes to the DAC directly, from facts rather than settings:
 * the driver holds the DAC, Android no longer lists it as an output, the DAC confirmed the
 * rate, and how many samples went out unchanged.
 */
private fun directCheck(context: Context, model: PlayerViewModel, enabled: Boolean): String {
    val usb = model.app.usb
    val state = usb.state.value
    val status = OutputStatus.flow.value
    val dac = state.dac
    val androidUsb = context.getSystemService(AudioManager::class.java)
        .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .filter { it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE }
    val lines = mutableListOf<String>()
    lines += when {
        !enabled -> "ИТОГ: прямой вывод выключен в настройках, звук идёт через Android"
        state.device == null -> "ИТОГ: USB ЦАП не подключён"
        !state.permitted -> "ИТОГ: нет доступа к ЦАПу, звук идёт через Android"
        // Claimed interfaces belong to the driver alone: Android's own driver is detached from
        // them, whatever its device list still says for a while.
        dac != null && !dac.dead ->
            "ИТОГ: НАПРЯМУЮ. Драйвер занял все звуковые интерфейсы ЦАПа, драйвер Android от них отцеплен: " +
                "звук идёт только через Lucen"
        dac != null -> "ИТОГ: драйвер держал ЦАП, но связь с ним пропала"
        status.usb != null -> "ИТОГ: на паузе. ЦАП отдан Android, при запуске музыки драйвер заберёт его снова"
        else -> "ИТОГ: сейчас звук идёт через Android" + state.problem.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
    }
    lines += "драйвер держит ЦАП: ${if (dac != null) "да" else "нет"}"
    lines += "в списке выходов Android: " + if (androidUsb.isEmpty()) "USB нет" else
        "${androidUsb.joinToString { it.productName }}" + if (dac != null) " (только название: играть в него Android не может)" else ""
    status.usb?.let { route ->
        val file = status.sampleRateHz
        lines += "файл: ${file?.let(::khz) ?: "?"}, ${status.fileBits?.let { "$it бит" } ?: "?"}, декодер отдаёт ${route.source}"
        lines += "в ЦАП: ${khz(route.rate)}, ${route.dacBits} бит" +
            if (file != null && file != route.rate) " (частота пересчитана)" else " (частота файла)"
    }
    val stats = dac?.stats()?.takeIf { it.isNotEmpty() } ?: usb.lastStats
    if (stats.isNotEmpty()) {
        lines += if (dac == null) "--- драйвер, последний раз:" else "--- драйвер сейчас:"
        lines += stats
    }
    return lines.joinToString("\n")
}

/** The subtitle of the settings link. */
@Composable
fun outputSummary(model: PlayerViewModel): String {
    val prefs by model.app.settings.flow.collectAsState()
    return if (prefs.usbDirect) "Прямой вывод на USB ЦАП, Hi-Res" else "Hi-Res через Android"
}

@Composable
fun OutputScreen(model: PlayerViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    val overlay = LocalOverlay.current
    val prefs by model.app.settings.flow.collectAsState()
    val usb by model.app.usb.state.collectAsState()
    val playing by OutputStatus.flow.collectAsState()
    var details by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val status = outputLabel(model)
    val route = remember(usb, refresh) { currentRoute(context.getSystemService(AudioManager::class.java)) }
    var bluetooth by remember { mutableStateOf<BluetoothInfo?>(null) }
    var bluetoothAllowed by remember { mutableStateOf(BluetoothCodec.permitted(context)) }
    val askBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        bluetoothAllowed = granted
        refresh++
    }
    LaunchedEffect(route, bluetoothAllowed, refresh) {
        bluetooth = if (route == Route.BLUETOOTH) BluetoothCodec.read(context) else null
    }
    val dac = usb.dac

    val report = buildString {
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        appendLine("Lucen $version · ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        appendLine("=== Проверка прямого вывода")
        appendLine(directCheck(context, model, prefs.usbDirect))
        appendLine("=== Подробно")
        appendLine("Прямой вывод: ${if (prefs.usbDirect) "включён" else "выключен"}, потолок ${prefs.maxVolumePercent}%")
        appendLine("Статус: $status")
        appendLine("Сейчас: ${route.label}")
        appendLine("Декодер: ${playing.decoder.ifEmpty { "ещё не запускался" }}, файл ${playing.fileBits ?: "?"} бит, ${playing.sampleRateHz ?: "?"} Гц")
        usb.device?.let { appendLine("USB: ${it.productName}, доступ ${if (usb.permitted) "есть" else "нет"}") }
        if (dac != null) appendLine("ЦАП: ${dac.info}; частоты ${dac.rates}")
        if (usb.problem.isNotEmpty()) appendLine("Проблема: ${usb.problem}")
        bluetooth?.let { appendLine("Bluetooth: ${it.device}, ${it.codec ?: "кодек не виден"}") }
        appendLine("--- Журнал воспроизведения")
        appendLine(PlaybackLog.text())
        appendLine("--- USB")
        appendLine(model.app.usb.log())
    }

    fun setDirect(on: Boolean) {
        if (!on) {
            model.app.settings.update { copy(usbDirect = false) }
            return
        }
        overlay.show {
            SectionTitle("Сначала вынь наушники из ушей")
            Text(
                "Звук пойдёт на ЦАП в обход Android. Громкость ограничена потолком ниже, " +
                    "но включи музыку, убавь громкость и только потом надевай.",
                Modifier.padding(horizontal = 24.dp),
            )
            MenuRow(null, "Включить") {
                model.app.settings.update { copy(usbDirect = true) }
                overlay.close()
            }
            MenuRow(null, "Отмена") { overlay.close() }
        }
    }

    GlassScreen("Звук и ЦАП", padding, onBack) {
        item {
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().glassPane().padding(20.dp)) {
                Text(
                    dac?.name ?: usb.device?.productName ?: bluetooth?.device ?: route.label,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(status, color = MaterialTheme.colorScheme.primary)
                if (usb.problem.isNotEmpty()) Text(usb.problem, style = MaterialTheme.typography.bodyMedium)
                if (usb.device != null && !usb.permitted) {
                    Button(onClick = { model.app.usb.requestPermission() }) { Text("Разрешить доступ к ЦАПу") }
                } else if (usb.device != null && prefs.usbDirect && dac == null && usb.problem.isNotEmpty()) {
                    OutlinedButton(onClick = { model.app.usb.retry() }) { Text("Попробовать снова") }
                }
            }
        }
        item { SectionTitle("USB ЦАП") }
        item {
            Column(Modifier.segment(0, 1) { setDirect(!prefs.usbDirect) }) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text("Прямой вывод") },
                    supportingContent = {
                        Text(
                            "Пока играет музыка, свой драйвер забирает ЦАП у Android: файл идёт с родной частотой " +
                                "и всеми битами (FLAC до 24 бит, MP3). На паузе ЦАП сразу возвращается Android, и звонки, " +
                                "видео и другие приложения звучат в тех же наушниках. Громкость плеер меняет сам, " +
                                "цифрово (с дизером); настройки ЦАПа не трогаются"
                        )
                    },
                    trailingContent = { Switch(checked = prefs.usbDirect, onCheckedChange = ::setDirect) },
                )
            }
        }
        item { SectionTitle("Потолок громкости ЦАПа") }
        item {
            var preview by remember { mutableStateOf<Int?>(null) }
            fun percent(fraction: Float) = (10 + fraction * 90).roundToInt()
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text(
                    "${preview ?: prefs.maxVolumePercent}% · при прямом выводе вся шкала громкости " +
                        "растягивается до этого потолка. На 100% звук идёт без изменений (bit-perfect)",
                )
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
        item { SectionTitle("Телефон и Bluetooth") }
        item {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text(
                    "FLAC декодирует FFmpeg и отдаёт Android с родной частотой и 24 битами (float), " +
                        "без урезания до 16. Дальше звук смешивает Android.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (route == Route.BLUETOOTH) {
                    val info = bluetooth
                    Text(
                        when {
                            !bluetoothAllowed -> "Кодек не виден без разрешения"
                            info?.codec != null -> "Сейчас: ${info.codec}"
                            else -> "Android не сообщил кодек"
                        },
                        Modifier.padding(top = 10.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (!bluetoothAllowed) {
                        OutlinedButton(onClick = { askBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT) }) {
                            Text("Показать кодек")
                        }
                    }
                }
                Text(
                    "Кодек Bluetooth выбирает Android: с версии 14 приложениям это запрещено. Для лучшего " +
                        "звука включи «Параметры разработчика» (Настройки → Сведения о телефоне → Сведения о ПО → " +
                        "7 раз нажать «Номер сборки») и там выбери: аудиокодек LDAC, частота 96 кГц, " +
                        "разрядность 24 бита, режим LDAC «оптимизировано для качества». Наушники Galaxy Buds " +
                        "сами выбирают кодек Samsung.",
                    Modifier.padding(top = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("Диагностика", report))
                        }) { Text("Скопировать") }
                        OutlinedButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                            context.startActivity(Intent.createChooser(send, "Отчёт Lucen"))
                        }) { Text("Отправить") }
                    }
                    Text(report, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
