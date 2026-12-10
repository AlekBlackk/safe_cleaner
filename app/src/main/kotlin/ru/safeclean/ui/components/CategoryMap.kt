package ru.safeclean.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle

internal data class MapSegment(
    val title: String,
    val size: Long?,
    val color: Color,
    val subtitle: String? = null,
)

@Composable
internal fun CategoryMap(segments: List<MapSegment>, onSelect: ((Int) -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val visible = segments.withIndex().filter { (_, segment) -> (segment.size ?: 0L) > 0L }
    val total = visible.sumOf { (_, segment) -> segment.size?.toDouble() ?: 0.0 }
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
    ) {
        if (total > 0) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(if (onSelect == null) 12.dp else 48.dp)
                    .clearAndSetSemantics { },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .clip(RoundedCornerShape(6.dp)),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    for ((_, segment) in visible) {
                        val weight = ((segment.size ?: 0L) / total).toFloat()
                        Surface(
                            color = segment.color,
                            modifier = Modifier.weight(weight).fillMaxHeight(),
                            content = {},
                        )
                    }
                }
                if (onSelect != null) {
                    Row(
                        Modifier.fillMaxWidth().fillMaxHeight(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        for ((index, segment) in visible) {
                            val weight = ((segment.size ?: 0L) / total).toFloat()
                            Box(
                                Modifier
                                    .weight(weight)
                                    .fillMaxHeight()
                                    .clickable { onSelect(index) },
                            )
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth()) {
            for ((index, segment) in segments.withIndex()) {
                val click = if (onSelect != null) Modifier.clickable(role = Role.Button) { onSelect(index) } else Modifier
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .then(click)
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = segment.color,
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.size(12.dp),
                        content = {},
                    )
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(segment.title, style = MaterialTheme.typography.bodyMedium)
                        if (!segment.subtitle.isNullOrBlank()) {
                            Text(
                                segment.subtitle,
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                            )
                        }
                    }
                    Text(
                        segment.size?.let(::formatBytes) ?: "Размер неизвестен",
                        style = MaterialTheme.typography.labelLarge.merge(TabularNumberStyle),
                    )
                    if (onSelect != null) AppIcon(Glyph.NEXT)
                }
                if (index < segments.lastIndex) {
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                }
            }
        }
    }
}
