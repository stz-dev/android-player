package dev.stz.player.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.stz.player.library.TagInfo
import dev.stz.player.library.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks the system to delete files; the system shows its own confirmation. */
val LocalDelete = staticCompositionLocalOf<(List<Track>) -> Unit> { error("No delete handler") }

fun shareTracks(context: Context, tracks: List<Track>) {
    val first = tracks.firstOrNull() ?: return
    if (tracks.size == 1) return shareTrack(context, first)
    val send = Intent(Intent.ACTION_SEND_MULTIPLE)
        .setType("audio/*")
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(tracks.map { it.uri }))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, first.uri).apply {
        tracks.drop(1).forEach { addItem(ClipData.Item(it.uri)) }
    }
    context.startActivity(Intent.createChooser(send, "Поделиться"))
}

fun shareTrack(context: Context, track: Track) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(track.mimeType.ifEmpty { "audio/*" })
        .putExtra(Intent.EXTRA_STREAM, track.uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The grant follows the clip data into the chooser.
    send.clipData = ClipData.newRawUri(null, track.uri)
    context.startActivity(Intent.createChooser(send, "Поделиться"))
}

private data class FileFacts(val name: String, val bytes: Long)

@Composable
fun FileInfo(model: PlayerViewModel, track: Track) {
    val context = LocalContext.current
    val facts by produceState<FileFacts?>(null, track.id) {
        value = withContext(Dispatchers.IO) {
            val columns = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE)
            context.contentResolver.query(track.uri, columns, null, null, null)?.use {
                if (it.moveToFirst()) FileFacts(it.getString(0).orEmpty(), it.getLong(1)) else null
            }
        }
    }
    val tags by produceState<TagInfo?>(null, track.id) { value = model.tags(track) }

    SectionTitle("О файле")
    Column(Modifier.padding(horizontal = 24.dp)) {
        Fact("Название", track.title)
        Fact("Исполнитель", track.artist)
        Fact("Альбом", track.album)
        Fact("Файл", facts?.name)
        Fact("Папка", track.folder)
        Fact("Формат", track.mimeType.substringAfter('/').removePrefix("x-").uppercase().replace("MPEG", "MP3"))
        Fact("Разрядность", tags?.bitsPerSample?.let { "$it бит" })
        Fact("Частота", tags?.sampleRateHz?.let { "${it / 1000.0} кГц" })
        Fact("Битрейт", track.bitrate.takeIf { it > 0 }?.let { "${it / 1000} кбит/с" })
        Fact("Длина", formatTime(track.durationMs))
        Fact("Размер", facts?.let { Formatter.formatShortFileSize(context, it.bytes) })
    }
}

@Composable
private fun Fact(name: String, value: String?) {
    if (value.isNullOrEmpty()) return
    Column(Modifier.padding(vertical = 5.dp)) {
        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
