package dev.stz.player.library

data class LyricLine(val timeMs: Long, val text: String)

/** Either timed lines that can follow the song, or plain text. */
data class Lyrics(val lines: List<LyricLine> = emptyList(), val plain: String? = null) {
    val synced: Boolean get() = lines.isNotEmpty()
}

private val stamp = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
private val wordStamp = Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")
private val header = Regex("""^\[(ar|ti|al|au|by|offset|length|re|ve|tool):(.*)]$""", RegexOption.IGNORE_CASE)

/** Understands LRC ("[01:02.30]text", several stamps per line, offset) and ordinary text. */
fun parseLyrics(raw: String?): Lyrics? {
    if (raw.isNullOrBlank()) return null
    var offset = 0L
    val timed = mutableListOf<LyricLine>()
    val plain = mutableListOf<String>()
    for (line in raw.lineSequence()) {
        var rest = line.trim()
        val tag = header.matchEntire(rest)
        if (tag != null) {
            if (tag.groupValues[1].equals("offset", true)) offset = tag.groupValues[2].trim().toLongOrNull() ?: 0
            continue
        }
        val times = mutableListOf<Long>()
        while (true) {
            val found = stamp.matchAt(rest, 0) ?: break
            val (minutes, seconds, fraction) = found.destructured
            times += minutes.toLong() * 60_000 + seconds.toLong() * 1000 + fraction.padEnd(3, '0').toLong()
            rest = rest.substring(found.range.last + 1).trimStart()
        }
        val text = rest.replace(wordStamp, "").trim()
        times.forEach { timed += LyricLine(it, text) }
        plain += text
    }
    // A single stamp is more likely a stray mark than a timed song.
    if (timed.size > 1) {
        // A positive offset means the words should appear earlier.
        return Lyrics(lines = timed.map { it.copy(timeMs = (it.timeMs - offset).coerceAtLeast(0)) }.sortedBy { it.timeMs })
    }
    val text = plain.joinToString("\n").trim()
    return if (text.isEmpty()) null else Lyrics(plain = text)
}

/** Index of the line being sung at [positionMs], or -1 before the first one. */
fun activeLine(lines: List<LyricLine>, positionMs: Long): Int {
    var low = 0
    var high = lines.size - 1
    var found = -1
    while (low <= high) {
        val middle = (low + high) / 2
        if (lines[middle].timeMs <= positionMs) {
            found = middle
            low = middle + 1
        } else {
            high = middle - 1
        }
    }
    return found
}
