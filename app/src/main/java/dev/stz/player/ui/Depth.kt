package dev.stz.player.ui

import android.graphics.Paint
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A soft shadow drawn only outside the shape, so translucent panes do not turn grey inside. */
fun Modifier.softShadow(
    corner: Dp,
    blur: Dp = 16.dp,
    offsetY: Dp = 8.dp,
    color: Color = Color.Black,
    alpha: Float = 0.32f,
): Modifier = drawWithCache {
    val radius = minOf(corner.toPx(), size.minDimension / 2)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        setShadowLayer(blur.toPx(), 0f, offsetY.toPx(), color.copy(alpha = alpha).toArgb())
    }
    val outline = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius))) }
    onDrawBehind {
        clipPath(outline, ClipOp.Difference) {
            drawIntoCanvas { it.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, radius, radius, paint) }
        }
    }
}

/** Light from above on the rim of a surface: bright on top, faint on the sides. */
fun litEdge(strength: Float): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = strength),
    0.45f to Color.White.copy(alpha = strength * 0.2f),
    1f to Color.White.copy(alpha = strength * 0.4f),
)

private val sheen = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.2f),
    0.5f to Color.Transparent,
    1f to Color.Black.copy(alpha = 0.1f),
)
private val rim = litEdge(0.4f)

/** Gives a filled button volume: shadow (or glow), a sheen and a lit rim. */
fun Modifier.raised(corner: Dp, glow: Color = Color.Black): Modifier =
    softShadow(corner, blur = 14.dp, offsetY = 6.dp, color = glow, alpha = 0.4f)
        .drawWithContent {
            drawContent()
            val radius = CornerRadius(minOf(corner.toPx(), size.minDimension / 2))
            drawRoundRect(sheen, cornerRadius = radius)
            val line = 1.dp.toPx()
            drawRoundRect(
                rim,
                topLeft = Offset(line / 2, line / 2),
                size = Size(size.width - line, size.height - line),
                cornerRadius = radius,
                style = Stroke(line),
            )
        }
