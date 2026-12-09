package dev.stz.player.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.ui.graphics.Shape
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import dev.stz.player.SortOrder
import dev.stz.player.library.Track

enum class LibraryTab(val label: String) {
    SONGS("Песни"), FAVORITES("Избранное"), ALBUMS("Альбомы"), ARTISTS("Исполнители"), FOLDERS("Папки"), PLAYLISTS("Плейлисты")
}

private enum class QualityFilter(val label: String) {
    ALL("Все"), LOSSLESS("Lossless"), LOSSY("Сжатые")
}

private fun LazyGridScope.wide(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

@Composable
fun LibraryScreen(
    model: PlayerViewModel,
    tracks: List<Track>,
    state: PlayerUiState,
    padding: PaddingValues,
    tab: LibraryTab,
    onTab: (LibraryTab) -> Unit,
) {
    val user by model.app.userData.flow.collectAsState()
    val prefs by model.app.settings.flow.collectAsState()
    val overlay = LocalOverlay.current
    val selection = LocalSelection.current
    val tap = rememberTap()

    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(QualityFilter.ALL) }
    // Name of the opened album, artist or folder, or the id of the opened playlist.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val group = opened.takeIf { tab != LibraryTab.SONGS && tab != LibraryTab.FAVORITES }
    BackHandler(group != null) { opened = null }
    LaunchedEffect(opened) { selection.clear() }

    // Filtering and sorting only when their inputs change, not on every redraw.
    val matching = remember(tracks, filter) {
        when (filter) {
            QualityFilter.ALL -> tracks
            QualityFilter.LOSSLESS -> tracks.filter { it.isLossless }
            QualityFilter.LOSSY -> tracks.filter { !it.isLossless }
        }
    }
    val found = remember(matching, query) {
        if (query.isBlank()) matching else matching.filter {
            it.title.contains(query, true) || it.artist.contains(query, true) || it.album.contains(query, true)
        }
    }
    val keyOf: (Track) -> String = {
        when (tab) {
            LibraryTab.ALBUMS -> it.album
            LibraryTab.FOLDERS -> it.folder
            else -> it.artist
        }
    }
    val playlist = if (tab == LibraryTab.PLAYLISTS) user.playlists.firstOrNull { it.id.toString() == group } else null

    /** The songs of the opened place, taken from [base], in the order they are listed. */
    fun arrange(base: List<Track>): List<Track> {
        if (playlist != null) {
            val byId = base.associateBy { it.id }
            return playlist.trackIds.mapNotNull { byId[it] }
        }
        val sorted = when (prefs.sort) {
            SortOrder.LATEST -> base.sortedByDescending { it.addedAt }
            SortOrder.TITLE -> base.sortedBy { it.title.lowercase() }
            SortOrder.ARTIST -> base.sortedBy { it.artist.lowercase() }
            SortOrder.DURATION -> base.sortedByDescending { it.durationMs }
        }
        return when {
            tab == LibraryTab.FAVORITES -> sorted.filter { it.id in user.favorites }
            group != null -> sorted.filter { keyOf(it) == group }
            else -> sorted
        }
    }
    val shown = remember(found, playlist, group, tab, prefs.sort, user.favorites) { arrange(found) }

    // A search only helps to find a song; what plays on is the whole list it belongs to.
    fun playFrom(track: Track) {
        val queue = if (query.isBlank()) shown else arrange(matching)
        model.play(queue, queue.indexOfFirst { it.id == track.id })
    }

    val showTracks = tab == LibraryTab.SONGS || tab == LibraryTab.FAVORITES ||
        (group != null && (tab != LibraryTab.PLAYLISTS || playlist != null))
    val groups = remember(found, tab, showTracks) {
        if (showTracks || tab == LibraryTab.PLAYLISTS) {
            emptyList()
        } else {
            found.groupBy(keyOf).toSortedMap(String.CASE_INSENSITIVE_ORDER).entries.toList()
        }
    }
    // Playlists may still name files that are gone.
    val present = remember(tracks) { tracks.mapTo(HashSet()) { it.id } }
    SideEffect { selection.all = if (showTracks) shown else emptyList() }

    val haze = rememberHazeState()
    val gridState = rememberLazyGridState()
    val collapsed by remember { derivedStateOf { gridState.firstVisibleItemIndex > 0 } }

    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            // Three tiles on a phone held upright, more when it lies on its side.
            columns = if (prefs.grid && showTracks) GridCells.Adaptive(120.dp) else GridCells.Fixed(1),
            state = gridState,
            modifier = Modifier.fillMaxSize().hazeSource(haze),
            contentPadding = padding,
        ) {
            wide { ScreenTitle("Библиотека") }
            wide {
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
            wide {
                // What to list and which files: two buttons in one block, each opens its choices.
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 14.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    PickerButton("Раздел", tab.label, Modifier.weight(1f), blockShape(true, true, right = false)) {
                        overlay.show {
                            SectionTitle("Раздел")
                            MenuGroup {
                                LibraryTab.entries.forEach {
                                    MenuRow(if (it == tab) Icons.Rounded.Check else null, it.label) {
                                        onTab(it)
                                        opened = null
                                        overlay.close()
                                    }
                                }
                            }
                        }
                    }
                    PickerButton("Файлы", filter.label, Modifier.weight(1f), blockShape(true, true, left = false)) {
                        overlay.show {
                            SectionTitle("Файлы")
                            MenuGroup {
                                QualityFilter.entries.forEach {
                                    MenuRow(if (it == filter) Icons.Rounded.Check else null, it.label) {
                                        filter = it
                                        overlay.close()
                                    }
                                }
                            }
                        }
                    }
                }
            }
            wide {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            playlist != null -> "‹ ${playlist.name}"
                            group != null -> "‹ $group"
                            else -> "Песен: ${if (showTracks) shown.size else found.size}"
                        },
                        Modifier.weight(1f).clickable(enabled = group != null) { opened = null }.padding(8.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    SegmentedButtons(
                        listOf(
                            SegmentItem(Icons.Rounded.Refresh, "Обновить", onClick = model::scan),
                            SegmentItem(Icons.Rounded.Shuffle, "Перемешать") { model.shuffleAll(shown) },
                            SegmentItem(Icons.AutoMirrored.Rounded.Sort, "Сортировка") {
                        overlay.show {
                            SectionTitle("Сортировка")
                            MenuGroup {
                                SortOrder.entries.forEach { order ->
                                    MenuRow(Icons.AutoMirrored.Rounded.Sort, order.label) {
                                        model.app.settings.update { copy(sort = order) }
                                        overlay.close()
                                    }
                                }
                            }
                        }
                            },
                            SegmentItem(
                                if (prefs.grid) Icons.Rounded.ViewList else Icons.Rounded.GridView,
                                "Вид списка",
                            ) { model.app.settings.update { copy(grid = !grid) } },
                        ),
                        itemWidth = 44.dp,
                        height = 44.dp,
                    )
                }
            }

            if (playlist != null) {
                wide {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton({
                            overlay.show {
                                NameForm("Название", playlist.name, "Переименовать") {
                                    model.app.userData.renamePlaylist(playlist.id, it)
                                    overlay.close()
                                }
                            }
                        }) { Text("Переименовать") }
                        FilledTonalButton({
                            overlay.show {
                                SectionTitle("Удалить «${playlist.name}»?")
                                MenuGroup {
                                    MenuRow(null, "Да, удалить") {
                                        model.app.userData.deletePlaylist(playlist.id)
                                        opened = null
                                        overlay.close()
                                    }
                                    MenuRow(null, "Отмена") { overlay.close() }
                                }
                            }
                        }) { Text("Удалить") }
                    }
                }
            }

            if (showTracks && shown.isEmpty()) {
                wide {
                    Text(
                        when {
                            query.isNotBlank() -> "Ничего не найдено"
                            tab == LibraryTab.FAVORITES -> "Нажми на сердечко у песни, и она появится здесь"
                            playlist != null -> "Плейлист пуст. Добавь песни через их меню"
                            else -> "Песен нет"
                        },
                        Modifier.padding(horizontal = 24.dp, vertical = 32.dp),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (showTracks) {
                items(shown.size, key = { shown[it].id }, contentType = { prefs.grid }) { index ->
                    val track = shown[index]
                    val active = track.id == state.current?.id
                    // Items glide to their new places when sorting or filtering.
                    Box(Modifier.animateItem()) {
                        if (prefs.grid) {
                            TrackCard(model, track, active, playlist?.id) { playFrom(track) }
                        } else {
                            TrackRow(model, track, active, playlist?.id, index, shown.size) { playFrom(track) }
                        }
                    }
                }
            } else if (tab == LibraryTab.PLAYLISTS) {
                wide {
                    MenuRow(Icons.AutoMirrored.Rounded.PlaylistPlay, "+ Новый плейлист") {
                        overlay.show {
                            NameForm("Новый плейлист", "", "Создать") {
                                model.app.userData.createPlaylist(it)
                                overlay.close()
                            }
                        }
                    }
                }
                items(user.playlists.size, span = { GridItemSpan(maxLineSpan) }) { index ->
                    val item = user.playlists[index]
                    BlockRow(
                        item.name,
                        "Песен: ${item.trackIds.count { it in present }}",
                        Modifier.segment(index, user.playlists.size) { opened = item.id.toString() },
                        leading = { LinkIcon(Icons.AutoMirrored.Rounded.PlaylistPlay) },
                        trailing = { Chevron() },
                    )
                }
            } else {
                items(groups.size, span = { GridItemSpan(maxLineSpan) }) { index ->
                    val (name, songs) = groups[index]
                    BlockRow(
                        name,
                        "Песен: ${songs.size}",
                        Modifier.segment(index, groups.size) { opened = name },
                        leading = {
                            if (tab == LibraryTab.FOLDERS) LinkIcon(Icons.Rounded.Folder)
                            else SongArtwork(songs.first(), Modifier.size(48.dp), 12.dp)
                        },
                        trailing = { Chevron() },
                    )
                }
            }
        }
        // Title, search, the two pickers, counter, and the buttons of an opened playlist.
        val header = if (playlist != null) 5 else 4
        val listed = when {
            showTracks -> shown.size
            tab == LibraryTab.PLAYLISTS -> 0
            else -> groups.size
        }
        if (listed > 30) {
            FastScroller(
                gridState,
                header,
                listed,
                label = { index ->
                    if (showTracks) scrollLabel(shown[index], prefs.sort) else firstLetter(groups[index].key)
                },
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(top = 64.dp, bottom = padding.calculateBottomPadding() + 72.dp),
            )
        }
        if (showTracks) {
            val current = state.current?.id
            val index = remember(shown, current) { shown.indexOfFirst { it.id == current } }
            JumpToCurrent(
                gridState,
                header,
                index,
                current,
                Modifier.padding(end = 28.dp, bottom = padding.calculateBottomPadding() + 12.dp),
            )
        }
        AnimatedVisibility(collapsed, enter = fadeIn(), exit = fadeOut()) {
            Row(Modifier.fillMaxWidth().frosted(haze).statusBarsPadding().padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text("Библиотека", style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

private fun firstLetter(text: String) = text.trim().take(1).uppercase().ifEmpty { "#" }

private val month = DateTimeFormatter.ofPattern("LLL yyyy", Locale.forLanguageTag("ru"))

/** What the scroll bubble says about this place in the list. */
private fun scrollLabel(track: Track, sort: SortOrder): String = when (sort) {
    SortOrder.TITLE -> firstLetter(track.title)
    SortOrder.ARTIST -> firstLetter(track.artist)
    SortOrder.DURATION -> formatTime(track.durationMs)
    SortOrder.LATEST -> month.format(Instant.ofEpochSecond(track.addedAt).atZone(ZoneId.systemDefault()))
}

/** A labelled button that shows the current choice and opens the others. */
@Composable
private fun PickerButton(title: String, value: String, modifier: Modifier, shape: Shape, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Row(
        modifier
            .pressScale(press, 0.97f)
            .clip(shape)
            .background(blockColor())
            .clickable(press, LocalIndication.current, onClick = rememberTap()(onClick))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Icon(Icons.Rounded.KeyboardArrowDown, null)
    }
}
