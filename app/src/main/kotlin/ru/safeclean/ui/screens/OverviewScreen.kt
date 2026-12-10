package ru.safeclean.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ru.safeclean.core.Category
import ru.safeclean.storage.activeTrashSnapshot
import ru.safeclean.ui.components.AppIcon
import ru.safeclean.ui.components.BadgeTone
import ru.safeclean.ui.components.BottomActionBar
import ru.safeclean.ui.components.Glyph
import ru.safeclean.ui.components.SecondaryAction
import ru.safeclean.ui.components.SectionCard
import ru.safeclean.ui.components.StatusBadge
import ru.safeclean.ui.components.StorageGauge
import ru.safeclean.ui.components.formatBytes
import ru.safeclean.ui.theme.SafeCleanRadii
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle
import ru.safeclean.ui.theme.categoryColor
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun OverviewScreen(
    volume: VolumeState,
    refresh: () -> Unit,
    state: InventoryState,
    cleanup: CleanupState,
    openResults: () -> Unit,
    openCategory: (Category) -> Unit,
    scanCategory: (Category) -> Unit,
    openInventory: () -> Unit,
    openSources: () -> Unit,
    openTrash: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val accessIssue = remember(
        state.fullStorageAccess,
        state.mediaEnabled,
        state.fullMediaAccess,
        state.trees,
        state.unavailableTrees,
    ) { overviewAccessIssue(state) }
    val findingsSummary = remember(state.result, state.analysis, state.running) {
        buildOverviewFindingsSummary(state)
    }
    val trash = remember(cleanup.history) { activeTrashSnapshot(cleanup.history) }
    val dateFormat = remember {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.forLanguageTag("ru-RU"))
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier
                .weight(1f)
                .widthIn(max = 620.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = SafeCleanSpacing.screenHorizontal,
                    end = SafeCleanSpacing.screenHorizontal,
                    top = SafeCleanSpacing.screenTop,
                    bottom = SafeCleanSpacing.screenBottom,
                ),
            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.sectionGap),
        ) {
            SectionCard(large = true) {
                Text("Внутренняя память", style = MaterialTheme.typography.titleLarge)
                when (volume) {
                    VolumeState.Loading -> VolumeMessage("Читаем объём памяти…")
                    VolumeState.Unavailable -> {
                        VolumeMessage("Не удалось прочитать объём памяти")
                        SecondaryAction("Обновить объём памяти", onClick = refresh, modifier = Modifier.fillMaxWidth())
                    }
                    is VolumeState.Ready -> {
                        StorageGauge(volume.capacity)
                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.groupGap),
                        ) {
                            Metric("Занято", formatBytes(volume.capacity.usedBytes), Modifier.weight(1f))
                            Metric("Всего", formatBytes(volume.capacity.totalBytes), Modifier.weight(1f))
                        }
                    }
                }
                state.lastCompletedMillis?.let { timestamp ->
                    val date = remember(timestamp) { dateFormat.format(Date(timestamp)) }
                    Text(
                        "Последняя проверка · $date",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    )
                }
            }

            accessIssue?.let { issue ->
                AccessIssueCard(issue = issue, onClick = openSources)
            }

            when {
                findingsSummary != null -> {
                    FindingsSummaryCard(
                        summary = findingsSummary,
                        isHistorical = false,
                        isDark = isDark,
                        openCategory = openCategory,
                        openResults = openResults,
                    )
                }
                !state.running && state.savedSummary != null -> {
                    FindingsSummaryCard(
                        summary = state.savedSummary,
                        isHistorical = true,
                        isDark = isDark,
                        openCategory = scanCategory,
                        openResults = null,
                    )
                }
                !state.running -> {
                    SectionCard {
                        Text("Что проверит SafeClean", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Дубликаты, старые APK, крупные файлы и загрузки. Только анализ — файлы не удаляются автоматически.",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            if (trash.items.isNotEmpty()) {
                val knownTrashBytes = remember(trash.items) {
                    trash.items.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                }
                val hasKnownTrashSize = remember(trash.items) {
                    trash.items.any { it.sizeBytes > 0L }
                }
                val subtitle = if (hasKnownTrashSize) {
                    "${pluralFiles(trash.items.size)} · ${formatBytes(knownTrashBytes)}"
                } else {
                    pluralFiles(trash.items.size)
                }
                SectionCard(onClick = openTrash) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap),
                        ) {
                            Text("В корзине", style = MaterialTheme.typography.titleMedium)
                            Text(
                                subtitle,
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            )
                        }
                        AppIcon(Glyph.NEXT)
                    }
                }
            }
        }
        BottomActionBar {
            Button(
                onClick = openInventory,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                shape = RoundedCornerShape(SafeCleanRadii.control),
            ) {
                Text(if (state.running) "Текущая проверка" else "Сканировать")
            }
        }
    }
}

