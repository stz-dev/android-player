package dev.stz.player.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.ExperimentalHazeApi
import androidx.compose.ui.graphics.luminance
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

val LocalBlur = staticCompositionLocalOf { 28 }

/** Real backdrop blur of whatever is registered in [state]. */
@OptIn(ExperimentalHazeApi::class)
fun Modifier.frosted(state: HazeState, density: Float = 0.55f): Modifier = composed {
    val color = MaterialTheme.colorScheme.surfaceContainer
    val blur = LocalBlur.current
    hazeEffect(state) {
        blurRadius = blur.dp
        backgroundColor = color
        // Without blur the panel has to be almost opaque to stay readable.
        tints = listOf(HazeTint(color.copy(alpha = if (blur == 0) 0.96f else density)))
        noiseFactor = 0.08f
        inputScale = HazeInputScale.Fixed(0.5f)
    }
}

/** Flat translucent pane that casts a shadow; used for cards on the blurred backdrop. */
fun Modifier.glassPane(radius: Int = 28, shadow: Boolean = true): Modifier = composed {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val corner = (radius * LocalPrefs.current.corners / 100f).dp
    val base = if (shadow) softShadow(corner, alpha = if (dark) 0.36f else 0.14f) else this
    val fill = if (dark) {
        colors.surfaceContainerHigh.copy(alpha = 0.64f)
    } else {
        colors.surfaceContainerLowest.copy(alpha = 0.74f)
    }
    base.clip(RoundedCornerShape(corner)).background(fill)
}

/** One dialog at a time, drawn inside the window so that it can blur what is behind it. */
class Overlay {
    // The content outlives closing, so the panel does not empty while it animates away.
    var content by mutableStateOf<(@Composable ColumnScope.() -> Unit)?>(null)
        private set
    var visible by mutableStateOf(false)
        private set

    fun show(dialog: @Composable ColumnScope.() -> Unit) {
        content = dialog
        visible = true
    }

    fun close() {
        visible = false
    }
}

val LocalOverlay = staticCompositionLocalOf<Overlay> { error("No overlay") }

@Composable
fun OverlayHost(overlay: Overlay, haze: HazeState) {
    val dialog = overlay.content
    AnimatedVisibility(overlay.visible, enter = fadeIn(tween(200)), exit = fadeOut(tween(220))) {
        BackHandler(overlay.visible) { overlay.close() }
        val noRipple = remember { MutableInteractionSource() }
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(noRipple, null) { overlay.close() }
                .navigationBarsPadding()
                .statusBarsPadding()
                .imePadding()
                .padding(12.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                Column(
                    Modifier
                        .animateEnterExit(
                            enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it / 2 },
                            exit = slideOutVertically(tween(220)) { it / 2 },
                        )
                        .fillMaxWidth()
                        .heightIn(max = 560.dp)
                        .softShadow(32.dp, blur = 28.dp, offsetY = 10.dp, alpha = 0.4f)
                        .clip(RoundedCornerShape(32.dp))
                        .frosted(haze, density = 0.74f)
                        // Swallows taps so that they do not reach the scrim.
                        .clickable(remember { MutableInteractionSource() }, null) {}
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 20.dp),
                ) {
                    dialog?.invoke(this)
                }
            }
        }
    }
}

/** A list under a large title; a frosted bar takes over once the title scrolls away. */
@Composable
fun GlassScreen(
    title: String,
    padding: PaddingValues,
    onBack: (() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val haze = rememberHazeState()
    val list = rememberLazyListState()
    val collapsed by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().hazeSource(haze), state = list, contentPadding = padding) {
            // The back bar floats above the list, which leaves room for it.
            if (onBack == null) item { ScreenTitle(title) } else item { Spacer(Modifier.statusBarsPadding().height(80.dp)) }
            content()
        }
        if (onBack == null) {
            AnimatedVisibility(collapsed, enter = fadeIn(), exit = fadeOut()) {
                Row(Modifier.fillMaxWidth().frosted(haze).statusBarsPadding().padding(horizontal = 24.dp, vertical = 14.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                }
            }
        } else {
            val bar = if (collapsed) Modifier.frosted(haze) else Modifier
            Row(
                Modifier.fillMaxWidth().then(bar).statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalIconButton(onBack, Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад")
                }
                Text(
                    title,
                    Modifier.padding(start = 16.dp),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun ScreenTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = 24.dp, end = 24.dp, top = 48.dp, bottom = 20.dp),
        style = MaterialTheme.typography.displaySmall,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(text, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), style = MaterialTheme.typography.titleLarge)
}
