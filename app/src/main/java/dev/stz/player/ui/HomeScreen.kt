package dev.stz.player.ui

import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.stz.player.library.Track
import java.time.LocalTime

@Composable
fun HomeScreen(
    model: PlayerViewModel,
    tracks: List<Track>,
    state: PlayerUiState,
    padding: PaddingValues,
    onFavorites: () -> Unit,
    onPlayer: () -> Unit,
    onOpen: (SubPage) -> Unit,
) {
    val selection = LocalSelection.current
    SideEffect { selection.all = emptyList() }
    val user by model.app.userData.flow.collectAsState()
    val greeting = when (LocalTime.now().hour) {
        in 5..11 -> "Доброе утро"
        in 12..17 -> "Добрый день"
        in 18..22 -> "Добрый вечер"
        else -> "Доброй ночи"
    }
    val favorites = remember(tracks, user.favorites) { tracks.filter { it.id in user.favorites } }
    val frequent = remember(tracks, user.stats) {
        tracks
            .filter { (user.stats[it.id]?.plays ?: 0) > 0 }
            .sortedByDescending { user.stats[it.id]?.plays ?: 0 }
            .take(12)
    }

    GlassScreen(greeting, padding) {
        state.current?.let { track ->
            item { SectionTitle("Продолжить") }
            item {
                Row(
                    Modifier
                        .segment(0, 1, onClick = onPlayer)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SongArtwork(track, Modifier.size(96.dp), 22.dp, ART_MEDIUM, lift = 12.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                        Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledIconButton(
                        onClick = model::togglePlay,
                        Modifier.size(60.dp).lifted(30.dp),
                    ) {
                        Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Играть или пауза")
                    }
                }
            }
        }
        item { SectionTitle("Быстрый доступ") }
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Shortcut("Перемешать всё", Icons.Rounded.Shuffle, Modifier.weight(1f), blockShape(true, false, true, false)) {
                        model.shuffleAll()
                    }
                    Shortcut("Избранное: ${favorites.size}", Icons.Rounded.Favorite, Modifier.weight(1f), blockShape(true, false, false, true), onFavorites)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Shortcut("Вывод на ЦАП", Icons.Rounded.GraphicEq, Modifier.weight(1f), blockShape(false, true, true, false)) {
                        onOpen(SubPage.OUTPUT)
                    }
                    Shortcut("Статистика", Icons.Rounded.BarChart, Modifier.weight(1f), blockShape(false, true, false, true)) {
                        onOpen(SubPage.STATS)
                    }
                }
            }
        }
        if (frequent.isNotEmpty()) {
            item { SectionTitle("Часто слушаешь") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) {
                    itemsIndexed(frequent) { index, track ->
                        Column(Modifier.width(140.dp)) {
                            TrackCard(model, track, track.id == state.current?.id) { model.play(frequent, index) }
                        }
                    }
                }
            }
        }
        if (tracks.isNotEmpty()) {
            item { SectionTitle("Недавно добавленные") }
            val recent = tracks.take(8)
            items(recent.size) { index ->
                val track = recent[index]
                TrackRow(model, track, track.id == state.current?.id, index = index, count = recent.size) { model.play(tracks, index) }
            }
        }
    }
}

@Composable
private fun Shortcut(title: String, icon: ImageVector, modifier: Modifier, shape: Shape, onClick: () -> Unit) {
    Column(
        modifier.height(112.dp).clip(shape).background(blockColor()).clickable(onClick = onClick).padding(18.dp).fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}
