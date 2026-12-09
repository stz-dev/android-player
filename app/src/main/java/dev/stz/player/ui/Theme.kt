package dev.stz.player.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.foundation.LocalIndication
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.stz.player.Prefs
import dev.stz.player.Size
import android.graphics.Bitmap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.lerp
import kotlinx.coroutines.delay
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
    val r = roles(seed.hue, seed.saturation, dark)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = Color(r.primary),
        onPrimary = Color(r.onPrimary),
        primaryContainer = Color(r.primaryContainer),
        onPrimaryContainer = Color(r.onPrimaryContainer),
        secondary = Color(r.secondary),
        onSecondary = Color(r.onSecondary),
        secondaryContainer = Color(r.secondaryContainer),
        onSecondaryContainer = Color(r.onSecondaryContainer),
        tertiary = Color(r.primary),
        onTertiary = Color(r.onPrimary),
        surfaceTint = Color(r.primary),
        background = Color(r.background),
        onBackground = Color(r.onSurface),
        surface = Color(r.background),
        onSurface = Color(r.onSurface),
        surfaceVariant = Color(r.surfaceVariant),
        onSurfaceVariant = Color(r.onSurfaceVariant),
        surfaceContainerLowest = Color(r.containerLowest),
        surfaceContainerLow = Color(r.containerLow),
        surfaceContainer = Color(r.container),
        surfaceContainerHigh = Color(r.containerHigh),
        surfaceContainerHighest = Color(r.containerHighest),
        outline = Color(r.outline),
        outlineVariant = Color(r.outlineVariant),
    )
}

private fun mix(from: ColorScheme, to: ColorScheme, t: Float): ColorScheme {
    fun blend(role: ColorScheme.() -> Color) = lerp(from.role(), to.role(), t)
    return to.copy(
        primary = blend { primary },
        onPrimary = blend { onPrimary },
        primaryContainer = blend { primaryContainer },
        onPrimaryContainer = blend { onPrimaryContainer },
        secondary = blend { secondary },
        secondaryContainer = blend { secondaryContainer },
        onSecondaryContainer = blend { onSecondaryContainer },
        background = blend { background },
        onBackground = blend { onBackground },
        surface = blend { surface },
        onSurface = blend { onSurface },
        onSurfaceVariant = blend { onSurfaceVariant },
        surfaceContainer = blend { surfaceContainer },
        surfaceContainerHigh = blend { surfaceContainerHigh },
        surfaceContainerHighest = blend { surfaceContainerHighest },
    )
}

/**
 * Moves to the new colours in a few steps. A new colour scheme redraws the whole app,
 * so animating it on every frame would cost far more than it shows.
 */
@Composable
private fun glide(target: ColorScheme): ColorScheme {
    var shown by remember { mutableStateOf(target) }
    LaunchedEffect(target) {
        val from = shown
        if (from === target) return@LaunchedEffect
        // Each step redraws the app: wait until the cover has finished moving.
        delay(360)
        for (step in 1..COLOR_STEPS) {
            delay(40)
            shown = mix(from, target, step / COLOR_STEPS.toFloat())
        }
    }
    return shown
}

private const val COLOR_STEPS = 8

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
}

/** Look settings for whoever draws with them. */
val LocalPrefs = compositionLocalOf { Prefs() }

/** Pure black screen with barely lifted panels, so an AMOLED display stays dark. */
private fun black(scheme: ColorScheme) = scheme.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF080808),
    surfaceContainer = Color(0xFF0D0D0D),
    surfaceContainerHigh = Color(0xFF161616),
    surfaceContainerHighest = Color(0xFF202020),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTheme(prefs: Prefs, dark: Boolean, track: Track?, content: @Composable () -> Unit) {
    val accent = prefs.accent
    val context = LocalContext.current
    val artworkSeed by produceState<Seed?>(null, track?.id, accent) {
        value = if (accent != Accent.ARTWORK) {
            null
        } else {
            track?.let { loadArtwork(context, it) }?.let { withContext(Dispatchers.Default) { seedOf(it) } }
        }
    }
    val hue = if (accent == Accent.CUSTOM) prefs.customHue.toFloat() else accent.hue
    val seed = hue?.let { Seed(it, 0.6f) } ?: artworkSeed
    val target = remember(seed, dark, prefs.amoled, context) {
        val colors = when {
            seed != null -> scheme(seed, dark)
            dark -> dynamicDarkColorScheme(context)
            else -> dynamicLightColorScheme(context)
        }
        if (dark && prefs.amoled) black(colors) else colors
    }
    val density = LocalDensity.current
    val text = when (prefs.textSize) {
        Size.SMALL -> 0.9f
        Size.NORMAL -> 1f
        Size.LARGE -> 1.15f
    }
    CompositionLocalProvider(
        LocalPrefs provides prefs,
        LocalDensity provides Density(density.density, density.fontScale * text),
    ) {
        val colors = glide(target)
        MaterialTheme(colorScheme = colors) {
            // The app's own press everywhere: no grey ripple, a soft accent fill instead.
            val tint = remember(colors.primary) { PressTint(colors.primary) }
            CompositionLocalProvider(
                LocalIndication provides tint,
                LocalRippleConfiguration provides null,
                content = content,
            )
        }
    }
}
