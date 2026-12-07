package dev.stz.player.ui

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

// No Android or Compose here, so that readability is checked by a plain unit test.

/**
 * A colour of a given perceived lightness ("tone", CIE L*, 0..100). HSL lightness is not
 * that: yellow and blue of one HSL lightness differ so much that text disappears on some
 * covers. With tones the contrast between two roles is the same for every hue.
 */
fun toneColor(hue: Float, saturation: Float, tone: Float): Int {
    val target = if (tone > 8f) ((tone + 16f) / 116f).pow(3) else tone / 903.3f
    var low = 0f
    var high = 1f
    repeat(20) {
        val middle = (low + high) / 2
        if (luminance(hsl(hue, saturation, middle)) < target) low = middle else high = middle
    }
    return hsl(hue, saturation, (low + high) / 2)
}

private fun hsl(hue: Float, saturation: Float, lightness: Float): Int {
    val half = (1f - abs(2f * lightness - 1f)) * saturation / 2
    fun channel(n: Int): Int {
        val k = (n + hue / 30f) % 12f
        val value = lightness - half * maxOf(-1f, minOf(k - 3f, 9f - k, 1f))
        return (value * 255f).roundToInt().coerceIn(0, 255)
    }
    return (0xFF shl 24) or (channel(0) shl 16) or (channel(8) shl 8) or channel(4)
}

private fun luminance(color: Int): Float {
    fun linear(shift: Int): Float {
        val c = ((color shr shift) and 0xFF) / 255f
        return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }
    return 0.2126f * linear(16) + 0.7152f * linear(8) + 0.0722f * linear(0)
}

/** WCAG contrast ratio: 4.5 is needed for text, 3 for icons and lines. */
fun contrast(first: Int, second: Int): Float {
    val a = luminance(first)
    val b = luminance(second)
    return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
}

data class Roles(
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondary: Int,
    val onSecondary: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val background: Int,
    val onSurface: Int,
    val surfaceVariant: Int,
    val onSurfaceVariant: Int,
    val containerLowest: Int,
    val containerLow: Int,
    val container: Int,
    val containerHigh: Int,
    val containerHighest: Int,
    val outline: Int,
    val outlineVariant: Int,
)

fun roles(hue: Float, saturation: Float, dark: Boolean): Roles {
    val s = saturation.coerceIn(0f, 1f)
    // A grey cover stays grey instead of turning into an arbitrary colour.
    val tint = minOf(s, 0.16f)
    fun accent(strength: Float, tone: Float) = toneColor(hue, s * strength, tone)
    fun neutral(tone: Float) = toneColor(hue, tint, tone)
    fun pick(inDark: Float, inLight: Float) = if (dark) inDark else inLight
    return Roles(
        primary = accent(1f, pick(80f, 40f)),
        onPrimary = accent(1f, pick(18f, 100f)),
        primaryContainer = accent(0.8f, pick(32f, 88f)),
        onPrimaryContainer = accent(1f, pick(92f, 12f)),
        secondary = accent(0.45f, pick(80f, 40f)),
        onSecondary = accent(0.45f, pick(20f, 100f)),
        secondaryContainer = accent(0.5f, pick(30f, 88f)),
        onSecondaryContainer = accent(0.5f, pick(92f, 14f)),
        background = neutral(pick(6f, 97f)),
        onSurface = neutral(pick(92f, 10f)),
        surfaceVariant = neutral(pick(24f, 88f)),
        onSurfaceVariant = neutral(pick(80f, 30f)),
        containerLowest = neutral(pick(4f, 100f)),
        containerLow = neutral(pick(10f, 95f)),
        container = neutral(pick(12f, 93f)),
        containerHigh = neutral(pick(17f, 91f)),
        containerHighest = neutral(pick(22f, 88f)),
        outline = neutral(pick(60f, 50f)),
        outlineVariant = neutral(pick(30f, 80f)),
    )
}

/** How strongly the blurred cover is covered at the top and at the bottom of the screen. */
fun backdropDim(dark: Boolean, player: Boolean): Pair<Float, Float> = when {
    player && dark -> 0.68f to 0.88f
    player -> 0.76f to 0.90f
    dark -> 0.80f to 0.86f
    else -> 0.85f to 0.90f
}
