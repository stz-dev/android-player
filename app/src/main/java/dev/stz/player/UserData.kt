package dev.stz.player

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

data class Playlist(val id: Long, val name: String, val trackIds: List<Long>)

data class PlayStat(val plays: Int = 0, val listenedMs: Long = 0)

data class UserState(
    val favorites: Set<Long> = emptySet(),
    val playlists: List<Playlist> = emptyList(),
    val stats: Map<Long, PlayStat> = emptyMap(),
)

/** Favourites, playlists and listening statistics, kept in one JSON file. Main thread only. */
class UserData(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "userdata.json"))
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<UserState> = _flow.asStateFlow()
    private var dirty = false

    fun toggleFavorite(trackId: Long) = change {
        copy(favorites = if (trackId in favorites) favorites - trackId else favorites + trackId)
    }

    fun createPlaylist(name: String, firstTrackId: Long? = null) = change {
        copy(playlists = playlists + Playlist(System.currentTimeMillis(), name, listOfNotNull(firstTrackId)))
    }

    fun deletePlaylist(id: Long) = change { copy(playlists = playlists.filterNot { it.id == id }) }

    fun renamePlaylist(id: Long, name: String) = editPlaylist(id) { copy(name = name) }

    fun addToPlaylist(id: Long, trackId: Long) = editPlaylist(id) {
        if (trackId in trackIds) this else copy(trackIds = trackIds + trackId)
    }

    fun removeFromPlaylist(id: Long, trackId: Long) = editPlaylist(id) { copy(trackIds = trackIds - trackId) }

    private fun editPlaylist(id: Long, edit: Playlist.() -> Playlist) = change {
        copy(playlists = playlists.map { if (it.id == id) it.edit() else it })
    }

    /** Counted often during playback, so it is only written out by [save]. */
    fun addListening(trackId: Long, ms: Long, countPlay: Boolean) {
        val state = _flow.value
        val old = state.stats[trackId] ?: PlayStat()
        val new = PlayStat(old.plays + if (countPlay) 1 else 0, old.listenedMs + ms)
        _flow.value = state.copy(stats = state.stats + (trackId to new))
        dirty = true
    }

    fun clearStats() = change { copy(stats = emptyMap()) }

    private fun change(edit: UserState.() -> UserState) {
        _flow.value = _flow.value.edit()
        dirty = true
        save()
    }

    fun save() {
        if (!dirty) return
        val state = _flow.value
        val json = JSONObject()
            .put("favorites", JSONArray(state.favorites.toList()))
            .put("playlists", JSONArray(state.playlists.map {
                JSONObject().put("id", it.id).put("name", it.name).put("tracks", JSONArray(it.trackIds))
            }))
            .put("stats", JSONArray(state.stats.map { (id, stat) ->
                JSONObject().put("id", id).put("plays", stat.plays).put("ms", stat.listenedMs)
            }))
        try {
            val out = file.startWrite()
            try {
                out.write(json.toString().toByteArray())
                file.finishWrite(out)
                dirty = false
            } catch (e: IOException) {
                file.failWrite(out)
                throw e
            }
        } catch (e: IOException) {
            Log.w("UserData", "Could not save", e)
        }
    }

    private fun load(): UserState {
        if (!file.baseFile.exists()) return UserState()
        return try {
            val json = JSONObject(String(file.readFully()))
            fun JSONArray.longs() = List(length()) { getLong(it) }
            fun JSONArray.objects() = List(length()) { getJSONObject(it) }
            UserState(
                favorites = json.getJSONArray("favorites").longs().toSet(),
                playlists = json.getJSONArray("playlists").objects().map {
                    Playlist(it.getLong("id"), it.getString("name"), it.getJSONArray("tracks").longs())
                },
                stats = json.getJSONArray("stats").objects().associate {
                    it.getLong("id") to PlayStat(it.getInt("plays"), it.getLong("ms"))
                },
            )
        } catch (e: IOException) {
            Log.w("UserData", "Could not read", e)
            UserState()
        } catch (e: JSONException) {
            // Keep the unreadable file aside instead of overwriting it.
            Log.w("UserData", "Damaged data file", e)
            file.baseFile.copyTo(File(file.baseFile.path + ".damaged"), overwrite = true)
            UserState()
        }
    }
}
