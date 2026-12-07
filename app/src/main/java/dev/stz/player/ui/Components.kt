package dev.stz.player.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.stz.player.library.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val artCache = object : LruCache<Long, Bitmap>(32 * 1024 * 1024) {
    override fun sizeOf(key: Long, value: Bitmap) = value.byteCount
}

suspend fun loadArtwork(context: Context, track: Track): Bitmap? =
    artCache.get(track.albumId) ?: withContext(Dispatchers.IO) {
        // Files without a cover throw; they get the placeholder.
        runCatching { context.contentResolver.loadThumbnail(track.uri, Size(600, 600), null) }
            .getOrNull()
            ?.also { artCache.put(track.albumId, it) }
    }

@Composable
fun Artwork(track: Track?, modifier: Modifier = Modifier, corner: Dp = 16.dp) {
    val context = LocalContext.current
    val bitmap by produceState(track?.let { artCache.get(it.albumId) }, track?.id) {
        value = track?.let { loadArtwork(context, it) }
    }
    Box(
        modifier
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(Icons.Rounded.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "16-bit" for lossless files, "320k" for lossy ones. */
@Composable
fun qualityBadge(model: PlayerViewModel, track: Track): String {
    val badge by produceState("", track.id) {
        value = if (track.isLossless) {
            model.tags(track).bitsPerSample?.let { "$it-bit" } ?: track.mimeType.substringAfter('/').uppercase()
        } else if (track.bitrate > 0) {
            "${track.bitrate / 1000}k"
        } else {
            ""
        }
    }
    return badge
}

@Composable
fun TrackRow(
    model: PlayerViewModel,
    track: Track,
    active: Boolean,
    playlistId: Long? = null,
    onClick: () -> Unit,
) {
    val overlay = LocalOverlay.current
    val menu = { overlay.show { TrackMenu(model, track, playlistId) } }
    ListItem(
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = menu),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Artwork(track, Modifier.size(52.dp), 12.dp) },
        headlineContent = {
            Text(
                track.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        },
        supportingContent = {
            val badge = qualityBadge(model, track)
            Text(
                listOf(track.artist, formatTime(track.durationMs), badge).filter { it.isNotEmpty() }.joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = { IconButton(menu) { Icon(Icons.Rounded.MoreVert, "Действия") } },
    )
}

@Composable
fun TrackCard(model: PlayerViewModel, track: Track, active: Boolean, playlistId: Long? = null, onClick: () -> Unit) {
    val overlay = LocalOverlay.current
    Column(
        Modifier
            .padding(6.dp)
            .combinedClickable(onClick = onClick, onLongClick = { overlay.show { TrackMenu(model, track, playlistId) } }),
    ) {
        Box {
            Artwork(track, Modifier.fillMaxWidth().aspectRatio(1f), 22.dp)
            val badge = qualityBadge(model, track)
            if (badge.isNotEmpty()) {
                Text(
                    badge,
                    Modifier.padding(8.dp).glassPane(10).padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        Text(
            track.title,
            Modifier.padding(top = 6.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            track.artist,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun MenuRow(icon: ImageVector?, text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun TrackMenu(model: PlayerViewModel, track: Track, playlistId: Long? = null) {
    val overlay = LocalOverlay.current
    val user by model.app.userData.flow.collectAsState()
    val favorite = track.id in user.favorites
    SectionTitle(track.title)
    MenuRow(Icons.Rounded.SkipNext, "Играть следующим") {
        model.playNext(track)
        overlay.close()
    }
    MenuRow(Icons.AutoMirrored.Rounded.QueueMusic, "Добавить в очередь") {
        model.addToQueue(track)
        overlay.close()
    }
    MenuRow(
        if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
        if (favorite) "Убрать из избранного" else "В избранное",
    ) {
        model.app.userData.toggleFavorite(track.id)
        overlay.close()
    }
    MenuRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "Добавить в плейлист") {
        overlay.show { PlaylistPicker(model, track) }
    }
    if (playlistId != null) {
        MenuRow(null, "Убрать из этого плейлиста") {
            model.app.userData.removeFromPlaylist(playlistId, track.id)
            overlay.close()
        }
    }
}

@Composable
private fun PlaylistPicker(model: PlayerViewModel, track: Track) {
    val overlay = LocalOverlay.current
    val user by model.app.userData.flow.collectAsState()
    SectionTitle("В какой плейлист?")
    user.playlists.forEach { playlist ->
        MenuRow(Icons.AutoMirrored.Rounded.QueueMusic, playlist.name) {
            model.app.userData.addToPlaylist(playlist.id, track.id)
            overlay.close()
        }
    }
    NameForm("Новый плейлист", "", "Создать и добавить") {
        model.app.userData.createPlaylist(it, track.id)
        overlay.close()
    }
}

@Composable
fun NameForm(label: String, initial: String, button: String, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
        Button(
            onClick = { onDone(name.trim()) },
            enabled = name.isNotBlank(),
            modifier = Modifier.padding(top = 8.dp),
        ) { Text(button) }
    }
}

/** Thick rounded slider. [onDone] receives the value once the finger lifts. */
@Composable
fun BigSlider(
    value: Float,
    modifier: Modifier = Modifier,
    height: Dp = 18.dp,
    onChange: (Float) -> Unit = {},
    onDone: (Float) -> Unit,
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val shown = (drag ?: value).coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .pointerInput(Unit) {
                detectTapGestures { done((it.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        drag?.let { done(it) }
                        drag = null
                    },
                    onDragCancel = { drag = null },
                ) { event, _ ->
                    val position = (event.position.x / size.width).coerceIn(0f, 1f)
                    drag = position
                    change(position)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (drag != null) height + 6.dp else height)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)),
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(shown).background(MaterialTheme.colorScheme.primary))
        }
    }
}

fun formatTime(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
