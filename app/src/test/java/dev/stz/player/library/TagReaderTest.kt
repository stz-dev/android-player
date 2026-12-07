package dev.stz.player.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class TagReaderTest {
    private fun bytes(build: ByteArrayOutputStream.() -> Unit) = ByteArrayOutputStream().apply(build).toByteArray()
    private fun ByteArrayOutputStream.text(value: String) = write(value.toByteArray(Charsets.UTF_8))
    private fun ByteArrayOutputStream.int32le(v: Int) = repeat(4) { write(v shr (8 * it)) }

    private fun block(type: Int, last: Boolean, body: ByteArray) = bytes {
        write(type or if (last) 0x80 else 0)
        write(body.size shr 16)
        write(body.size shr 8)
        write(body.size)
        write(body)
    }

    private fun streamInfo(rate: Int, bits: Int) = ByteArray(34).also {
        it[10] = (rate shr 12).toByte()
        it[11] = (rate shr 4).toByte()
        it[12] = (((rate and 0xF) shl 4) or (1 shl 1) or ((bits - 1) shr 4)).toByte()
        it[13] = (((bits - 1) and 0xF) shl 4).toByte()
    }

    private fun read(data: ByteArray) = TagReader.read(ByteArrayInputStream(data))

    @Test
    fun flacGivesBitDepthRateAndLyrics() {
        val comment = "LYRICS=[00:01.00]Первая\r\n[00:02.50]Вторая".toByteArray()
        val vorbis = bytes {
            int32le(0)
            int32le(1)
            int32le(comment.size)
            write(comment)
        }
        val file = bytes {
            text("fLaC")
            write(block(0, false, streamInfo(96000, 24)))
            write(block(4, true, vorbis))
        }
        assertEquals(TagInfo(24, 96000, "[00:01.00]Первая\n[00:02.50]Вторая"), read(file))
    }

    @Test
    fun mp3GivesUnsyncedLyricsFromId3() {
        val body = bytes {
            write(3)
            text("eng")
            write(0)
            text("Строка")
        }
        val frame = bytes {
            text("USLT")
            write(byteArrayOf(0, 0, 0, body.size.toByte(), 0, 0))
            write(body)
        }
        val file = bytes {
            text("ID3")
            write(byteArrayOf(3, 0, 0, 0, 0, 0, frame.size.toByte()))
            write(frame)
            write(byteArrayOf(-1, -5, 0, 0))
        }
        assertEquals("Строка", read(file).lyrics)
    }

    @Test
    fun brokenOrForeignInputGivesNothing() {
        assertEquals(TagInfo(), read(ByteArray(0)))
        assertEquals(TagInfo(), read("RIFFxxxxWAVE".toByteArray()))
        assertNull(read("ID3".toByteArray() + byteArrayOf(4, 0, 0, 127, 127, 127, 127)).lyrics)
    }
}
