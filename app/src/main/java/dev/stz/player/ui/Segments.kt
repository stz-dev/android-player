package dev.stz.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.key
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Material 3 grouped blocks: large corners around a group, small ones where blocks meet.

private const val OUTER = 24f
private const val INNER = 5f

/** The flat fill of a block over the blurred backdrop. */
@Composable
fun blockColor(): Color {
    val colors = MaterialTheme.colorScheme
    return if (colors.background.luminance() < 0.5f) {
        colors.surfaceContainerHigh.copy(alpha = 0.72f)
    } else {
        colors.surfaceContainerLowest.copy(alpha = 0.82f)
    }
}

/** Corners of a block, by which of its edges are on the outside of the group. */
@Composable
fun blockShape(top: Boolean, bottom: Boolean, left: Boolean = true, right: Boolean = true): Shape {
    val scale = LocalPrefs.current.corners / 100f
    fun corner(outer: Boolean) = ((if (outer) OUTER else INNER) * scale).dp
    return RoundedCornerShape(
        topStart = corner(top && left),
        topEnd = corner(top && right),
        bottomEnd = corner(bottom && right),
        bottomStart = corner(bottom && left),
    )
}

/** Block number [index] of [count] stacked in a list. */
fun Modifier.segment(index: Int, count: Int, onClick: (() -> Unit)? = null): Modifier = composed {
    val press = remember { MutableInteractionSource() }
    val outer = padding(horizontal = 16.dp, vertical = 1.5.dp).fillMaxWidth()
    // A block that can be pressed shrinks a little while held.
    val sized = if (onClick != null) outer.pressScale(press, 0.97f) else outer
    val base = sized
        .clip(blockShape(top = index == 0, bottom = index == count - 1))
        .background(blockColor())
    if (onClick != null) base.clickable(press, LocalIndication.current, onClick = onClick) else base
}

/** Adds the rows to a list as one connected group. */
fun LazyListScope.group(vararg rows: (@Composable ColumnScope.() -> Unit)?) {
    val shown = rows.filterNotNull()
    shown.forEachIndexed { index, row ->
        item { Column(Modifier.segment(index, shown.size).padding(vertical = 6.dp), content = row) }
    }
}

/** Icon, title, explanation and an arrow: a row that opens something. */
@Composable
fun BlockRow(
    title: String,
    subtitle: String?,
    modifier: Modifier,
    leading: (@Composable () -> Unit)? = null,
    titleColor: Color = Color.Unspecified,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        leading?.invoke()
        Column(Modifier.weight(1f).padding(horizontal = if (leading != null) 16.dp else 0.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = titleColor)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun LinkIcon(icon: ImageVector) = Icon(icon, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Chevron() = Icon(
    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
    null,
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Small coloured heading above a group. */
@Composable
fun GroupTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = 32.dp, end = 24.dp, top = 20.dp, bottom = 10.dp),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** One button of a [SegmentedButtons] row. */
/** [iconSize] evens out icons whose drawing is smaller than the others. */
class SegmentItem(
    val icon: ImageVector,
    val label: String,
    val on: Boolean = false,
    val iconSize: Dp = 24.dp,
    val onClick: () -> Unit,
)

/**
 * Icon buttons that form one group but stay separate: each is fully rounded on the outside of
 * the group and less rounded where it meets its neighbour, with a small gap between them.
 * Flat, without shadows. A button that is on is filled with the accent.
 */
@Composable
fun SegmentedButtons(items: List<SegmentItem>, modifier: Modifier = Modifier, itemWidth: Dp = 48.dp, height: Dp = 52.dp) {
    val scale = (LocalPrefs.current.corners / 100f).coerceAtMost(1f)
    val outer = height / 2 * scale
    val inner = 10.dp * scale
    val colors = MaterialTheme.colorScheme
    val tap = rememberTap()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { index, item ->
            key(item.label) {
                val press = remember { MutableInteractionSource() }
                val start = if (index == 0) outer else inner
                val end = if (index == items.lastIndex) outer else inner
                val shape = RoundedCornerShape(topStart = start, bottomStart = start, topEnd = end, bottomEnd = end)
                Box(
                    Modifier
                        .size(itemWidth, height)
                        .pressScale(press, 0.9f)
                        .clip(shape)
                        .background(if (item.on) colors.primary else blockColor())
                        .clickable(press, LocalIndication.current, onClick = tap(item.onClick)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(item.icon, item.label, Modifier.size(item.iconSize), tint = if (item.on) colors.onPrimary else colors.onSurface)
                }
            }
        }
    }
}
