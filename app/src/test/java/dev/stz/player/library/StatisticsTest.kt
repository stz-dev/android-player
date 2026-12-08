package dev.stz.player.library

import org.junit.Assert.assertEquals
import org.junit.Test

class StatisticsTest {
    @Test
    fun sharesAddUpAndSort() {
        val items = listOf("rock" to 10L, "pop" to 60L, "rock" to 30L, "" to 5L)
        assertEquals(
            listOf(Share("pop", 60, 0.6f), Share("rock", 40, 0.4f)),
            shares(items, 5, { it.first.ifEmpty { null } }, { it.second }),
        )
        assertEquals(emptyList<Share>(), shares(emptyList<String>(), 5, { it }, { 1 }))
    }

    @Test
    fun countsWhoMakesHalf() {
        assertEquals(1, halfOfTotal(listOf(1, 10, 1)))
        assertEquals(2, halfOfTotal(listOf(5, 5, 5, 5)))
        assertEquals(0, halfOfTotal(emptyList()))
    }

    @Test
    fun namesFormatsAndQuality() {
        assertEquals("MP3", formatName("audio/mpeg"))
        assertEquals("FLAC", formatName("audio/x-flac"))
        assertEquals("Без потерь", qualityName(true, 0))
        assertEquals("Высокое, от 256 кбит/с", qualityName(false, 320_000))
    }
}
