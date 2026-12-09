package dev.stz.player.ui

import kotlinx.coroutines.delay
import dev.stz.player.playback.SleepTimer
import androidx.compose.material3.LocalContentColor
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import dev.stz.player.ArtShape
import dev.stz.player.Size as Step
import androidx.compose.animation.SizeTransform
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.activity.compose.BackHandler
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.stz.player.library.Track
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private enum class Panel { NONE, QUEUE, LYRICS }

// The blocks that make room for the words move at the same pace as the words appear.
private val grow = fadeIn(tween(220, delayMillis = 80)) + expandVertically(tween(300))
private val shrink = fadeOut(tween(160)) + shrinkVertically(tween(300))

@Composable
fun NowPlayingScreen(
    model: PlayerViewModel,
    state: PlayerUiState,
    /** Tells whether the screen below shows through because the player is pulled down. */
    onPulled: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val track = state.current
    val user by model.app.userData.flow.collectAsState()
    val overlay = LocalOverlay.current
    val prefs = LocalPrefs.current
    var panel by rememberSaveable { mutableStateOf(Panel.NONE) }
    val pull = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val pulled by remember { derivedStateOf { pull.value > 0f } }
    LaunchedEffect(pulled) { onPulled(pulled) }

    BackHandler { if (panel != Panel.NONE) panel = Panel.NONE else onClose() }

    // The covers on both sides are read ahead, so a new song does not start with a blank square.
    val queue by model.queue.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(state.queueIndex, queue) {
        listOf(state.queueIndex + 1, state.queueIndex - 1)
            .mapNotNull { queue.getOrNull(it) }
            .forEach { loadArtwork(context, it, ART_LARGE) }
    }
    // The format is unknown for a moment between songs; keeping the last one stops the layout jumping.
    val format = remember { arrayOf("") }
    if (state.format.isNotEmpty()) format[0] = state.format

    Surface(
        Modifier
            .fillMaxSize()
            .offset { IntOffset(0, pull.value.roundToInt()) }
            // Pull down to close; a short pull springs back.
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        // When closing, the exit animation continues from where the finger left.
                        if (pull.value > 150.dp.toPx()) onClose()
                        else scope.launch { pull.animateTo(0f, spring()) }
                    },
                    onDragCancel = { scope.launch { pull.animateTo(0f, spring()) } },
                ) { _, delta -> scope.launch { pull.snapTo((pull.value + delta).coerceAtLeast(0f)) } }
            },
        color = MaterialTheme.colorScheme.background,
    ) {
        Box {
            Backdrop(track, player = true)
            Column(
                Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClose) { Icon(Icons.Rounded.KeyboardArrowDown, "Свернуть") }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            when (panel) {
                                Panel.QUEUE -> "Очередь"
                                Panel.LYRICS -> "Текст песни"
                                Panel.NONE -> "Сейчас играет"
                            },
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.titleLarge,
                        )
                        SleepNote()
                    }
                    val sleep by SleepTimer.plan.collectAsState()
                    IconButton({ overlay.show { SleepMenu(overlay::close) } }) {
                        Icon(
                            Icons.Rounded.Bedtime,
                            "Таймер сна",
                            tint = if (sleep != null) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        )
                    }
                    IconButton({ track?.let { overlay.show { TrackMenu(model, it) } } }) {
                        Icon(Icons.Rounded.MoreVert, "Действия")
                    }
                }

                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    AnimatedContent(
                        panel,
                        Modifier.fillMaxSize(),
                        transitionSpec = {
                            // The dimming behind the words must only fade: scaled, its edges show.
                            val enter = if (initialState == Panel.LYRICS || targetState == Panel.LYRICS) {
                                fadeIn(tween(320, delayMillis = 60))
                            } else {
                                fadeIn(tween(300, delayMillis = 60)) + scaleIn(tween(350), initialScale = 0.94f)
                            }
                            // No clipping, or the shadow of the cover gets cut off.
                            (enter togetherWith fadeOut(tween(220))) using SizeTransform(clip = false)
                        },
                        contentAlignment = Alignment.Center,
                        label = "panel",
                    ) { shown ->
                        // Every panel fills the same space, so nothing slides while they change.
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            when (shown) {
                                Panel.NONE -> SwipeableArtwork(model, track, state.isPlaying)
                                Panel.QUEUE -> QueuePanel(model, state)
                                Panel.LYRICS -> LyricsPanel(model, track)
                            }
                        }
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

                SongLine(model, state.isPlaying)

                // The queue and the lyrics need the room that these take.
                AnimatedVisibility(panel == Panel.NONE && prefs.showFormat, enter = grow, exit = shrink) {
                    Column(
                        Modifier.padding(top = 6.dp).glassPane(22).padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (format[0].isNotEmpty()) Text(format[0], style = MaterialTheme.typography.labelLarge)
                        Text(outputLabel(model), style = MaterialTheme.typography.labelSmall)
                    }
                }

                Spacer(Modifier.height(14.dp))
                Controls(model, state)

                AnimatedVisibility(panel == Panel.NONE && prefs.showVolume, enter = grow, exit = shrink) { VolumeRow(model) }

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
                    Toggle(Icons.AutoMirrored.Rounded.QueueMusic, "Очередь", panel == Panel.QUEUE) {
                        panel = if (panel == Panel.QUEUE) Panel.NONE else Panel.QUEUE
                    }
                }
            }
        }
    }
}

