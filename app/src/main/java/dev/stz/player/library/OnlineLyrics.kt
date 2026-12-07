package dev.stz.player.library

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Looks a song up on lrclib.net and keeps the answer on the phone.
 * Only the title, artist, album and length of the song are sent.
 */
class OnlineLyrics(context: Context) {
    private val folder = File(context.filesDir, "lyrics")

    sealed interface Result {
        data class Found(val text: String) : Result
        data object Missing : Result
        data object Offline : Result
    }

    /** Blocking: call off the main thread. */
    fun find(track: Track): Result {
        if (track.artist == "Неизвестный исполнитель" || track.artist == "<unknown>") return Result.Missing
        val key = "${track.artist}\n${track.title}\n${track.durationMs / 1000}".hashCode()
        val saved = File(folder, "$key.lrc")
        if (saved.exists()) {
            val text = saved.readText()
            // An empty file remembers "not found" for a week.
            if (text.isNotEmpty()) return Result.Found(text)
            if (System.currentTimeMillis() - saved.lastModified() < WEEK) return Result.Missing
        }
        return try {
            val text = request(track)
            folder.mkdirs()
            saved.writeText(text.orEmpty())
            if (text == null) Result.Missing else Result.Found(text)
        } catch (e: IOException) {
            Result.Offline
        } catch (e: org.json.JSONException) {
            Result.Offline
        }
    }

    private fun request(track: Track): String? {
        val seconds = track.durationMs / 1000
        val names = "track_name=${encode(track.title)}&artist_name=${encode(track.artist)}"
        val exact = get("get?$names&album_name=${encode(track.album)}&duration=$seconds")
            ?.let { JSONObject(it) }
        exact?.text("syncedLyrics")?.let { return it }

        // Another release of the same song may have timed words; the length must agree.
        val found = get("search?$names")?.let { JSONArray(it) } ?: JSONArray()
        val close = (0 until found.length()).map { found.getJSONObject(it) }
            .filter { abs(it.optDouble("duration", -1000.0) - seconds) <= 3 }
        return close.firstNotNullOfOrNull { it.text("syncedLyrics") }
            ?: exact?.text("plainLyrics")
            ?: close.firstNotNullOfOrNull { it.text("plainLyrics") }
    }

    private fun JSONObject.text(name: String): String? =
        if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    /** The body, or null when the service has no such song. */
    private fun get(path: String): String? {
        val connection = URL("https://lrclib.net/api/$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.setRequestProperty("User-Agent", "Lucen")
            return when (connection.responseCode) {
                200 -> connection.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                else -> throw IOException("HTTP ${connection.responseCode}")
            }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val WEEK = 7L * 24 * 60 * 60 * 1000
    }
}
