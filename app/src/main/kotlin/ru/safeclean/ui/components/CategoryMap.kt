package ru.safeclean.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

internal data class MapSegment(val title: String, val size: Long?, val color: Color)

@Composable
internal fun CategoryMap(segments: List<MapSegment>, onSelect: ((Int) -> Unit)? = null) {
    val total = segments.sumOf { it.size?.toDouble() ?: 0.0 }
    if (total > 0) {
        Row(Modifier.fillMaxWidth().height(if (onSelect == null) 15.dp else 48.dp)
            .clip(RoundedCornerShape(8.dp)).clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            for ((index, segment) in segments.withIndex()) {
                val bytes = segment.size ?: continue
                if (bytes <= 0) continue
                val click = if (onSelect != null) Modifier.clickable { onSelect(index) } else Modifier
                Box(Modifier.weight((bytes / total).toFloat()).fillMaxHeight().then(click),
                    contentAlignment = Alignment.Center) {
                    Surface(color = segment.color, modifier = Modifier.fillMaxWidth().height(15.dp), content = {})
                }
            }
        }
    }
    for ((index, segment) in segments.withIndex()) {
        val click = if (onSelect != null) Modifier.clickable(role = Role.Button) { onSelect(index) } else Modifier
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(click).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = segment.color, shape = RoundedCornerShape(4.dp), modifier = Modifier.size(12.dp), content = {})
            Text(segment.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(segment.size?.let(::formatBytes) ?: "Размер неизвестен", style = MaterialTheme.typography.labelLarge)
            if (onSelect != null) AppIcon(Glyph.NEXT)
        }
    }
}