/** Position updates stay inside this composable. */
@Composable
private fun SongLine(model: PlayerViewModel, playing: Boolean) {
    val progress by model.progress.collectAsState()
    val duration = progress.durationMs.coerceAtLeast(1)
    var preview by remember { mutableStateOf<Float?>(null) }
    val view = LocalView.current
    WavySeekBar(
        smoothPosition(model, playing),
        playing,
        onChange = { preview = it },
        onDone = {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            model.seekTo((it * duration).toLong())
            preview = null
        },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime(preview?.let { (it * duration).toLong() } ?: progress.positionMs))
        Text(formatTime(progress.durationMs))
    }
}

/**
 * The position is asked for four times a second. Between two answers it is carried on by the
 * frame clock, so the thumb glides instead of stepping. Read only while drawing.
 */
@Composable
private fun smoothPosition(model: PlayerViewModel, playing: Boolean): () -> Float {
    val progress = model.progress.collectAsState()
    val shown = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        fun fraction(positionMs: Long) = positionMs.toFloat() / progress.value.durationMs.coerceAtLeast(1)
        if (!playing) {
            snapshotFlow { progress.value }.collect { shown.floatValue = fraction(it.positionMs) }
        }
        var anchor = -1L
        var anchoredAt = 0L
        while (true) {
            withFrameNanos { now ->
                val position = progress.value.positionMs
                if (position != anchor) {
                    anchor = position
                    anchoredAt = now
                }
                shown.floatValue = fraction(position + ((now - anchoredAt) / 1_000_000).coerceIn(0, 400))
            }
        }
    }
    return remember { { shown.floatValue } }
}

@Composable
private fun VolumeRow(model: PlayerViewModel) {
    val progress by model.progress.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Rounded.VolumeDown, null)
        BigSlider(
            progress.volume,
            Modifier.weight(1f).padding(horizontal = 12.dp),
            height = 12.dp,
            onChange = model::setVolume,
            onDone = model::setVolume,
        )
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Громкость")
    }
}

/** The cover blurred once on a tiny copy and stretched: no per-frame blur of a whole screen. */
@Composable
fun rememberSoftCover(track: Track?): ImageBitmap? {
    val context = LocalContext.current
    val soft by produceState<ImageBitmap?>(null, track?.id) {
        value = track?.let { loadArtwork(context, it) }
            ?.let { withContext(Dispatchers.Default) { soften(it).asImageBitmap() } }
    }
    return soft
}

/** The cover of the current track, softened and dimmed. */
@Composable
fun Backdrop(track: Track?, player: Boolean) {
    val soft = rememberSoftCover(track)
    Crossfade(soft, Modifier.fillMaxSize(), tween(600), label = "backdrop") { image ->
        if (image != null) {
            Image(
                image,
                null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
            )
        }
    }
    val background = MaterialTheme.colorScheme.background
    val strength = LocalPrefs.current.backdrop
    val (baseTop, baseBottom) = backdropDim(background.luminance() < 0.5f, player)
    val top = adjustDim(baseTop, strength)
    val bottom = adjustDim(baseBottom, strength)
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(background.copy(alpha = top), background.copy(alpha = bottom)))
        ),
    )
}

