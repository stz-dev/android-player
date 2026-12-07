package dev.stz.player.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.stz.player.OutputMode
import dev.stz.player.playback.SystemBitPerfect

private fun title(mode: OutputMode) = when (mode) {
    OutputMode.STANDARD -> "Обычный"
    OutputMode.SYSTEM_BIT_PERFECT -> "Системный bit-perfect"
    OutputMode.USB_DRIVER -> "USB-драйвер (эксперимент)"
}

private fun description(mode: OutputMode) = when (mode) {
    OutputMode.STANDARD -> "Звук идёт через микшер Android"
    OutputMode.SYSTEM_BIT_PERFECT -> "Android 14+, только 16 бит. Зависит от прошивки телефона"
    OutputMode.USB_DRIVER -> "Напрямую на ЦАП в обход Android, до 24/32 бит"
}

@Composable
fun OutputScreen(model: PlayerViewModel, padding: PaddingValues) {
    val context = LocalContext.current
    val mode by model.app.settings.outputModeFlow.collectAsState()
    val devices by model.app.usb.devices.collectAsState()
    val log by model.app.usb.diagnosticLog.collectAsState()
    var pending by remember { mutableStateOf<OutputMode?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val systemInfo = remember(mode, devices, refresh) { SystemBitPerfect(context).describeSupport() }
    val status = outputLabel(model)

    val report = buildString {
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        appendLine("Режим: ${title(mode)}")
        appendLine("Статус: $status")
        appendLine("--- Система")
        appendLine(systemInfo)
        appendLine("--- USB-драйвер")
        devices.forEach { appendLine("${it.displayName}, доступ: ${if (it.hasPermission) "есть" else "нет"}") }
        log.take(40).forEach { appendLine(it) }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item { ScreenTitle("Вывод звука") }
        OutputMode.entries.forEach { option ->
            item {
                Card(
                    onClick = {
                        if (option == OutputMode.STANDARD) model.app.settings.outputMode = option
                        else if (option != mode) pending = option
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                ) {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = { RadioButton(selected = mode == option, onClick = null) },
                        headlineContent = { Text(title(option)) },
                        supportingContent = { Text(description(option)) },
                    )
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
                Text(status, color = MaterialTheme.colorScheme.primary)
                devices.filterNot { it.hasPermission }.forEach { device ->
                    Button(onClick = { model.app.usb.requestPermission(device.device) }) {
                        Text("Разрешить доступ: ${device.displayName}")
                    }
                }
                if (mode == OutputMode.USB_DRIVER) {
                    OutlinedButton(onClick = { model.app.usb.retryActivation() }) { Text("Подключить ЦАП заново") }
                }
                OutlinedButton(onClick = {
                    refresh++
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Диагностика", report))
                }) { Text("Скопировать диагностику") }
                Text(report, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    pending?.let { option ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Сначала вынь наушники из ушей") },
            text = {
                Text(
                    "В прямом режиме системное ограничение громкости может не действовать. " +
                        "Включи музыку, убавь громкость и только потом надевай."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    model.app.settings.outputMode = option
                    pending = null
                }) { Text("Включить") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Отмена") } },
        )
    }
}
