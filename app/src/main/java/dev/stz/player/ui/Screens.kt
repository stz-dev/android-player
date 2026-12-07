package dev.stz.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.stz.player.library.Track
import java.time.LocalTime

@Composable
fun ScreenTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = 24.dp, end = 24.dp, top = 48.dp, bottom = 20.dp),
        style = MaterialTheme.typography.displaySmall,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), style = MaterialTheme.typography.titleLarge)
}

@Composable
fun HomeScreen(
    model: PlayerViewModel,
    tracks: List<Track>,
    state: PlayerUiState,
    padding: PaddingValues,
    onOpenOutput: () -> Unit,
) {
    val greeting = when (LocalTime.now().hour) {
        in 5..11 -> "Доброе утро"
        in 12..17 -> "Добрый день"
        in 18..22 -> "Добрый вечер"
        else -> "Доброй ночи"
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item { ScreenTitle(greeting) }
        state.current?.let { track ->
            item { SectionTitle("Продолжить") }
            item {
                Card(
                    onClick = model::togglePlay,
                    modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(32.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(track, Modifier.size(96.dp), 22.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        FilledIconButton(onClick = model::togglePlay, Modifier.size(56.dp)) {
                            Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Играть")
                        }
                    }
                }
            }
        }
        item { SectionTitle("Быстрый доступ") }
        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Shortcut("Перемешать всё", Icons.Rounded.Shuffle, Modifier.weight(1f), model::shuffleAll)
                Shortcut("Вывод на ЦАП", Icons.Rounded.GraphicEq, Modifier.weight(1f), onOpenOutput)
            }
        }
        if (tracks.isNotEmpty()) {
            item { SectionTitle("Недавно добавленные") }
            val recent = tracks.take(8)
            itemsIndexed(recent) { index, track ->
                TrackRow(track, track.id == state.current?.id) { model.play(tracks, index) }
            }
        }
    }
}

@Composable
private fun Shortcut(title: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = modifier.height(132.dp), shape = RoundedCornerShape(32.dp)) {
        Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
    }
}

private enum class LibraryTab(val label: String) { SONGS("Песни"), ALBUMS("Альбомы"), ARTISTS("Исполнители") }

@Composable
fun LibraryScreen(model: PlayerViewModel, tracks: List<Track>, state: PlayerUiState, padding: PaddingValues) {
    var query by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableStateOf(LibraryTab.SONGS) }
    var group by rememberSaveable { mutableStateOf<String?>(null) }

    val found = tracks.filter {
        query.isBlank() || it.title.contains(query, true) || it.artist.contains(query, true) || it.album.contains(query, true)
    }
    val keyOf: (Track) -> String = { if (tab == LibraryTab.ALBUMS) it.album else it.artist }
    val shown = if (group != null) found.filter { keyOf(it) == group } else found

    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item { ScreenTitle("Библиотека") }
        item {
            TextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
                placeholder = { Text("Поиск по библиотеке") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                singleLine = true,
                shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        }
        item {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibraryTab.entries.forEach {
                    FilterChip(selected = tab == it, onClick = { tab = it; group = null }, label = { Text(it.label) })
                }
            }
        }
        item {
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    group ?: "Песен: ${found.size}",
                    Modifier.weight(1f).clickable(enabled = group != null) { group = null },
                    style = MaterialTheme.typography.titleMedium,
                )
                FilledIconButton(onClick = model::scan) { Icon(Icons.Rounded.Refresh, "Обновить") }
                Spacer(Modifier.width(8.dp))
                FilledIconButton(onClick = model::shuffleAll) { Icon(Icons.Rounded.Shuffle, "Перемешать") }
            }
        }
        if (tab == LibraryTab.SONGS || group != null) {
            itemsIndexed(shown, key = { _, track -> track.id }) { index, track ->
                TrackRow(track, track.id == state.current?.id) { model.play(shown, index) }
            }
        } else {
            val groups = found.groupBy(keyOf).toSortedMap(String.CASE_INSENSITIVE_ORDER).entries.toList()
            items(groups) { (name, songs) ->
                ListItem(
                    modifier = Modifier.clickable { group = name },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Artwork(songs.first(), Modifier.size(52.dp), 12.dp) },
                    headlineContent = { Text(name) },
                    supportingContent = { Text("Песен: ${songs.size}") },
                )
            }
        }
    }
}
