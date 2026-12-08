package dev.stz.player.playback

import androidx.media3.common.C
import java.nio.ByteBuffer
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

/**
 * Watches the first second of sound given to the output after it is emptied, to tell a start
 * that is fed twice from one that only sounds twice further down, in Android or the DAC.
 */
class FeedProbe {
    private var first = C.TIME_UNSET
    private var previous = 0L
    private var count = 0
    private var back = 0
    private var same = 0
    private var retry = false
    private var done = false
    private val seen = HashSet<Int>()

    fun restart() {
        first = C.TIME_UNSET
        count = 0
        back = 0
        same = 0
        retry = false
        done = false
        seen.clear()
    }

    /** Call before the output takes the buffer: taking it moves its position. */
    fun offer(buffer: ByteBuffer, timeUs: Long) {
        // A buffer that was not taken whole comes again; it is not a second copy.
        if (done || retry) return
        if (first == C.TIME_UNSET) {
            first = timeUs
            PlaybackLog.add("подача: первый кусок")
        } else if (timeUs <= previous) {
            back++
            PlaybackLog.add("подача: время назад на ${(previous - timeUs) / 1000} мс, от начала ${(timeUs - first) / 1000} мс")
        }
        previous = timeUs
        count++
        // Silence repeats by nature, so only sound is compared.
        if ((buffer.position() until buffer.limit()).any { buffer.get(it) != 0.toByte() } &&
            !seen.add(buffer.duplicate().hashCode())
        ) {
            same++
        }
        if (timeUs - first >= 1_000_000) {
            done = true
            PlaybackLog.add("подача за 1 с: кусков $count, назад $back, одинаковых $same")
        }
    }

    fun taken(whole: Boolean) {
        retry = !whole
    }
}
