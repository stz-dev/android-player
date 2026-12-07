package dev.stz.player.ui

import android.graphics.Paint
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Depth here means shadows only: surfaces stay flat, without sheen, glow or lit rims.

/**
 * Two layers, as real shadows have: a tight one at the edge and a wide soft one. Drawn only
 * outside the shape, so translucent panes do not turn grey inside.
 */
fun Modifier.softShadow(
    corner: Dp,
    blur: Dp = 16.dp,
    offsetY: Dp = 6.dp,
    alpha: Float = 0.28f,
): Modifier = drawWithCache {
    val radius = minOf(corner.toPx(), size.minDimension / 2)
    fun layer(blurPx: Float, dy: Float, strength: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        setShadowLayer(blurPx, 0f, dy, Color.Black.copy(alpha = strength).toArgb())
    }
    val wide = layer(blur.toPx(), offsetY.toPx(), alpha)
    val tight = layer(3.dp.toPx(), 1.dp.toPx(), alpha * 0.6f)
    val outline = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius))) }
    onDrawBehind {
        clipPath(outline, ClipOp.Difference) {
            drawIntoCanvas {
                it.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, radius, radius, wide)
                it.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, radius, radius, tight)
            }
        }
    }
}

/** The shadow of a button. */
fun Modifier.lifted(corner: Dp): Modifier = softShadow(corner, blur = 10.dp, offsetY = 4.dp, alpha = 0.3f)
