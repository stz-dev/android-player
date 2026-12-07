package dev.stz.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.stz.player.library.Track
import dev.stz.player.playback.Sleep
import dev.stz.player.playback.SleepTimer
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private enum class Panel { NONE, QUEUE, LYRICS }

@Composable
fun NowPlayingScreen(model: PlayerViewModel, state: PlayerUiState, onClose: () -> Unit) {
    val track = state.current
    val user by model.app.userData.flow.collectAsState()
    val overlay = LocalOverlay.current
    var panel by rememberSaveable { mutableStateOf(Panel.NONE) }
    var pull by remember { mutableFloatStateOf(0f) }

    BackHandler { if (panel != Panel.NONE) panel = Panel.NONE else onClose() }

    Surface(
        Modifier
            .fillMaxSize()
            .offset { IntOffset(0, pull.roundToInt()) }
            // Pull down to close.
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (pull > 180.dp.toPx()) onClose()
                        pull = 0f
                    },
                    onDragCancel = { pull = 0f },
                ) { _, delta -> pull = (pull + delta).coerceAtLeast(0f) }
            },
        color = MaterialTheme.colorScheme.background,
    ) {
        Box {
            Backdrop(track, 0.62f)
            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClose) { Icon(Icons.Rounded.KeyboardArrowDown, "Свернуть") }
                    Text(
                        when (panel) {
                            Panel.QUEUE -> "Очередь"
                            Panel.LYRICS -> "Текст песни"
                            Panel.NONE -> "Сейчас играет"
                        },
                        Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleLarge,
                    )
                    IconButton({ track?.let { overlay.show { TrackMenu(model, it) } } }) {
                        Icon(Icons.Rounded.MoreVert, "Действия")
                    }
                }

                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when (panel) {
                        Panel.NONE -> SwipeableArtwork(model, track, state.isPlaying)
                        Panel.QUEUE -> QueuePanel(model, state)
                        Panel.LYRICS -> LyricsPanel(model, track)
                    }
                }

                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            track?.title ?: "Ничего не выбрано",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(track?.artist.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                    if (track != null) {
                        val favorite = track.id in user.favorites
                        IconButton({ model.app.userData.toggleFavorite(track.id) }) {
                            Icon(
                                if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                "Избранное",
                                tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                val duration = state.durationMs.coerceAtLeast(1)
                var preview by remember { mutableStateOf<Float?>(null) }
                BigSlider(
                    state.positionMs.toFloat() / duration,
                    onChange = { preview = it },
                    onDone = {
                        model.seekTo((it * duration).toLong())
                        preview = null
                    },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatTime(preview?.let { (it * duration).toLong() } ?: state.positionMs))
                    Text(formatTime(state.durationMs))
                }

                // The queue and the lyrics need the room that these take.
                if (panel == Panel.NONE) {
                    Column(
                        Modifier.padding(top = 6.dp).glassPane(22).padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (state.format.isNotEmpty()) Text(state.format, style = MaterialTheme.typography.labelLarge)
                        Text(outputLabel(model), style = MaterialTheme.typography.labelSmall)
                    }
                }

                Spacer(Modifier.height(14.dp))
                Controls(model, state)

                if (panel == Panel.NONE) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeDown, null)
                        BigSlider(
                            state.volume,
                            Modifier.weight(1f).padding(horizontal = 12.dp),
                            height = 12.dp,
                            onChange = model::setVolume,
                            onDone = model::setVolume,
                        )
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Громкость")
                    }
                }

                val sleep by SleepTimer.flow.collectAsState()
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Toggle(Icons.Rounded.Lyrics, "Текст", panel == Panel.LYRICS) {
                        panel = if (panel == Panel.LYRICS) Panel.NONE else Panel.LYRICS
                    }
                    Toggle(Icons.Rounded.Shuffle, "Перемешать", state.shuffle, model::toggleShuffle)
                    Toggle(
                        if (state.repeatMode == 1) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        "Повтор",
                        state.repeatMode != 0,
                        model::cycleRepeat,
                    )
                    Toggle(Icons.Rounded.Bedtime, "Таймер сна", sleep != null) {
                        overlay.show { SleepMenu() }
                    }
                    Toggle(Icons.AutoMirrored.Rounded.QueueMusic, "Очередь", panel == Panel.QUEUE) {
                        panel = if (panel == Panel.QUEUE) Panel.NONE else Panel.QUEUE
                    }
                }
            }
        }
    }
}

/** The cover of the current track, heavily blurred and dimmed. */
@Composable
fun Backdrop(track: Track?, dim: Float) {
    Artwork(track, Modifier.fillMaxSize().blur(90.dp), 0.dp)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = dim)))
}