/**
 * 50 is the designed look. Below it the cover fades away completely; above it the dimming
 * eases only a little, so that text stays readable.
 */
private fun adjustDim(dim: Float, strength: Int): Float =
    if (strength <= 50) dim + (1 - dim) * (50 - strength) / 50f
    else dim * (1 - 0.3f * (strength - 50) / 50f)

/** An angle that grows while [running] and stays where it is otherwise. */
@Composable
private fun rememberSpin(running: Boolean, degreesPerSecond: Float): () -> Float {
    val angle = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                angle.floatValue = (angle.floatValue + (now - last) / 1e9f * degreesPerSecond) % 360f
                last = now
            }
        }
    }
    return remember { { angle.floatValue } }
}

/** A black record with the cover as its label; it turns while the music plays. */
@Composable
private fun Record(track: Track?, playing: Boolean) {
    val angle = rememberSpin(playing, degreesPerSecond = 40f)
    Box(
        Modifier
            .aspectRatio(1f)
            .softShadow(1000.dp, blur = 28.dp, offsetY = 9.dp, alpha = 0.34f)
            // The angle is read only by the layer, so turning never recomposes anything.
            .graphicsLayer { rotationZ = angle() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(ComposeColor(0xFF111111))
            for (ring in 0..5) {
                drawCircle(
                    ComposeColor.White.copy(alpha = 0.07f),
                    radius = size.minDimension / 2 * (0.68f + ring * 0.055f),
                    style = Stroke(1.dp.toPx()),
                )
            }
        }
        Artwork(track, Modifier.fillMaxSize(0.62f), 1000.dp, ART_LARGE)
        Canvas(Modifier.size(14.dp)) { drawCircle(ComposeColor(0xFF111111)) }
    }
}

private fun soften(source: Bitmap): Bitmap {
    val readable = if (source.config == Bitmap.Config.HARDWARE) {
        source.copy(Bitmap.Config.ARGB_8888, false) ?: return source
    } else {
        source
    }
    val side = 32
    val small = Bitmap.createScaledBitmap(readable, side, side, true)
    var pixels = IntArray(side * side).also { small.getPixels(it, 0, side, 0, 0, side, side) }
    repeat(3) {
        pixels = IntArray(side * side) { index ->
            var r = 0
            var g = 0
            var b = 0
            var count = 0
            for (dy in -2..2) for (dx in -2..2) {
                val x = (index % side + dx).coerceIn(0, side - 1)
                val y = (index / side + dy).coerceIn(0, side - 1)
                val color = pixels[y * side + x]
                r += Color.red(color)
                g += Color.green(color)
                b += Color.blue(color)
                count++
            }
            Color.rgb(r / count, g / count, b / count)
        }
    }
    return Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888)
}

/** Swipe left for the next track, right for the previous one. */
@Composable
private fun SwipeableArtwork(model: PlayerViewModel, track: Track?, playing: Boolean) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val scale by animateFloatAsState(if (playing) 1f else 0.9f, spring(dampingRatio = 0.6f), label = "cover")
    // Kept outside the track animation, so a new song goes on from the same angle.
    val spin = rememberSpin(playing && LocalPrefs.current.artShape.isCurved, degreesPerSecond = 12f)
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
        AnimatedContent(
            track,
            transitionSpec = {
                ((fadeIn(tween(350)) + scaleIn(tween(350), initialScale = 0.9f)) togetherWith
                    fadeOut(tween(200))) using SizeTransform(clip = false)
            },
            label = "track",
        ) {
            val prefs = LocalPrefs.current
            val rounded = 48.dp * (prefs.corners / 100f)
            if (prefs.artShape == ArtShape.VINYL) {
                Record(it, playing)
            } else {
                val outline = coverShape(prefs.artShape, rounded)
                val plain = prefs.artShape == ArtShape.ROUNDED || prefs.artShape == ArtShape.SQUARE
                Artwork(
                    it,
                    Modifier.aspectRatio(1f),
                    if (prefs.artShape == ArtShape.SQUARE) 4.dp else rounded,
                    ART_LARGE,
                    lift = 28.dp,
                    outlineShape = if (plain) null else outline,
                    spin = spin,
                )
            }
        }
    }
}

