package dev.stz.player.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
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
    val shown by produceState<Shown?>(null, track?.id, prefs.onlineLyrics) {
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
    val lyrics = shown?.lyrics
    val cover = rememberSoftCover(track)
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).background(Color(0xFF202020))) {
        if (cover != null) {
            Image(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.High)
        }
        // Dimmed enough for white words even over a light cover.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            when {
                lyrics == null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        shown?.note ?: "Ищу текст…",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                lyrics.synced -> SyncedLyrics(model, lyrics.lines, size, align, Modifier.fillMaxSize())
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
                    Text(
                        lyrics.plain.orEmpty(),
                        Modifier.fillMaxWidth(),
                        fontSize = size * 0.75f,
                        lineHeight = size * 1.15f,
                        fontWeight = FontWeight.Bold,
                        textAlign = align,
                    )
                    Text(
                        listOf("Без отметок времени", shown?.note.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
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

    BoxWithConstraints(modifier) {
        val height = constraints.maxHeight
        LaunchedEffect(active, following, height) {
            if (!following) return@LaunchedEffect
            val target = active.coerceAtLeast(0)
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
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = maxHeight / 3),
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