@Composable
private fun AccessIssueCard(
    issue: OverviewAccessIssue,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    SectionCard(onClick = onClick) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap),
            ) {
                Text(issue.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    issue.subtitle,
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (issue.isWarning) {
                    StatusBadge("Требуется доступ", BadgeTone.CAUTION)
                }
            }
            AppIcon(Glyph.NEXT)
        }
    }
}

@Composable
private fun FindingsSummaryCard(
    summary: OverviewFindingsSummary,
    isHistorical: Boolean,
    isDark: Boolean,
    openCategory: (Category) -> Unit,
    openResults: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    SectionCard(large = true) {
        Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        summary.cancelled -> "Проверка остановлена"
                        isHistorical -> "Прошлая проверка"
                        else -> "Итоги проверки"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                if (summary.topCategories.isNotEmpty()) {
                    summary.highlightedBytes?.let { bytes ->
                        StatusBadge(formatBytes(bytes), BadgeTone.POSITIVE)
                    }
                }
            }
            when {
                summary.topCategories.isNotEmpty() -> {
                    Text(
                        "${pluralFiles(summary.highlightedFiles)} к разбору",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    )
                    if (summary.isPartial) {
                        Text(
                            "По частичному результату проверки",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                summary.cancelled -> {
                    Text(
                        if (summary.totalFiles > 0) {
                            "Успели прочитать ${pluralFiles(summary.totalFiles)} — категории и дубликаты не разбирались"
                        } else {
                            "До остановки файлы не успели прочитаться"
                        },
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    )
                }
                else -> {
                    Text(
                        if (summary.totalFiles > 0) {
                            "Проверено ${pluralFiles(summary.totalFiles)} · особых находок нет"
                        } else {
                            "В проверенной области файлов не найдено"
                        },
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    )
                }
            }
        }

        if (summary.topCategories.isNotEmpty()) {
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
            Column(Modifier.fillMaxWidth()) {
                summary.topCategories.forEachIndexed { index, item ->
                    if (index > 0) {
                        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button, onClick = { openCategory(item.category) })
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .background(categoryColor(item.category, isDark), CircleShape),
                        )
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap),
                        ) {
                            Text(
                                item.category.label(),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                pluralFiles(item.count),
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall.merge(TabularNumberStyle),
                            )
                        }
                        item.knownBytes?.let { bytes ->
                            Text(
                                formatBytes(bytes),
                                style = MaterialTheme.typography.labelLarge.merge(TabularNumberStyle),
                            )
                        }
                        AppIcon(Glyph.NEXT)
                    }
                }
            }
        }

        openResults?.takeIf { !summary.cancelled || summary.totalFiles > 0 }?.let { onOpenResults ->
            SecondaryAction(
                if (summary.cancelled) "Показать прочитанные" else "Все результаты",
                onClick = onOpenResults,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun VolumeMessage(message: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 180.dp), contentAlignment = Alignment.Center) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.titleLarge.merge(TabularNumberStyle))
    }
}
