package dev.stz.player.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A handle at the right edge for long lists. While it is dragged, a bubble shows where one
 * is: the letter, the month or the length, depending on the sorting.
 */
@Composable
fun FastScroller(
    state: LazyGridState,
    /** Grid items above the first entry of the list. */
    header: Int,
    count: Int,
    label: (Int) -> String,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var drag by remember { mutableStateOf<Float?>(null) }
    var height by remember { mutableIntStateOf(0) }
    val last = (count - 1).coerceAtLeast(1)
    val position by remember(state, header, last) {
        derivedStateOf { drag ?: ((state.firstVisibleItemIndex - header).toFloat() / last).coerceIn(0f, 1f) }
    }
    fun thumbTop(thumb: Int) = (position * (height - thumb)).roundToInt()

    Box(modifier.fillMaxSize().onSizeChanged { height = it.height }) {
        // Only this narrow strip takes touches; the rest of the box lets them through.
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .width(24.dp)
                .pointerInput(header, last) {
                    fun move(y: Float) {
                        val to = (y / size.height).coerceIn(0f, 1f)
                        drag = to
                        scope.launch { state.scrollToItem(header + (to * last).roundToInt()) }
                    }
                    detectVerticalDragGestures(
                        onDragStart = { move(it.y) },
                        onDragEnd = { drag = null },
                        onDragCancel = { drag = null },
                    ) { change, _ -> move(change.position.y) }
                },
        ) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(0, thumbTop(48.dp.roundToPx())) }
                    .width(if (drag != null) 8.dp else 5.dp)
                    .height(48.dp)
                    .background(
                        MaterialTheme.colorScheme.primary.copy(alpha = if (drag != null) 1f else 0.6f),
                        CircleShape,
                    ),
            )
        }
        drag?.let { at ->
            Text(
                label((at * last).roundToInt().coerceIn(0, count - 1)),
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 40.dp)
                    .offset { IntOffset(0, thumbTop(48.dp.roundToPx())) }
                    .softShadow(20.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(20.dp))
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}

/** Appears when the playing track is in the list but scrolled out of sight. */
@Composable
fun BoxScope.JumpToCurrent(state: LazyGridState, header: Int, index: Int, key: Any?, placement: Modifier) {
    val scope = rememberCoroutineScope()
    val away by remember(state, key) {
        derivedStateOf { state.layoutInfo.visibleItemsInfo.none { it.key == key } }
    }
    AnimatedVisibility(
        index >= 0 && away,
        Modifier.align(Alignment.BottomEnd).then(placement),
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
    ) {
        SmallFloatingActionButton({ scope.launch { state.animateScrollToItem(header + index.coerceAtLeast(0)) } }) {
            Icon(Icons.Rounded.MyLocation, "К играющему треку")
        }
    }
}
