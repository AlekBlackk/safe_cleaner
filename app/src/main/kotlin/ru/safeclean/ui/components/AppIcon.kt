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

internal enum class Glyph { HOME, STORAGE, HISTORY, SETTINGS, BACK, NEXT, DOWN, FILE, FOLDER, SEARCH, CLOSE, TRASH }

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
                Glyph.FILE -> {
                    lines(listOf(p(5, 3), p(14, 3), p(19, 8), p(19, 21), p(5, 21), p(5, 3)))
                    lines(listOf(p(14, 3), p(14, 8), p(19, 8)))
                }
                Glyph.FOLDER -> lines(listOf(p(3, 5), p(10, 5), p(12, 8), p(21, 8), p(21, 20), p(3, 20), p(3, 5)))
                Glyph.SEARCH -> {
                    drawCircle(Color.Black, 6.5f * scale, p(10.5f, 10.5f), style = stroke)
                    lines(listOf(p(15.1f, 15.1f), p(20, 20)))
                }
                Glyph.CLOSE -> {
                    lines(listOf(p(6, 6), p(18, 18)))
                    lines(listOf(p(18, 6), p(6, 18)))
                }
                Glyph.TRASH -> {
                    lines(listOf(p(4, 6), p(20, 6)))
                    lines(listOf(p(9, 6), p(9, 4), p(15, 4), p(15, 6)))
                    lines(listOf(p(6, 6), p(7, 20), p(17, 20), p(18, 6)))
                    lines(listOf(p(10, 10), p(10, 16)))
                    lines(listOf(p(14, 10), p(14, 16)))
                }
            }
        }
    } }
    Icon(painter, contentDescription = description, modifier = Modifier.size(24.dp))
}
