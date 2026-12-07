package dev.stz.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.stz.player.OutputMode
import dev.stz.player.playback.OutputStatus
import org.ostrichbat2k.usbdac.UsbAudioManager

/** One honest line about the output path of the current track. */
@Composable
fun outputLabel(model: PlayerViewModel): String {
    val mode by model.app.settings.outputModeFlow.collectAsState()
    val status by OutputStatus.flow.collectAsState()
    val route by model.app.usb.playbackRoute.collectAsState()
    val bits = status.sourceBits
    return when (mode) {
        OutputMode.STANDARD -> "Обычный вывод Android"
        OutputMode.SYSTEM_BIT_PERFECT -> when {
            status.systemBitPerfect && bits != null && bits > 16 -> "Файл $bits бит урезан до 16: не bit-perfect"
            else -> status.systemMessage.ifEmpty { "Системный bit-perfect: ждёт воспроизведения" }
        }
        OutputMode.USB_DRIVER -> when (val r = route) {
            is UsbAudioManager.PlaybackRoute.Direct ->
                "USB-драйвер: напрямую, ${r.sampleRateHz / 1000.0} кГц, ${r.bitDepth ?: "?"} бит"
            is UsbAudioManager.PlaybackRoute.Fallback -> "USB-драйвер не активен: обычный вывод"
            UsbAudioManager.PlaybackRoute.Switching -> "USB-драйвер: переключение"
        }
    }
}

@Composable
fun NowPlayingScreen(model: PlayerViewModel, state: PlayerUiState, onClose: () -> Unit) {
    val track = state.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box {
            // Frosted backdrop: the cover, heavily blurred and dimmed.
            Artwork(track, Modifier.fillMaxSize().blur(90.dp), 0.dp)
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.7f)))

            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().height(64.dp)) {
                    IconButton(onClose, Modifier.align(Alignment.CenterStart)) {
                        Icon(Icons.Rounded.KeyboardArrowDown, "Свернуть")
                    }
                    Text("Сейчас играет", Modifier.align(Alignment.Center), style = MaterialTheme.typography.titleLarge)
                }
                Box(Modifier.weight(1f).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Artwork(track, Modifier.aspectRatio(1f), 48.dp)
                }
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        track?.title ?: "Ничего не выбрано",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(track?.artist.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                }

                var drag by remember { mutableStateOf<Float?>(null) }
                val duration = state.durationMs.coerceAtLeast(1)
                Slider(
                    value = drag ?: (state.positionMs.toFloat() / duration).coerceIn(0f, 1f),
                    onValueChange = { drag = it },
                    onValueChangeFinished = {
                        drag?.let { model.seekTo((it * duration).toLong()) }
                        drag = null
                    },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatTime(state.positionMs))
                    Text(formatTime(state.durationMs))
                }

                Surface(
                    Modifier.padding(top = 8.dp).clip(RoundedCornerShape(24.dp)),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (state.format.isNotEmpty()) Text(state.format, style = MaterialTheme.typography.labelLarge)
                        Text(outputLabel(model), style = MaterialTheme.typography.labelSmall)
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SkipButton(Icons.Rounded.SkipPrevious, "Назад", Modifier.weight(1f), model::previous)
                    FilledIconButton(
                        model::togglePlay,
                        Modifier.weight(1.5f).height(84.dp),
                        shape = RoundedCornerShape(42.dp),
                    ) {
                        Icon(
                            if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            "Играть или пауза",
                            Modifier.size(40.dp),
                        )
                    }
                    SkipButton(Icons.Rounded.SkipNext, "Вперёд", Modifier.weight(1f), model::next)
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.VolumeUp, "Громкость")
                    Slider(state.volume, model::setVolume, Modifier.weight(1f).padding(start = 12.dp))
                }

                Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Toggle(Icons.Rounded.Shuffle, "Перемешать", state.shuffle, 56.dp, model::toggleShuffle)
                    Toggle(
                        if (state.repeatMode == 1) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        "Повтор",
                        state.repeatMode != 0,
                        56.dp,
                        model::cycleRepeat,
                    )
                }
            }
        }
    }
}

@Composable
private fun SkipButton(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalIconButton(onClick, modifier.height(84.dp), shape = RoundedCornerShape(36.dp)) {
        Icon(icon, label, Modifier.size(32.dp))
    }
}

@Composable
private fun Toggle(icon: ImageVector, label: String, on: Boolean, size: Dp, onClick: () -> Unit) {
    if (on) {
        FilledIconButton(onClick, Modifier.size(size)) { Icon(icon, label) }
    } else {
        FilledTonalIconButton(onClick, Modifier.size(size)) { Icon(icon, label) }
    }
}
