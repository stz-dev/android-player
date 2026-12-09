package dev.stz.player.ui

import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.Icons
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.Crossfade
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.stz.player.Size
import dev.stz.player.library.LyricLine
import dev.stz.player.library.Lyrics
import dev.stz.player.library.Track
import dev.stz.player.library.activeLine
import kotlinx.coroutines.delay

private data class Shown(val lyrics: Lyrics?, val note: String = "")

@Composable
fun LyricsPanel(model: PlayerViewModel, track: Track?) {
    val prefs by model.app.settings.flow.collectAsState()
    val version by model.lyricsVersion.collectAsState()
    val overlay = LocalOverlay.current
    val shown by produceState<Shown?>(null, track?.id, prefs.onlineLyrics, version) {
        value = null
        value = track?.let {
            val (lyrics, note) = model.lyrics(it)
            Shown(lyrics, note)
        }
    }
    val size = when (prefs.lyricsSize) {
        Size.SMALL -> 20.sp
        Size.NORMAL -> 26.sp
        Size.LARGE -> 32.sp
    }
    val align = if (prefs.lyricsCentered) TextAlign.Center else TextAlign.Start
    // "Searching" appears only when it really takes a while, not as a flash on every opening.
    val slow by produceState(false, track?.id) {
        value = false
        delay(500)
        value = true
    }
    // Darker over a light screen, so that white words stay readable.
    val dim = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) 0.5f else 0.64f
    Box(
        Modifier
            .fillMaxSize()
            .bleed(24.dp)
            // Both the dimming and the words fade out at the top and the bottom.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.16f to Color.Black,
                        0.84f to Color.Black,
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
                // The sides fade too, within the part that reaches past the margins: unseen
                // at the screen's edges, a soft edge next to the controls when lying sideways.
                val edge = (24.dp.toPx() / this.size.width).coerceIn(0f, 0.2f)
                drawRect(
                    Brush.horizontalGradient(
                        0f to Color.Transparent,
                        edge to Color.Black,
                        1f - edge to Color.Black,
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }
            .background(Color.Black.copy(alpha = dim)),
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Crossfade(shown, Modifier.fillMaxSize(), tween(260), label = "words") { current ->
                val lyrics = current?.lyrics
                when {
                    lyrics == null -> Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            current?.note ?: if (slow) "Ищу текст…" else "",
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (current != null && track != null) {
                            FilledTonalButton(
                                { overlay.show { CustomLyricsForm(model, track) } },
                                Modifier.padding(top = 16.dp),
                            ) { Text("Добавить свой текст") }
                        }
                    }
                    lyrics.synced -> SyncedLyrics(model, lyrics.lines, size, align, Modifier.fillMaxSize())
                    else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 72.dp)) {
                        Text(
                            lyrics.plain.orEmpty(),
                            Modifier.fillMaxWidth(),
                            fontSize = size * 0.75f,
                            lineHeight = size * 1.15f,
                            fontWeight = FontWeight.Bold,
                            textAlign = align,
                        )
                        Text(
                            listOf("Без отметок времени", current?.note.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
                            Modifier.fillMaxWidth().padding(top = 20.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.7f),
                            textAlign = align,
                        )
                    }
                }
            }
        }
    }
}

