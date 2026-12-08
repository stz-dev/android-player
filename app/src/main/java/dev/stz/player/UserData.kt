package dev.stz.player

import java.time.LocalDate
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
import java.util.concurrent.Executors

data class Playlist(val id: Long, val name: String, val trackIds: List<Long>)

data class PlayStat(val plays: Int = 0, val listenedMs: Long = 0)

data class UserState(
    val favorites: Set<Long> = emptySet(),
    val playlists: List<Playlist> = emptyList(),
    val stats: Map<Long, PlayStat> = emptyMap(),
    /** Milliseconds listened per day, counted from the epoch. */
    val days: Map<Long, Long> = emptyMap(),
)

/** Favourites, playlists and listening statistics, kept in one JSON file. Main thread only. */
class UserData(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "userdata.json"))
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<UserState> = _flow.asStateFlow()
    private var dirty = false
    // Listening counted since the last save; published in batches to spare the UI.
    private val pending = HashMap<Long, PlayStat>()
    private val pendingDays = HashMap<Long, Long>()
    private val writer = Executors.newSingleThreadExecutor()

    fun toggleFavorite(trackId: Long) = change {
        copy(favorites = if (trackId in favorites) favorites - trackId else favorites + trackId)
    }

    fun setFavorite(trackIds: List<Long>, favorite: Boolean) = change {
        copy(favorites = if (favorite) favorites + trackIds else favorites - trackIds.toSet())
    }

    fun createPlaylist(name: String, trackIds: List<Long> = emptyList()) = change {
        copy(playlists = playlists + Playlist(System.currentTimeMillis(), name, trackIds))
    }

    fun deletePlaylist(id: Long) = change { copy(playlists = playlists.filterNot { it.id == id }) }

    fun renamePlaylist(id: Long, name: String) = editPlaylist(id) { copy(name = name) }

    fun addToPlaylist(id: Long, added: List<Long>) = editPlaylist(id) {
        copy(trackIds = (trackIds + added).distinct())
    }

    fun removeFromPlaylist(id: Long, removed: List<Long>) = editPlaylist(id) {
        copy(trackIds = trackIds - removed.toSet())
    }

    private fun editPlaylist(id: Long, edit: Playlist.() -> Playlist) = change {
        copy(playlists = playlists.map { if (it.id == id) it.edit() else it })
    }

    /** Counted often during playback, so it only becomes visible and stored on [save]. */
    fun addListening(trackId: Long, ms: Long, countPlay: Boolean) {
        val old = pending[trackId] ?: PlayStat()
        pending[trackId] = PlayStat(old.plays + if (countPlay) 1 else 0, old.listenedMs + ms)
        val today = LocalDate.now().toEpochDay()
        pendingDays[today] = (pendingDays[today] ?: 0) + ms
    }

    fun clearStats() {
        pending.clear()
        pendingDays.clear()
        change { copy(stats = emptyMap(), days = emptyMap()) }
    }

    private fun publishPending() {
        if (pending.isEmpty()) return
        val state = _flow.value
        val stats = HashMap(state.stats)
        pending.forEach { (id, added) ->
            val old = stats[id] ?: PlayStat()
            stats[id] = PlayStat(old.plays + added.plays, old.listenedMs + added.listenedMs)
        }
        pending.clear()
        val days = HashMap(state.days)
        pendingDays.forEach { (day, ms) -> days[day] = (days[day] ?: 0) + ms }
        pendingDays.clear()
        _flow.value = state.copy(stats = stats, days = days)
        dirty = true
    }

    private fun change(edit: UserState.() -> UserState) {
        _flow.value = _flow.value.edit()
        dirty = true
        save()
    }

    fun save() {
        publishPending()
        if (!dirty) return
        dirty = false
        val state = _flow.value
        writer.execute { write(state) }
    }

    private fun write(state: UserState) {
        val json = JSONObject()
            .put("favorites", JSONArray(state.favorites.toList()))
            .put("playlists", JSONArray(state.playlists.map {
                JSONObject().put("id", it.id).put("name", it.name).put("tracks", JSONArray(it.trackIds))
            }))
            .put("stats", JSONArray(state.stats.map { (id, stat) ->
                JSONObject().put("id", id).put("plays", stat.plays).put("ms", stat.listenedMs)
            }))
            .put("days", JSONArray(state.days.map { (day, ms) -> JSONObject().put("day", day).put("ms", ms) }))
        try {
            val out = file.startWrite()
            try {
                out.write(json.toString().toByteArray())
                file.finishWrite(out)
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
                // Absent in data written by earlier builds.
                days = json.optJSONArray("days")?.objects()?.associate { it.getLong("day") to it.getLong("ms") }
                    .orEmpty(),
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
