package ru.safeclean.ui.components

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.res.stringResource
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
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.widthIn(max = 232.dp).fillMaxWidth().aspectRatio(1f)) {
            val radius = size.minDimension / 2 - 9.dp.toPx()
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)
            val stroke = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round)
            drawArc(colors.surfaceVariant, 130f, 280f, false, topLeft, arcSize, style = stroke)
            if (capacity.usedBytes > 0) {
                drawArc(colors.primary, 130f, 280f * capacity.usedFraction, false, topLeft, arcSize, style = stroke)
            }
            for (step in 0..40) {
                val angle = Math.toRadians(130.0 + step * 7)
                val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                val outer = radius - 11.dp.toPx()
                val inner = outer - (if (step % 5 == 0) 7.dp else 3.dp).toPx()
                drawLine(colors.outlineVariant, center + direction * inner, center + direction * outer, 1.dp.toPx())
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(formatBytes(capacity.freeBytes), fontSize = 44.sp, lineHeight = 50.sp,
                fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.available), color = colors.onSurfaceVariant)
        }
    }
    Text(
        stringResource(R.string.used_percent, (capacity.usedFraction * 100).roundToInt()),
        color = colors.primary,
        style = MaterialTheme.typography.labelLarge,
    )
}
