package dev.stz.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlaylistRemove
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.stz.player.library.Track

/** Songs picked with a long press, to act on together. */
class Selection {
    var ids by mutableStateOf(emptySet<Long>())
        private set

    /** The playlist the picking started in, if any. */
    var playlistId: Long? = null
        private set

    /** What "select all" means on the screen that is shown. */
    var all: List<Track> = emptyList()

    val active: Boolean get() = ids.isNotEmpty()

    fun toggle(id: Long, playlist: Long? = null) {
        if (ids.isEmpty()) playlistId = playlist
        ids = if (id in ids) ids - id else ids + id
    }

    fun selectAll() {
        ids = ids + all.map { it.id }
    }

    fun clear() {
        ids = emptySet()
    }
}

val LocalSelection = staticCompositionLocalOf<Selection> { error("No selection") }

@Composable
fun SelectionBar(model: PlayerViewModel, selection: Selection, haze: HazeState) {
    val overlay = LocalOverlay.current
    val context = LocalContext.current
    val delete = LocalDelete.current
    val library by model.allTracks.collectAsState()
    val user by model.app.userData.flow.collectAsState()
    BackHandler(selection.active) { selection.clear() }

    // In the order they are listed on screen, so that they play and join playlists that way.
    fun chosen(): List<Track> {
        val ids = selection.ids
        return (selection.all + library).filter { it.id in ids }.distinctBy { it.id }
    }

    fun act(action: (List<Track>) -> Unit) {
        action(chosen())
        selection.clear()
    }

    AnimatedVisibility(selection.active, enter = slideInVertically { -it }, exit = slideOutVertically { -it }) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .frosted(haze, density = 0.86f)
                    // Swallows taps so that they do not reach the list below.
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(selection::clear) { Icon(Icons.Rounded.Close, "Отменить выбор") }
                    Text(
                        "Выбрано: ${selection.ids.size}",
                        Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    if (selection.all.isNotEmpty()) {
                        IconButton(selection::selectAll) { Icon(Icons.Rounded.SelectAll, "Выбрать все") }
                    }
                }
                val liked = selection.ids.all { it in user.favorites }
                val playlist = selection.playlistId
                // All actions in one block, as the settings groups are.
                SegmentedButtons(
                    listOfNotNull(
                        SegmentItem(Icons.Rounded.SkipNext, "Играть следующими") { act(model::playNext) },
                        SegmentItem(Icons.AutoMirrored.Rounded.PlaylistPlay, "Добавить в очередь") { act(model::addToQueue) },
                        SegmentItem(Icons.AutoMirrored.Rounded.PlaylistAdd, "В плейлист") {
                            val picked = chosen()
                            overlay.show { PlaylistPicker(model, picked) { selection.clear() } }
                        },
                        SegmentItem(
                            if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            if (liked) "Убрать из избранного" else "В избранное",
                        ) { act { list -> model.app.userData.setFavorite(list.map { it.id }, !liked) } },
                        SegmentItem(Icons.Rounded.Share, "Поделиться") { act { shareTracks(context, it) } },
                        playlist?.let {
                            SegmentItem(Icons.Rounded.PlaylistRemove, "Убрать из плейлиста") {
                                act { list -> model.app.userData.removeFromPlaylist(it, list.map { track -> track.id }) }
                            }
                        },
                        // The system asks for confirmation before anything is removed.
                        SegmentItem(Icons.Rounded.Delete, "Удалить с телефона") { act(delete) },
                    ),
                    Modifier.align(Alignment.CenterHorizontally).padding(vertical = 6.dp),
                    itemWidth = 44.dp,
                    height = 46.dp,
                )
            }
        }
    }
}
