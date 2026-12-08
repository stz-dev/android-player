package dev.stz.player.ui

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

val artistShape: Shape = wave

/**
 * Shadow under any outline. Blurred once into a small picture, so that moving or scaling the
 * cover does not blur again on every frame.
 */
fun Modifier.shapeShadow(shape: Shape, blur: Dp, offsetY: Dp, alpha: Float): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply {
        when (outline) {
            is Outline.Generic -> addPath(outline.path)
            is Outline.Rounded -> addRoundRect(outline.roundRect)
            is Outline.Rectangle -> addRect(outline.rect)
        }
    }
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
    val at = IntOffset(-pad.roundToInt(), (offsetY.toPx() - pad).roundToInt())
    val target = IntSize((width / small).roundToInt(), (height / small).roundToInt())
    onDrawBehind { drawImage(image, dstOffset = at, dstSize = target) }
}
