package dev.stz.player.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class TonesTest {
    private fun forEveryCover(check: (name: String, dark: Boolean, roles: Roles) -> Unit) {
        for (hue in 0 until 360 step 5) {
            for (saturation in listOf(0f, 0.3f, 0.6f, 0.75f, 1f)) {
                for (dark in listOf(true, false)) {
                    check("hue $hue, saturation $saturation, dark $dark", dark, roles(hue.toFloat(), saturation, dark))
                }
            }
        }
    }

    private fun need(minimum: Float, front: Int, back: Int, what: String) {
        val ratio = contrast(front, back)
        assertTrue("$what: $ratio < $minimum", ratio >= minimum)
    }

    @Test
    fun textAndButtonsAreReadableOnEveryColour() = forEveryCover { name, _, r ->
        need(4.5f, r.onPrimary, r.primary, "$name, filled button")
        need(4.5f, r.onPrimaryContainer, r.primaryContainer, "$name, primary container")
        need(4.5f, r.onSecondary, r.secondary, "$name, secondary")
        need(4.5f, r.onSecondaryContainer, r.secondaryContainer, "$name, tonal button and chip")
        for (surface in listOf(r.background, r.containerLow, r.container, r.containerHigh, r.containerHighest)) {
            need(4.5f, r.onSurface, surface, "$name, text")
            need(4.5f, r.onSurfaceVariant, surface, "$name, secondary text")
        }
        need(4.5f, r.primary, r.background, "$name, accent text")
        need(4.5f, r.primary, r.containerHigh, "$name, accent text on a card")
        need(4.5f, r.secondary, r.container, "$name, navigation label")
        need(3f, r.outline, r.background, "$name, outline")
    }

    @Test
    fun textStaysReadableOverAnyCover() = forEveryCover { name, dark, r ->
        // The hardest cover: white behind the dark theme, black behind the light one.
        val cover = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        for (player in listOf(true, false)) {
            val (top, bottom) = backdropDim(dark, player)
            need(4.5f, r.onSurface, mix(r.background, cover, top), "$name, top, player $player")
            need(4.5f, r.onSurface, mix(r.background, cover, bottom), "$name, bottom, player $player")
            need(3f, r.primary, mix(r.background, cover, bottom), "$name, icons, player $player")
        }
    }

    private fun mix(over: Int, under: Int, alpha: Float): Int {
        fun channel(shift: Int) =
            (((over shr shift) and 0xFF) * alpha + ((under shr shift) and 0xFF) * (1 - alpha)).roundToInt()
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
}
