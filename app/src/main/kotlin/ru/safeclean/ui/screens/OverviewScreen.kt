package ru.safeclean.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.safeclean.ui.components.AppIcon
import ru.safeclean.ui.components.BottomActionBar
import ru.safeclean.ui.components.Glyph
import ru.safeclean.ui.components.SecondaryAction
import ru.safeclean.ui.components.SectionCard
import ru.safeclean.ui.components.StorageGauge
import ru.safeclean.ui.components.formatBytes
import ru.safeclean.ui.theme.SafeCleanRadii
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun OverviewScreen(
    volume: VolumeState,
    refresh: () -> Unit,
    state: InventoryState,
    openMemory: () -> Unit,
    openResults: () -> Unit,
    openInventory: () -> Unit,
    openSources: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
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
                    VolumeState.Unavailable -> VolumeMessage("Не удалось прочитать объём памяти")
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
            }
            SecondaryAction("Карта памяти", onClick = openMemory, modifier = Modifier.fillMaxWidth())

            Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
                Text("Область проверки", style = MaterialTheme.typography.titleLarge)
                SectionCard(onClick = openSources) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val sources = buildList {
                            val availableTrees = state.trees.size - state.unavailableTrees.size
                            if (state.fullStorageAccess) add("Общее хранилище")
                            if (availableTrees > 0) add("Папок: $availableTrees")
                            if (state.mediaEnabled) add("Медиатека")
                        }
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap),
                        ) {
                            Text(
                                sources.joinToString(" · ").ifEmpty { "Файлы с доступом" },
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                when {
                                    state.unavailableTrees.isNotEmpty() -> "Есть папки без доступа"
                                    state.fullStorageAccess -> "Загрузки, документы, медиа и другие файлы"
                                    state.mediaEnabled && !state.fullMediaAccess -> "Доступ к медиатеке ограничен"
                                    sources.isEmpty() -> "Доступ настраивается при первой проверке"
                                    else -> "Дополнительные папки доступны в настройках"
                                },
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        AppIcon(Glyph.NEXT)
                    }
                }
                state.lastCompletedMillis?.let {
                    val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.forLanguageTag("ru-RU"))
                        .format(Date(it))
                    Text(
                        "Последняя проверка · $date",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    )
                }
            }
            if (state.result != null && !state.running) {
                SecondaryAction("Последний результат", onClick = openResults, modifier = Modifier.fillMaxWidth())
            }
            if (volume == VolumeState.Unavailable) {
                SecondaryAction("Обновить объём памяти", onClick = refresh, modifier = Modifier.fillMaxWidth())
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
private fun VolumeMessage(message: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 220.dp), contentAlignment = Alignment.Center) {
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
