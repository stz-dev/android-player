package dev.stz.player.playback

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow

sealed interface Sleep {
    data class At(val deadlineMs: Long) : Sleep
    data object EndOfTrack : Sleep
}

/** Set by the UI, carried out by the playback service in the same process. */
object SleepTimer {
    val flow = MutableStateFlow<Sleep?>(null)

    fun inMinutes(minutes: Int) {
        flow.value = Sleep.At(SystemClock.elapsedRealtime() + minutes * 60_000L)
    }
}
