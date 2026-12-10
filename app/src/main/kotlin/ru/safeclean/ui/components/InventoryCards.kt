package ru.safeclean.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.safeclean.core.Category
import ru.safeclean.core.Finding
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.SafetyLevel
import ru.safeclean.core.SourceKind
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal val InventoryEntry.displayName: String
    get() = if (id.kind == SourceKind.PREVIEW_CACHE) "Эскиз SafeClean" else name

internal val InventoryEntry.sizeLabel: String
    get() = if (isDirectory) "Папка" else sizeBytes?.let(::formatBytes) ?: "Размер неизвестен"

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileCard(
    entry: InventoryEntry, finding: Finding?, selected: Boolean, selectionMode: Boolean, enabled: Boolean,
    onOpen: () -> Unit, onSelect: ((Boolean) -> Unit)?,
) {
    val protected = finding?.level == SafetyLevel.PROTECTED
    val modifiedDate = remember(entry.modifiedMillis) {
        entry.modifiedMillis?.takeIf { it > 0 }?.let {
            DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.forLanguageTag("ru-RU")).format(Date(it))
        }
    }
    val metadata = listOfNotNull(entry.sizeLabel, modifiedDate).joinToString(" · ")
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (selected) colors.secondaryContainer else Color.Transparent,
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).semantics {
                        if (protected && onSelect == null) stateDescription = "Только просмотр"
                    }.combinedClickable(
                        enabled = enabled,
                        onClickLabel = if (selectionMode && onSelect != null)
                            if (selected) "Снять выбор" else "Выбрать" else "Открыть файл",
                        onLongClickLabel = if (onSelect != null) "Выбрать файл" else null,
                        onLongClick = onSelect?.let { select -> { select(!selected) } },
                        onClick = {
                            if (selectionMode && onSelect != null) onSelect(!selected) else onOpen()
                        },
                    ).heightIn(min = 64.dp).padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FileArtwork(entry, Modifier.size(40.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                        Text(entry.displayName, style = MaterialTheme.typography.titleMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            metadata,
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            color = colors.onSurfaceVariant,
                        )
                        when (finding?.category) {
                            Category.EXACT_COPY -> StatusBadge("Дубликат", BadgeTone.CAUTION)
                            Category.TEMPORARY -> StatusBadge("Временный", BadgeTone.CAUTION)
                            Category.SIMILAR_IMAGE -> StatusBadge("Похожее", BadgeTone.NEUTRAL)
                            else -> Unit
                        }
                    }
                }
                if (selected && onSelect != null) {
                    Box(Modifier.size(48.dp).toggleable(selected, enabled = enabled, role = Role.Checkbox,
                        onValueChange = onSelect).semantics {
                        contentDescription = "Снять выбор: ${entry.displayName}"
                    }, contentAlignment = Alignment.Center) {
                        Checkbox(selected, null, enabled = enabled)
                    }
                }
            }
        }
        if (!selected) {
            HorizontalDivider(
                Modifier.padding(start = 60.dp, end = 8.dp),
                color = colors.outlineVariant.copy(alpha = 0.45f),
            )
        }
    }
}
