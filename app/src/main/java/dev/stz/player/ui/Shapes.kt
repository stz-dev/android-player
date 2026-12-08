package dev.stz.player.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.stz.player.ArtShape
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** A circle with a wavy edge, as in Material 3 Expressive. [depth] is the share of the radius. */
class WavyCircle(private val lobes: Int, private val depth: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path()
        val radius = size.minDimension / 2
        val points = lobes * 16
        for (i in 0 until points) {
            val angle = (2 * PI * i / points).toFloat()
            val r = radius * (1 - depth + depth * cos(lobes * angle))
            val x = size.width / 2 + r * cos(angle)
            val y = size.height / 2 + r * sin(angle)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return Outline.Generic(path)
    }
}

private val wave = WavyCircle(12, 0.045f)
private val flower = WavyCircle(8, 0.075f)
private val sun = WavyCircle(20, 0.028f)

/** The outline of the cover for the chosen setting. */
fun coverShape(shape: ArtShape, rounded: Dp): Shape = when (shape) {
    ArtShape.ROUNDED -> RoundedCornerShape(rounded)
    ArtShape.SQUARE -> RoundedCornerShape(4.dp)
    ArtShape.CIRCLE, ArtShape.VINYL -> CircleShape
    ArtShape.WAVE -> wave
    ArtShape.FLOWER -> flower
    ArtShape.SUN -> sun
}

/** Shapes that are cut by a mask, because a plain clip would leave their edge jagged. */
val ArtShape.isCurved: Boolean
    get() = this == ArtShape.CIRCLE || this == ArtShape.WAVE || this == ArtShape.FLOWER || this == ArtShape.SUN

private fun Shape.path(size: Size, direction: LayoutDirection, density: Density) = Path().also { path ->
    when (val outline = createOutline(size, direction, density)) {
        is Outline.Generic -> path.addPath(outline.path)
        is Outline.Rounded -> path.addRoundRect(outline.roundRect)
        is Outline.Rectangle -> path.addRect(outline.rect)
    }
}

/**
 * Cuts the picture to [shape] with a smooth edge. The cut turns by [angle] degrees while the
 * picture itself stays upright. The angle is read only while drawing.
 */
fun Modifier.shapeCut(shape: Shape, rim: Color, angle: () -> Float): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
        val edge = shape.path(size, layoutDirection, this)
        // Everything between a large circle and the shape: what has to be erased.
        val outside = Path().apply {
            fillType = PathFillType.EvenOdd
            addOval(Rect(center = Offset(size.width / 2, size.height / 2), radius = size.maxDimension))
            addPath(edge)
        }
        val line = Stroke(1.dp.toPx())
        onDrawWithContent {
            drawContent()
            rotate(angle()) {
                drawPath(outside, Color.Black, blendMode = BlendMode.Clear)
                drawPath(edge, rim, style = line)
            }
        }
    }

/**
 * Shadow under any outline. Blurred once into a small picture, so that moving or turning the
 * cover does not blur again on every frame.
 */
fun Modifier.shapeShadow(shape: Shape, blur: Dp, offsetY: Dp, alpha: Float, angle: () -> Float): Modifier =
    drawWithCache {
        val path = shape.path(size, layoutDirection, this)
        val small = 0.25f
        val pad = blur.toPx()
        val width = ((size.width + pad * 2) * small).roundToInt().coerceAtLeast(1)
        val height = ((size.height + pad * 2) * small).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            scale(small, small)
            translate(pad, pad)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.argb((alpha * 255).roundToInt(), 0, 0, 0)
                maskFilter = BlurMaskFilter((pad * small / 2).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            drawPath(path.asAndroidPath(), paint)
        }
        val image = bitmap.asImageBitmap()
        val at = IntOffset(-pad.roundToInt(), -pad.roundToInt())
        val target = IntSize((width / small).roundToInt(), (height / small).roundToInt())
        val down = offsetY.toPx()
        onDrawBehind {
            // The shadow falls downwards however the shape is turned.
            translate(top = down) {
                rotate(angle()) { drawImage(image, dstOffset = at, dstSize = target) }
            }
        }
    }
