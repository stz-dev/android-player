package dev.stz.player.library

import android.content.Context
import java.io.File

/**
 * Words the listener added to a song, plain or with time marks as in .lrc files. Kept in the
 * app's own storage; the music file is never changed. They win over the file's and online words.
 */
class CustomLyrics(context: Context) {
    private val dir = File(context.filesDir, "lyrics").apply { mkdirs() }

    private fun file(trackId: Long) = File(dir, "$trackId.lrc")

    fun read(trackId: Long): String? = file(trackId).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }

    fun write(trackId: Long, text: String) {
        if (text.isBlank()) delete(trackId) else file(trackId).writeText(text.trim())
    }

    fun delete(trackId: Long) {
        file(trackId).delete()
    }
}
