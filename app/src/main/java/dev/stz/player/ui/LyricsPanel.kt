package dev.stz.player.ui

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
import androidx.compose.ui.graphics.TransformOrigin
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
    val pane = Modifier.fillMaxSize().glassPane(28, shadow = false)
    val lyrics = shown?.lyrics
    when {
        lyrics == null -> Box(pane.padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                shown?.note ?: "Ищу текст…",
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        lyrics.synced -> SyncedLyrics(model, lyrics.lines, size, align, pane)
        else -> Column(pane.verticalScroll(rememberScrollState()).padding(24.dp)) {
            Text(
                lyrics.plain.orEmpty(),
                Modifier.fillMaxWidth(),
                fontSize = size * 0.75f,
                lineHeight = size * 1.15f,
                fontWeight = FontWeight.Medium,
                textAlign = align,
            )
            Text(
                listOf("Без отметок времени", shown?.note.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
                Modifier.fillMaxWidth().padding(top = 20.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = align,
            )
        }
    }
}

/** The sung line is bright and a little larger; the list follows it unless the user scrolls. */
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
                val current = index == active
                val strength by animateFloatAsState(if (current) 1f else 0f, tween(350), label = "line")
                Text(
                    line.text.ifEmpty { "♪" },
                    Modifier
                        .fillMaxWidth()
                        .clickable(remember { MutableInteractionSource() }, null) {
                            following = true
                            model.seekTo(line.timeMs)
                        }
                        .padding(vertical = 9.dp)
                        .graphicsLayer {
                            alpha = 0.4f + 0.6f * strength
                            val scale = 0.92f + 0.08f * strength
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(if (align == TextAlign.Center) 0.5f else 0f, 0.5f)
                        },
                    color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    fontSize = size,
                    lineHeight = size * 1.25f,
                    fontWeight = FontWeight.Bold,
                    textAlign = align,
                )
            }
        }
    }
}
