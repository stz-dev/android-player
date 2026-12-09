package dev.stz.player.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.launch
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.FilledIconButton as M3FilledIconButton
import androidx.compose.material3.FilledTonalButton as M3FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton as M3FilledTonalIconButton
import androidx.compose.material3.IconButton as M3IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedButton as M3OutlinedButton

// Pressing anything in the app looks the same: it shrinks a little and fills softly with the
// accent colour while the finger holds it. Android's grey ripple is switched off in the theme.

/** How much a pressed element shrinks. */
private const val PRESSED_SCALE = 0.96f

/** The soft accent fill over whatever is pressed; drawn inside the element's own clip. */
class PressTint(private val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource, color)

    override fun equals(other: Any?) = other is PressTint && other.color == color

    override fun hashCode() = color.hashCode()

    private class Node(private val source: InteractionSource, private val color: Color) :
        Modifier.Node(), DrawModifierNode {
        private val amount = Animatable(0f)

        override fun onAttach() {
            coroutineScope.launch {
                var held = 0
                source.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> held++
                        is PressInteraction.Release, is PressInteraction.Cancel -> held = (held - 1).coerceAtLeast(0)
                        else -> return@collect
                    }
                    val target = if (held > 0) 1f else 0f
                    launch {
                        amount.animateTo(target, tween(if (target > 0f) 90 else 260)) { invalidateDraw() }
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            val shown = amount.value
            if (shown > 0f) drawRect(color.copy(alpha = 0.16f * shown))
        }
    }
}

/** Shrinks the element while [source] reports a press. Put it before the clip and the fill. */
@Composable
fun Modifier.pressScale(source: InteractionSource, pressed: Float = PRESSED_SCALE): Modifier {
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) pressed else 1f, tween(if (down) 90 else 260), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

// Material buttons with the app's press: these names win over Material's in this package,
// because the screens do not import Material's buttons by name.

@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    M3IconButton(onClick, modifier.pressScale(source, 0.86f), enabled, interactionSource = source, content = content)
}

@Composable
fun FilledIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = IconButtonDefaults.filledShape,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    M3FilledIconButton(onClick, modifier.pressScale(source, 0.92f), enabled, shape, interactionSource = source, content = content)
}

@Composable
fun FilledTonalIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = IconButtonDefaults.filledShape,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    M3FilledTonalIconButton(onClick, modifier.pressScale(source, 0.92f), enabled, shape, interactionSource = source, content = content)
}

@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    M3Button(onClick, modifier.pressScale(source), enabled, interactionSource = source, content = content)
}

@Composable
fun FilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    M3FilledTonalButton(onClick, modifier.pressScale(source), enabled, interactionSource = source, content = content)
}

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    M3OutlinedButton(onClick, modifier.pressScale(source), enabled, interactionSource = source, content = content)
}
