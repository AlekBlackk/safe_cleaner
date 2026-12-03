package ru.safeclean.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.safeclean.ui.components.AppIcon
import ru.safeclean.ui.components.Glyph
import ru.safeclean.ui.components.StorageGauge
import ru.safeclean.ui.components.formatBytes
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun OverviewScreen(
    volume: VolumeState,
    refresh: () -> Unit,
    state: InventoryState,
    openMemory: () -> Unit,
    openSources: () -> Unit,
    openResults: () -> Unit,
    openInventory: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).widthIn(max = 620.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val ready = volume as? VolumeState.Ready
            val gauge: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Внутренняя память", Modifier.align(Alignment.Start), style = MaterialTheme.typography.titleLarge)
                    when (volume) {
                        VolumeState.Loading -> VolumeMessage("Читаем объём памяти…")
                        VolumeState.Unavailable -> VolumeMessage("Не удалось прочитать объём памяти")
                        is VolumeState.Ready -> {
                            StorageGauge(volume.capacity)
                            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = colors.outlineVariant)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Metric("Занято", formatBytes(volume.capacity.usedBytes), Modifier.weight(1f))
                                Metric("Всего", formatBytes(volume.capacity.totalBytes), Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            if (ready != null) Surface(onClick = openMemory, shape = RoundedCornerShape(24.dp), content = gauge)
            else Surface(shape = RoundedCornerShape(24.dp), content = gauge)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Область проверки", style = MaterialTheme.typography.titleLarge)
                Surface(onClick = openSources, shape = RoundedCornerShape(16.dp), color = colors.surface) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val sources = buildList {
                            val availableTrees = state.trees.size - state.unavailableTrees.size
                            if (availableTrees > 0) add("Папок: $availableTrees")
                            if (state.mediaEnabled) add("Медиатека")
                        }
                        Column(Modifier.weight(1f)) {
                            Text(sources.joinToString(" · ").ifEmpty { "Эскизы SafeClean" },
                                style = MaterialTheme.typography.titleMedium)
                            Text(when {
                                state.unavailableTrees.isNotEmpty() -> "Есть папки без доступа"
                                sources.isEmpty() -> "Выберите папки или медиатеку"
                                else -> "Изменить источники"
                            },
                                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                        AppIcon(Glyph.NEXT)
                    }
                }
                state.lastCompletedMillis?.let {
                    val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.forLanguageTag("ru-RU"))
                        .format(Date(it))
                    Text("Последняя проверка · $date",
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (state.result != null && !state.running) {
                TextButton(onClick = openResults, modifier = Modifier.fillMaxWidth()) { Text("Последний результат") }
            }
            if (volume == VolumeState.Unavailable) {
                TextButton(onClick = refresh, modifier = Modifier.fillMaxWidth()) { Text("Обновить объём памяти") }
            }
        }
        Surface(color = colors.background) {
            Button(onClick = openInventory,
                modifier = Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                    .heightIn(min = 52.dp)) {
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
    Column(modifier) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
    }
}
