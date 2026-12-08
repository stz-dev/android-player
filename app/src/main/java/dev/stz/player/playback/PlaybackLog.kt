package dev.stz.player.playback

import android.os.SystemClock
import java.util.Locale

/** The last things the player did, for the diagnostics report. Kept in memory only. */
object PlaybackLog {
    private const val LIMIT = 200
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun add(text: String) {
        // Seconds within the last quarter hour are enough to see the order and the gaps.
        val time = (SystemClock.elapsedRealtime() % 1_000_000) / 1000.0
        lines.addLast(String.format(Locale.ROOT, "%.3f %s", time, text))
        if (lines.size > LIMIT) lines.removeFirst()
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")
}