@Composable
private fun Controls(model: PlayerViewModel, state: PlayerUiState) {
    val corner by animateDpAsState(if (state.isPlaying) 32.dp else 48.dp, label = "play shape")
    val tap = rememberTap()
    val scale = when (LocalPrefs.current.buttonSize) {
        Step.SMALL -> 0.78f
        Step.NORMAL -> 1f
        Step.LARGE -> 1.14f
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(tap(model::previous), Modifier.weight(1f).height(88.dp * scale).lifted(36.dp), shape = RoundedCornerShape(36.dp)) {
            Icon(Icons.Rounded.SkipPrevious, "Назад", Modifier.size(36.dp * scale))
        }
        FilledIconButton(
            tap(model::togglePlay),
            Modifier.weight(1.6f).height(96.dp * scale).lifted(corner),
            shape = RoundedCornerShape(corner),
        ) {
            Icon(
                if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                "Играть или пауза",
                Modifier.size(48.dp * scale),
            )
        }
        FilledTonalIconButton(tap(model::next), Modifier.weight(1f).height(88.dp * scale).lifted(36.dp), shape = RoundedCornerShape(36.dp)) {
            Icon(Icons.Rounded.SkipNext, "Вперёд", Modifier.size(36.dp * scale))
        }
    }
}

@Composable
private fun Toggle(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val click = rememberTap()(onClick)
    if (on) {
        FilledIconButton(click, Modifier.size(56.dp).lifted(28.dp)) { Icon(icon, label) }
    } else {
        FilledTonalIconButton(click, Modifier.size(56.dp).lifted(28.dp)) { Icon(icon, label) }
    }
}

/** Wraps a button action with a light tap felt in the hand. */
@Composable
private fun rememberTap(): (() -> Unit) -> () -> Unit {
    val view = LocalView.current
    return remember(view) {
        val wrap: (() -> Unit) -> () -> Unit = { action ->
            {
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                action()
            }
        }
        wrap
    }
}

/** "Pause in 12 min" under the title while the sleep timer runs. */
@Composable
private fun SleepNote() {
    val plan by SleepTimer.plan.collectAsState()
    val minutes by produceState(SleepTimer.minutesLeft(plan), plan) {
        while (true) {
            value = SleepTimer.minutesLeft(plan)
            delay(5_000)
        }
    }
    AnimatedVisibility(plan != null) {
        Text(
            when {
                plan == SleepTimer.Plan.EndOfSong -> "пауза в конце песни"
                else -> "пауза через ${minutes ?: 0} мин"
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ColumnScope.SleepMenu(close: () -> Unit) {
    val plan by SleepTimer.plan.collectAsState()
    SectionTitle("Таймер сна")
    listOf(15, 30, 45, 60, 90).forEach { minutes ->
        MenuRow(Icons.Rounded.Bedtime, "Через $minutes мин") {
            SleepTimer.inMinutes(minutes)
            close()
        }
    }
    MenuRow(Icons.Rounded.Bedtime, "В конце песни") {
        SleepTimer.atEndOfSong()
        close()
    }
    if (plan != null) {
        MenuRow(Icons.Rounded.Close, "Выключить таймер") {
            SleepTimer.cancel()
            close()
        }
    }
}

@Composable
private fun QueuePanel(model: PlayerViewModel, state: PlayerUiState) {
    val queue by model.queue.collectAsState()
    val list = rememberLazyListState(initialFirstVisibleItemIndex = state.queueIndex.coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxSize(), state = list) {
        items(queue.size) { index ->
            val track = queue[index]
            ListItem(
                modifier = Modifier.segment(index, queue.size) { model.jumpTo(index) },
                colors = ListItemDefaults.colors(containerColor = ComposeColor.Transparent),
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
