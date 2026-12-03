package ru.safeclean.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.safeclean.core.Finding
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.SafetyLevel
import ru.safeclean.core.SourceKind

internal val InventoryEntry.displayName: String
    get() = if (id.kind == SourceKind.PREVIEW_CACHE) "Эскиз SafeClean" else name

internal val InventoryEntry.sizeLabel: String
    get() = if (isDirectory) "Папка" else sizeBytes?.let(::formatBytes) ?: "Размер неизвестен"

@Composable
internal fun FindingStatus(finding: Finding, actionable: Boolean) {
    val color = when (finding.level) {
        SafetyLevel.SAFE -> MaterialTheme.colorScheme.primary
        SafetyLevel.REVIEW -> MaterialTheme.colorScheme.tertiary
        SafetyLevel.PROTECTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when (finding.level) {
        SafetyLevel.SAFE -> if (actionable) "Можно очистить" else "Для просмотра"
        SafetyLevel.REVIEW -> "Проверьте"
        SafetyLevel.PROTECTED -> "Защищено"
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (finding.level == SafetyLevel.PROTECTED) AppIcon(Glyph.LOCK)
        Text(label, color = color, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun CategoryRow(
    title: String, summary: String, expanded: Boolean, onExpanded: () -> Unit,
) {
    Surface(onClick = onExpanded, shape = RoundedCornerShape(16.dp),
        color = if (expanded) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AppIcon(if (expanded) Glyph.DOWN else Glyph.NEXT, if (expanded) "Свернуть" else "Раскрыть")
        }
    }
}

@Composable
internal fun FileCard(
    entry: InventoryEntry, finding: Finding?, selected: Boolean, enabled: Boolean,
    onOpen: () -> Unit, onSelect: ((Boolean) -> Unit)?,
) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(onClick = onOpen, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(entry.displayName, style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(entry.sizeLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (finding != null) FindingStatus(finding, onSelect != null)
                }
            }
            if (onSelect != null) {
                Box(Modifier.size(48.dp).toggleable(selected, enabled = enabled, role = Role.Checkbox,
                    onValueChange = onSelect).semantics { contentDescription = "Выбрать: ${entry.displayName}" }.padding(10.dp), contentAlignment = Alignment.Center) {
                    Checkbox(selected, null, enabled = enabled)
                }
            } else {
                AppIcon(Glyph.NEXT)
            }
        }
    }
}
