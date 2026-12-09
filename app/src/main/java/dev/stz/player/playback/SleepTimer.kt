package dev.stz.player.playback

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pauses the music after a while or at the end of the song. Set from the player screen,
 * carried out by the playback service, so it works with the app closed.
 */
object SleepTimer {
    sealed interface Plan {
        /** Pause when the clock (elapsedRealtime) reaches [atMs]. */
        data class At(val atMs: Long) : Plan

        /** Pause when the song that plays now ends. */
        data object EndOfSong : Plan
    }

    /** The interval chosen last time, offered again. */
    var lastMinutes = 30

    private val _plan = MutableStateFlow<Plan?>(null)
    val plan: StateFlow<Plan?> = _plan.asStateFlow()

    fun inMinutes(minutes: Int) {
        _plan.value = Plan.At(SystemClock.elapsedRealtime() + minutes * 60_000L)
        PlaybackLog.add("таймер сна: через $minutes мин")
    }

    fun atEndOfSong() {
        _plan.value = Plan.EndOfSong
        PlaybackLog.add("таймер сна: в конце песни")
    }

    fun cancel() {
        if (_plan.value != null) PlaybackLog.add("таймер сна выключен")
        _plan.value = null
    }

    /** Called by the service once it has paused. */
    internal fun done() {
        _plan.value = null
    }

    /** Minutes left, rounded up; null when the timer waits for the end of the song or is off. */
    fun minutesLeft(plan: Plan?): Int? = (plan as? Plan.At)
        ?.let { ((it.atMs - SystemClock.elapsedRealtime()).coerceAtLeast(0) + 59_999) / 60_000 }
        ?.toInt()
}
