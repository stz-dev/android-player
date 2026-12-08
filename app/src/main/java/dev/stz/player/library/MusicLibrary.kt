package dev.stz.player.library

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    val addedAt: Long,
    val folder: String,
    val mimeType: String,
    val bitrate: Int,
    /** Null when the file does not say. */
    val genre: String?,
    /** 0 when unknown. */
    val year: Int,
) {
    val uri: Uri
        get() = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

    val isLossless: Boolean
        get() = mimeType.substringAfter('/').removePrefix("x-") in setOf("flac", "wav", "alac", "aiff")

    fun toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(id.toString())
        .setUri(uri)
        // The session receives items without the local URI, so it travels here too.
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri("content://media/external/audio/albumart/$albumId".toUri())
                .build()
        )
        .build()
}

/** Every music file the system media index knows about. Nothing is copied or moved. */
fun scanMusic(context: Context): List<Track> {
    val columns = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.DATE_ADDED,
        MediaStore.Audio.Media.RELATIVE_PATH,
        MediaStore.Audio.Media.MIME_TYPE,
        MediaStore.Audio.Media.BITRATE,
        MediaStore.Audio.Media.GENRE,
        MediaStore.Audio.Media.YEAR,
    )
    val tracks = mutableListOf<Track>()
    context.contentResolver.query(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        columns,
        "${MediaStore.Audio.Media.IS_MUSIC} != 0",
        null,
        "${MediaStore.Audio.Media.DATE_ADDED} DESC",
    )?.use { c ->
        fun text(index: Int, fallback: String) =
            c.getString(index)?.takeUnless { it.isBlank() || it == MediaStore.UNKNOWN_STRING } ?: fallback
        while (c.moveToNext()) {
            tracks += Track(
                id = c.getLong(0),
                title = text(1, "Без названия"),
                artist = text(2, "Неизвестный исполнитель"),
                album = text(3, "Без альбома"),
                albumId = c.getLong(4),
                durationMs = c.getLong(5),
                addedAt = c.getLong(6),
                folder = text(7, "").trimEnd('/').ifEmpty { "Корень памяти" },
                mimeType = text(8, ""),
                bitrate = c.getInt(9),
                genre = c.getString(10)?.takeUnless { it.isBlank() || it == MediaStore.UNKNOWN_STRING },
                year = c.getInt(11),
            )
        }
    }
    return tracks
}
