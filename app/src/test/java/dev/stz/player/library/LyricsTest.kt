package dev.stz.player.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsTest {
    @Test
    fun readsStampsRepeatsAndOffset() {
        val lyrics = parseLyrics("[ar:Кто-то]\n[offset:500]\n[00:12.5]Припев\n[00:01.00][01:00.250]<00:01.00>Дважды\n[00:03]")!!
        assertEquals(
            listOf(
                LyricLine(500, "Дважды"),
                LyricLine(2500, ""),
                LyricLine(12000, "Припев"),
                LyricLine(59750, "Дважды"),
            ),
            lyrics.lines,
        )
    }

    @Test
    fun textWithoutStampsStaysPlain() {
        assertEquals(Lyrics(plain = "Раз\n[Припев]\nДва"), parseLyrics("Раз\n[Припев]\nДва"))
        assertNull(parseLyrics("  "))
        assertNull(parseLyrics(null))
    }

    @Test
    fun findsTheLineBeingSung() {
        val lines = listOf(LyricLine(1000, "a"), LyricLine(2000, "b"), LyricLine(3000, "c"))
        assertEquals(-1, activeLine(lines, 999))
        assertEquals(0, activeLine(lines, 1000))
        assertEquals(1, activeLine(lines, 2999))
        assertEquals(2, activeLine(lines, 90_000))
    }
}
