package dev.stz.player.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import dev.stz.player.Accent
import dev.stz.player.ThemeMode
import dev.stz.player.library.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Hue and saturation of the most vivid colour of a cover. */
private data class Seed(val hue: Float, val saturation: Float)

private fun seedOf(bitmap: Bitmap): Seed? {
    // Palette cannot read pixels of a hardware bitmap.
    val readable = if (bitmap.config == Bitmap.Config.HARDWARE) {
        bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    } else {
        bitmap
    }
    val palette = Palette.from(readable).generate()
    val swatch = palette.vibrantSwatch ?: palette.lightVibrantSwatch ?: palette.dominantSwatch ?: return null
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(swatch.rgb, hsl)
    return Seed(hsl[0], hsl[1].coerceAtMost(0.75f))
}

private fun scheme(seed: Seed, dark: Boolean): ColorScheme {
    val h = seed.hue
    val s = seed.saturation
    // A grey cover stays grey instead of turning into an arbitrary colour.
    val tint = minOf(s, 0.14f)
    fun accent(saturation: Float, lightness: Float) = Color.hsl(h, saturation.coerceIn(0f, 1f), lightness)
    fun neutral(lightness: Float) = Color.hsl(h, tint, lightness)
    return if (dark) {
        darkColorScheme(
            primary = accent(s, 0.80f),
            onPrimary = accent(s, 0.16f),
            primaryContainer = accent(s * 0.6f, 0.30f),
            onPrimaryContainer = accent(s, 0.92f),
            secondary = accent(s * 0.4f, 0.78f),
            onSecondary = accent(s * 0.4f, 0.18f),
            secondaryContainer = accent(s * 0.35f, 0.27f),
            onSecondaryContainer = accent(s * 0.5f, 0.92f),
            background = neutral(0.07f),
            onBackground = neutral(0.92f),
            surface = neutral(0.07f),
            onSurface = neutral(0.92f),
            surfaceVariant = neutral(0.22f),
            onSurfaceVariant = neutral(0.76f),
            surfaceContainerLowest = neutral(0.05f),
            surfaceContainerLow = neutral(0.10f),
            surfaceContainer = neutral(0.12f),
            surfaceContainerHigh = neutral(0.16f),
            surfaceContainerHighest = neutral(0.21f),
            outline = neutral(0.55f),
            outlineVariant = neutral(0.28f),
        )
    } else {
        lightColorScheme(
            primary = accent(s, 0.36f),
            onPrimary = Color.White,
            primaryContainer = accent(s, 0.86f),
            onPrimaryContainer = accent(s, 0.14f),
            secondary = accent(s * 0.4f, 0.38f),
            onSecondary = Color.White,
            secondaryContainer = accent(s * 0.5f, 0.88f),
            onSecondaryContainer = accent(s * 0.5f, 0.16f),
            background = neutral(0.97f),
            onBackground = neutral(0.10f),
            surface = neutral(0.97f),
            onSurface = neutral(0.10f),
            surfaceVariant = neutral(0.88f),
            onSurfaceVariant = neutral(0.30f),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = neutral(0.95f),
            surfaceContainer = neutral(0.93f),
            surfaceContainerHigh = neutral(0.91f),
            surfaceContainerHighest = neutral(0.88f),
            outline = neutral(0.48f),
            outlineVariant = neutral(0.78f),
        )
    }
}

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
}

@Composable
fun AppTheme(accent: Accent, dark: Boolean, track: Track?, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val artworkSeed by produceState<Seed?>(null, track?.id) {
        value = track?.let { loadArtwork(context, it) }?.let { withContext(Dispatchers.Default) { seedOf(it) } }
    }
    val hue = accent.hue
    val target = when {
        hue != null -> scheme(Seed(hue, 0.6f), dark)
        accent == Accent.ARTWORK && artworkSeed != null -> scheme(artworkSeed!!, dark)
        dark -> dynamicDarkColorScheme(context)
        else -> dynamicLightColorScheme(context)
    }
    // The most visible colours glide when the track changes.
    val primary by animateColorAsState(target.primary, tween(600), label = "primary")
    val container by animateColorAsState(target.primaryContainer, tween(600), label = "container")
    val background by animateColorAsState(target.background, tween(600), label = "background")
    MaterialTheme(
        colorScheme = target.copy(primary = primary, primaryContainer = container, background = background),
        content = content,
    )
}
