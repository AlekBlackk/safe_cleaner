package ru.safeclean.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.safeclean.app.R
import ru.safeclean.core.StorageCapacity
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun formatBytes(bytes: Long): String {
    val units = listOf("Б", "кБ", "МБ", "ГБ", "ТБ", "ПБ", "ЭБ")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1000 && unit < units.lastIndex) {
        value /= 1000
        unit++
    }
    val format = NumberFormat.getNumberInstance(Locale.forLanguageTag("ru")).apply {
        maximumFractionDigits = if (value < 10 && unit > 0) 2 else 1
    }
    return "${format.format(value)} ${units[unit]}"
}

@Composable
internal fun StorageGauge(capacity: StorageCapacity) {
    val colors = MaterialTheme.colorScheme
    var target by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(capacity.usedFraction) { target = capacity.usedFraction }
    val fraction by animateFloatAsState(target, tween(220), label = "Доля занятой памяти")
    val largeText = LocalDensity.current.fontScale >= 1.5f
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.widthIn(max = 218.dp).fillMaxWidth().aspectRatio(1f).background(
            Brush.radialGradient(listOf(colors.primary.copy(alpha = 0.13f), colors.surface)), CircleShape,
        )) {
            val radius = size.minDimension / 2 - 11.dp.toPx()
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)
            val stroke = Stroke(width = 11.dp.toPx(), cap = StrokeCap.Round)
            drawArc(colors.surfaceVariant, 130f, 280f, false, topLeft, arcSize, style = stroke)
            if (fraction > 0) {
                drawArc(colors.primary, 130f, 280f * fraction, false, topLeft, arcSize, style = stroke)
            }
            for (step in 0..40) {
                val angle = Math.toRadians(130.0 + step * 7)
                val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                val outer = radius - 11.dp.toPx()
                val inner = outer - (if (step % 5 == 0) 7.dp else 3.dp).toPx()
                drawLine(colors.outlineVariant, center + direction * inner, center + direction * outer, 1.dp.toPx())
            }
        }
        if (!largeText) FreeSpace(capacity.freeBytes)
    }
    if (largeText) FreeSpace(capacity.freeBytes)

    Text(
        stringResource(R.string.used_percent, (capacity.usedFraction * 100).roundToInt()),
        color = colors.primary,
        style = MaterialTheme.typography.labelLarge,
    )
}



@Composable
private fun FreeSpace(bytes: Long) {
    val label = formatBytes(bytes)
    val value = label.substringBeforeLast(" ")
    val unit = label.substringAfterLast(" ")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = TextStyle(fontSize = 44.sp, lineHeight = 48.sp,
            fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), textAlign = TextAlign.Center)
        Text("$unit свободно", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun ScanIndicator() {
    val colors = MaterialTheme.colorScheme
    val transition = rememberInfiniteTransition(label = "Сканирование")
    val rotation by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "Дуга сканирования")
    Canvas(Modifier.size(56.dp).semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        val width = 4.dp.toPx()
        val bounds = Size(size.width - width, size.height - width)
        val start = Offset(width / 2f, width / 2f)
        val stroke = Stroke(width, cap = StrokeCap.Round)
        drawArc(colors.surfaceVariant, 0f, 360f, false, start, bounds, style = stroke)
        drawArc(colors.primary, rotation - 90f, 82f, false, start, bounds, style = stroke)
    }
}