/** Swipe left for the next track, right for the previous one. */
@Composable
private fun SwipeableArtwork(model: PlayerViewModel, track: Track?, playing: Boolean) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val scale by animateFloatAsState(if (playing) 1f else 0.9f, spring(dampingRatio = 0.6f), label = "cover")
    Box(
        Modifier
            .padding(vertical = 8.dp)
            .offset { IntOffset(offset.value.roundToInt(), 0) }
            .scale(scale)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val threshold = size.width * 0.25f
                        if (offset.value < -threshold) model.next()
                        else if (offset.value > threshold) model.previousTrack()
                        scope.launch { offset.animateTo(0f, spring()) }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(0f) } },
                ) { _, delta -> scope.launch { offset.snapTo(offset.value + delta) } }
            },
    ) {
        AnimatedContent(track, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "track") {
            Artwork(it, Modifier.aspectRatio(1f), 48.dp)
        }
    }
}

@Composable
private fun Controls(model: PlayerViewModel, state: PlayerUiState) {
    val corner by animateDpAsState(if (state.isPlaying) 32.dp else 48.dp, label = "play shape")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(model::previous, Modifier.weight(1f).height(88.dp), shape = RoundedCornerShape(36.dp)) {
            Icon(Icons.Rounded.SkipPrevious, "Назад", Modifier.size(36.dp))
        }
        FilledIconButton(model::togglePlay, Modifier.weight(1.6f).height(96.dp), shape = RoundedCornerShape(corner)) {
            Icon(
                if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                "Играть или пауза",
                Modifier.size(48.dp),
            )
        }
        FilledTonalIconButton(model::next, Modifier.weight(1f).height(88.dp), shape = RoundedCornerShape(36.dp)) {
            Icon(Icons.Rounded.SkipNext, "Вперёд", Modifier.size(36.dp))
        }
    }
}

@Composable
private fun Toggle(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    if (on) {
        FilledIconButton(onClick, Modifier.size(56.dp)) { Icon(icon, label) }
    } else {
        FilledTonalIconButton(onClick, Modifier.size(56.dp)) { Icon(icon, label) }
    }
}

@Composable
private fun QueuePanel(model: PlayerViewModel, state: PlayerUiState) {
    val queue by model.queue.collectAsState()
    val list = rememberLazyListState(initialFirstVisibleItemIndex = state.queueIndex.coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxSize().glassPane(28), state = list) {
        items(queue.size) { index ->
            val track = queue[index]
            ListItem(
                modifier = Modifier.clickable { model.jumpTo(index) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = {
                    Text(
                        track.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (index == state.queueIndex) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                    )
                },
                supportingContent = { Text(track.artist, maxLines = 1) },
                trailingContent = {
                    Row {
                        IconButton({ model.moveInQueue(index, index - 1) }, Modifier.size(36.dp), enabled = index > 0) {
                            Icon(Icons.Rounded.KeyboardArrowUp, "Выше")
                        }
                        IconButton(
                            { model.moveInQueue(index, index + 1) },
                            Modifier.size(36.dp),
                            enabled = index < queue.lastIndex,
                        ) { Icon(Icons.Rounded.KeyboardArrowDown, "Ниже") }
                        IconButton({ model.removeFromQueue(index) }, Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.Close, "Убрать")
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun LyricsPanel(model: PlayerViewModel, track: Track?) {
    val lyrics by produceState<String?>(null, track?.id) {
        value = null
        value = track?.let { model.tags(it).lyrics ?: "В этом файле нет текста песни" }
    }
    Text(
        lyrics ?: "Загрузка…",
        Modifier.fillMaxSize().glassPane(28).verticalScroll(rememberScrollState()).padding(20.dp),
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun SleepMenu() {
    val overlay = LocalOverlay.current
    val sleep by SleepTimer.flow.collectAsState()
    SectionTitle(
        when (val s = sleep) {
            null -> "Таймер сна"
            Sleep.EndOfTrack -> "Остановлюсь после этого трека"
            is Sleep.At -> {
                val left = s.deadlineMs - android.os.SystemClock.elapsedRealtime()
                "Остановлюсь через ${(left / 60_000) + 1} мин"
            }
        }
    )
    listOf(15, 30, 45, 60).forEach { minutes ->
        MenuRow(Icons.Rounded.Bedtime, "Через $minutes минут") {
            SleepTimer.inMinutes(minutes)
            overlay.close()
        }
    }
    MenuRow(Icons.Rounded.Bedtime, "После этого трека") {
        SleepTimer.flow.value = Sleep.EndOfTrack
        overlay.close()
    }
    if (sleep != null) {
        MenuRow(Icons.Rounded.Close, "Выключить таймер") {
            SleepTimer.flow.value = null
            overlay.close()
        }
    }
}
