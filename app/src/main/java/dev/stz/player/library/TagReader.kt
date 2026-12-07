package dev.stz.player.library

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

data class TagInfo(val bitsPerSample: Int? = null, val sampleRateHz: Int? = null, val lyrics: String? = null)

/** Reads the little the system media index does not give: FLAC bit depth and embedded lyrics. */
object TagReader {
    private const val MAX_BLOCK = 4 * 1024 * 1024
    private val timestamp = Regex("""\[\d{1,3}:\d{2}([.:]\d{1,3})?]""")
    private val lrcHeader = Regex("""^\[(ar|ti|al|au|by|offset|length|re|ve):.*]$""", RegexOption.IGNORE_CASE)

    fun read(input: InputStream): TagInfo = try {
        parse(DataInputStream(input.buffered()))
    } catch (e: IOException) {
        TagInfo()
    }

    private fun parse(stream: DataInputStream): TagInfo {
        var magic = stream.bytes(4)
        var lyrics: String? = null
        if (magic[0] == 'I'.code.toByte() && magic[1] == 'D'.code.toByte() && magic[2] == '3'.code.toByte()) {
            val major = magic[3].toInt()
            val header = stream.bytes(6)
            val flags = header[1].toInt() and 0xFF
            val size = syncSafe(header, 2)
            if (size in 1..MAX_BLOCK) lyrics = id3Lyrics(stream.bytes(size), major, flags) else stream.skipFully(size)
            magic = try {
                stream.bytes(4)
            } catch (e: EOFException) {
                return TagInfo(lyrics = lyrics)
            }
        }
        if (String(magic, Charsets.ISO_8859_1) != "fLaC") return TagInfo(lyrics = lyrics)

        var bits: Int? = null
        var rate: Int? = null
        try {
            do {
                val header = stream.bytes(4)
                val last = header[0].toInt() and 0x80 != 0
                val type = header[0].toInt() and 0x7F
                val length = (u(header, 1) shl 16) or (u(header, 2) shl 8) or u(header, 3)
                when {
                    type == 0 && length >= 18 -> {
                        val info = stream.bytes(length)
                        rate = (u(info, 10) shl 12) or (u(info, 11) shl 4) or (u(info, 12) shr 4)
                        bits = (((u(info, 12) and 1) shl 4) or (u(info, 13) shr 4)) + 1
                    }
                    type == 4 && length <= MAX_BLOCK -> lyrics = vorbisLyrics(stream.bytes(length)) ?: lyrics
                    else -> stream.skipFully(length)
                }
            } while (!last)
        } catch (e: EOFException) {
            // A cut-off file still gives whatever was read before the end.
        }
        return TagInfo(bits, rate, lyrics)
    }

    private fun id3Lyrics(raw: ByteArray, major: Int, flags: Int): String? {
        if (major != 3 && major != 4) return null
        val tag = if (major == 3 && flags and 0x80 != 0) removeUnsync(raw) else raw
        var at = 0
        if (flags and 0x40 != 0 && tag.size >= 4) {
            at = if (major == 4) syncSafe(tag, 0) else int32(tag, 0) + 4
        }
        while (at >= 0 && at + 10 <= tag.size && tag[at] != 0.toByte()) {
            val id = String(tag, at, 4, Charsets.ISO_8859_1)
            val size = if (major == 4) syncSafe(tag, at + 4) else int32(tag, at + 4)
            if (size <= 0 || size > tag.size - at - 10) break
            if (id == "USLT") return uslt(tag.copyOfRange(at + 10, at + 10 + size))
            at += 10 + size
        }
        return null
    }

    /** Layout: encoding, 3-byte language, terminated description, text. */
    private fun uslt(frame: ByteArray): String? {
        if (frame.size < 5) return null
        val encoding = frame[0].toInt()
        val wide = encoding == 1 || encoding == 2
        val charset = when (encoding) {
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        var at = 4
        val step = if (wide) 2 else 1
        while (at + step <= frame.size) {
            val end = frame[at] == 0.toByte() && (!wide || frame[at + 1] == 0.toByte())
            at += step
            if (end) break
        }
        return clean(String(frame, at, frame.size - at, charset))
    }

    private fun vorbisLyrics(block: ByteArray): String? {
        var at = 0
        fun length(): Int {
            if (at + 4 > block.size) return -1
            val value = u(block, at) or (u(block, at + 1) shl 8) or (u(block, at + 2) shl 16) or (u(block, at + 3) shl 24)
            at += 4
            return value
        }
        val vendor = length()
        if (vendor < 0 || vendor > block.size - at) return null
        at += vendor
        val count = length()
        repeat(count.coerceAtLeast(0)) {
            val size = length()
            if (size < 0 || size > block.size - at) return null
            val comment = String(block, at, size, Charsets.UTF_8)
            at += size
            val key = comment.substringBefore('=').uppercase()
            if (key == "LYRICS" || key == "UNSYNCEDLYRICS") return clean(comment.substringAfter('='))
        }
        return null
    }

    private fun clean(text: String): String? = text
        .replace("\u0000", "")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .lines()
        .filterNot { lrcHeader.matches(it.trim()) }
        .joinToString("\n") { it.replace(timestamp, "").trim() }
        .trim()
        .ifEmpty { null }

    private fun removeUnsync(data: ByteArray): ByteArray {
        val out = ByteArray(data.size)
        var size = 0
        for (i in data.indices) {
            if (i > 0 && data[i] == 0.toByte() && data[i - 1] == 0xFF.toByte()) continue
            out[size++] = data[i]
        }
        return out.copyOf(size)
    }

    private fun u(data: ByteArray, at: Int) = data[at].toInt() and 0xFF

    private fun int32(data: ByteArray, at: Int) =
        (u(data, at) shl 24) or (u(data, at + 1) shl 16) or (u(data, at + 2) shl 8) or u(data, at + 3)

    private fun syncSafe(data: ByteArray, at: Int) =
        (u(data, at) shl 21) or (u(data, at + 1) shl 14) or (u(data, at + 2) shl 7) or u(data, at + 3)

    private fun DataInputStream.bytes(count: Int) = ByteArray(count).also { readFully(it) }

    private fun DataInputStream.skipFully(count: Int) {
        var left = count
        while (left > 0) {
            val skipped = skipBytes(left)
            if (skipped <= 0) throw EOFException()
            left -= skipped
        }
    }
}
