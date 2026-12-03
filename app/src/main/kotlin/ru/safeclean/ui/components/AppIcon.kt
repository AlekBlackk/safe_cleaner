package ru.safeclean.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Color

internal enum class Glyph { HOME, STORAGE, HISTORY, SETTINGS, BACK, NEXT, DOWN, LOCK }

@Composable
internal fun AppIcon(glyph: Glyph, description: String? = null) {
    val painter = remember(glyph) { object : Painter() {
        override val intrinsicSize = Size(24f, 24f)
        override fun DrawScope.onDraw() {
            val scale = size.width / 24
            val stroke = Stroke(width = 1.65f * scale)
            fun p(x: Number, y: Number) = Offset(x.toFloat() * scale, y.toFloat() * scale)
            fun lines(points: List<Offset>) {
                val path = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(path, Color.Black, style = stroke)
            }
            fun ring(radius: Float) = drawCircle(Color.Black, radius * scale, p(12, 12), style = stroke)
            when (glyph) {
                Glyph.HOME -> lines(listOf(p(3, 10), p(12, 3), p(21, 10), p(21, 21), p(15, 21), p(15, 15),
                    p(9, 15), p(9, 21), p(3, 21), p(3, 10)))
                Glyph.STORAGE -> {
                    ring(9f)
                    lines(listOf(p(12, 3), p(12, 12), p(21, 12)))
                }
                Glyph.HISTORY -> {
                    drawArc(Color.Black, 202f, 327f, false, p(3, 3), Size(18 * scale, 18 * scale), style = stroke)
                    lines(listOf(p(3, 4), p(3, 10), p(9, 10)))
                    lines(listOf(p(12, 7), p(12, 12), p(16, 14)))
                }
                Glyph.SETTINGS -> {
                    ring(3f)
                    ring(7.5f)
                    for (step in 0..7) {
                        val angle = step * kotlin.math.PI / 4
                        val x = kotlin.math.cos(angle).toFloat()
                        val y = kotlin.math.sin(angle).toFloat()
                        drawLine(Color.Black, p(12 + x * 7.5f, 12 + y * 7.5f),
                            p(12 + x * 10f, 12 + y * 10f), 2f * scale)
                    }
                }
                Glyph.BACK -> {
                    lines(listOf(p(12, 5), p(5, 12), p(12, 19)))
                    lines(listOf(p(5, 12), p(21, 12)))
                }
                Glyph.NEXT -> lines(listOf(p(9, 5), p(16, 12), p(9, 19)))
                Glyph.DOWN -> lines(listOf(p(5, 9), p(12, 16), p(19, 9)))
                Glyph.LOCK -> {
                    drawArc(Color.Black, 180f, 180f, false, p(8, 3), Size(8 * scale, 10 * scale), style = stroke)
                    lines(listOf(p(8, 8), p(8, 10)))
                    lines(listOf(p(16, 8), p(16, 10)))
                    drawRect(Color.Black, p(5, 10), Size(14 * scale, 11 * scale), style = stroke)
                }
            }
        }
    } }
    Icon(painter, contentDescription = description, modifier = Modifier.size(24.dp))
}