/** Reaches past the side margins of the screen, so that no edge of the dimming shows. */
private fun Modifier.bleed(side: Dp): Modifier = layout { measurable, constraints ->
    val extra = side.roundToPx()
    val width = constraints.maxWidth + extra * 2
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

/** The sung line is sharp; the further a line is from it, the more blurred and faint. */
@Composable
private fun SyncedLyrics(
    model: PlayerViewModel,
    lines: List<LyricLine>,
    size: androidx.compose.ui.unit.TextUnit,
    align: TextAlign,
    modifier: Modifier,
) {
    val progress = model.progress.collectAsState()
    // Only a change of line redraws the list. The small lead hides the polling delay.
    val active by remember(lines) { derivedStateOf { activeLine(lines, progress.value.positionMs + 200) } }
    val list = rememberLazyListState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var following by remember(lines) { mutableStateOf(true) }
    LaunchedEffect(dragged) {
        if (dragged) {
            following = false
        } else {
            delay(3000)
            following = true
        }
    }

    // The height the list was last placed for; 0 before the first placing.
    val placed = remember(lines) { IntArray(1) }
    BoxWithConstraints(modifier) {
        val height = constraints.maxHeight
        LaunchedEffect(active, following, height) {
            if (!following) return@LaunchedEffect
            val target = active.coerceAtLeast(0)
            // On opening, and while the panel is still growing, go there at once: gliding from
            // the top, restarted on every frame, is what looked like jumping.
            if (placed[0] != height) {
                placed[0] = height
                list.scrollToItem(target)
                return@LaunchedEffect
            }
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
            if (item != null) {
                // The list starts a third of the height below the top, so offset 0 is the right place.
                list.animateScrollBy(item.offset.toFloat(), tween(550, easing = FastOutSlowInEasing))
            } else {
                list.animateScrollToItem(target)
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(horizontal = 28.dp, vertical = maxHeight / 3),
        ) {
            itemsIndexed(lines) { index, line ->
                val distance = if (active < 0) index + 1 else abs(index - active)
                // While the user scrolls, everything is sharp so that it can be read.
                val blur by animateDpAsState(
                    if (!following) 0.dp else (distance * 1.8f).coerceAtMost(6f).dp,
                    tween(450),
                    label = "blur",
                )
                val strength by animateFloatAsState(
                    when {
                        distance == 0 -> 1f
                        !following -> 0.6f
                        distance == 1 -> 0.55f
                        distance == 2 -> 0.42f
                        else -> 0.32f
                    },
                    tween(450),
                    label = "line",
                )
                Text(
                    line.text.ifEmpty { "♪" },
                    Modifier
                        .fillMaxWidth()
                        .clickable(remember { MutableInteractionSource() }, null) {
                            following = true
                            model.seekTo(line.timeMs)
                        }
                        .blur(blur, BlurredEdgeTreatment.Unbounded)
                        .padding(vertical = 14.dp)
                        .graphicsLayer { alpha = strength },
                    color = Color.White,
                    fontSize = size,
                    lineHeight = size * 1.22f,
                    fontWeight = FontWeight.Bold,
                    textAlign = align,
                )
            }
        }
    }
}

/** Type or paste the words, or load an .lrc or .txt file; kept in the app, not in the song. */
@Composable
fun ColumnScope.CustomLyricsForm(model: PlayerViewModel, track: Track) {
    val overlay = LocalOverlay.current
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var had by remember { mutableStateOf(false) }
    LaunchedEffect(track.id) {
        val saved = model.customLyrics(track).orEmpty()
        text = saved
        had = saved.isNotEmpty()
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes().take(512 * 1024).toByteArray().decodeToString() }
            }.getOrNull()?.let { text = it }
        }
    }
    SectionTitle("Свой текст песни")
    Text(
        "Обычный текст или с отметками времени, как в .lrc: [01:12.50] строка",
        Modifier.padding(horizontal = 24.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        text,
        { text = it },
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(),
        minLines = 6,
        maxLines = 12,
        placeholder = { Text("Вставь текст сюда") },
    )
    MenuGroup {
        MenuRow(Icons.Rounded.FileOpen, "Выбрать файл .lrc или .txt") { pick.launch(arrayOf("*/*")) }
        MenuRow(Icons.Rounded.Check, "Сохранить") {
            model.setCustomLyrics(track, text)
            overlay.close()
        }
        if (had) {
            MenuRow(Icons.Rounded.Delete, "Удалить свой текст") {
                model.setCustomLyrics(track, null)
                overlay.close()
            }
        }
    }
}
