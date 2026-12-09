package dev.stz.player.ui

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
private val dateFormat = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.forLanguageTag("ru"))

/** Seconds of no touch before the screen dims. */
private const val DIM_AFTER_MS = 10_000L

/**
 * The clock screen: the screen stays on, the system bars hide, and only the time, the cover and
 * the song are left. After ten seconds it dims to black like an always-on display, lowers the
 * brightness and drifts slowly so that nothing burns in. A touch wakes it; back leaves it.
 */
@Composable
fun AodScreen(model: PlayerViewModel, state: PlayerUiState, onExit: () -> Unit) {
    val activity = LocalActivity.current
    val view = LocalView.current
    var dim by remember { mutableStateOf(false) }
    var touches by remember { mutableIntStateOf(0) }
    LaunchedEffect(touches) {
        dim = false
        delay(DIM_AFTER_MS)
        dim = true
    }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            view.keepScreenOn = false
            bars?.show(WindowInsetsCompat.Type.systemBars())
            if (window != null) {
                window.attributes = window.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
            }
        }
    }
    LaunchedEffect(dim) {
        val window = activity?.window ?: return@LaunchedEffect
        window.attributes = window.attributes.apply {
            screenBrightness = if (dim) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }
    BackHandler(onBack = onExit)

    // Drifts a little every 40 seconds while dimmed, so no pixel stays lit in one place.
    var driftX by remember { mutableIntStateOf(0) }
    var driftY by remember { mutableIntStateOf(0) }
    LaunchedEffect(dim) {
        if (!dim) {
            driftX = 0
            driftY = 0
            return@LaunchedEffect
        }
        while (true) {
            delay(40_000)
            driftX = Random.nextInt(-24, 25)
            driftY = Random.nextInt(-40, 41)
        }
    }
    val x by animateFloatAsState(driftX.toFloat(), tween(4_000), label = "driftX")
    val y by animateFloatAsState(driftY.toFloat(), tween(4_000), label = "driftY")
    val dark by animateFloatAsState(if (dim) 1f else 0f, tween(1_200), label = "dim")

    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(1_000L - System.currentTimeMillis() % 1_000L)
        }
    }
    val progress = model.progress.collectAsState()
    val track = state.current
    val colors = MaterialTheme.colorScheme
    val text = lerp(colors.onSurface, Color(0xFFB0B0B0), dark)

    Box(
        Modifier
            .fillMaxSize()
            .background(lerp(colors.background, Color.Black, dark))
            // Drags stay here, so they do not pull the player down behind.
            .pointerInput(Unit) { detectDragGestures { change, _ -> change.consume() } }
            .clickable(remember { MutableInteractionSource() }, null) { touches++ },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .offset(x.dp, y.dp)
                .graphicsLayer { alpha = 1f - 0.3f * dark },
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(now.format(clockFormat), color = text, fontSize = 96.sp, fontWeight = FontWeight.Light)
            Text(now.format(dateFormat), color = text, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(40.dp))
            Artwork(track, Modifier.size(168.dp), 28.dp, ART_LARGE)
            Spacer(Modifier.height(20.dp))
            Text(
                track?.title.orEmpty(),
                Modifier.padding(horizontal = 32.dp),
                color = text,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                track?.artist.orEmpty(),
                color = text.copy(alpha = 0.75f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
            )
            Spacer(Modifier.height(16.dp))
            LinearProgressIndicator(
                progress = { progress.value.positionMs.toFloat() / progress.value.durationMs.coerceAtLeast(1) },
                modifier = Modifier.width(220.dp),
                color = lerp(colors.primary, Color(0xFF8A8A8A), dark),
                trackColor = text.copy(alpha = 0.2f),
            )
            AnimatedVisibility(!dim, enter = fadeIn(), exit = fadeOut()) {
                Row(
                    Modifier.padding(top = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(model::previous) { Icon(Icons.Rounded.SkipPrevious, "Назад", Modifier.size(32.dp)) }
                    FilledIconButton(model::togglePlay, Modifier.size(64.dp)) {
                        Icon(
                            if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            "Играть или пауза",
                            Modifier.size(36.dp),
                        )
                    }
                    IconButton(model::next) { Icon(Icons.Rounded.SkipNext, "Вперёд", Modifier.size(32.dp)) }
                }
            }
        }
        AnimatedVisibility(!dim, Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(12.dp), enter = fadeIn(), exit = fadeOut()) {
            IconButton(onExit) { Icon(Icons.Rounded.Close, "Выйти из экрана с часами") }
        }
    }
}
