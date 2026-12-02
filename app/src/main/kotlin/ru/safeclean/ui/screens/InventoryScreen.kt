package ru.safeclean.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.safeclean.core.SkipReason
import ru.safeclean.storage.SourceSelection
import ru.safeclean.ui.components.formatBytes

@Composable
internal fun InventoryScreen(model: InventoryViewModel, back: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val chooseTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) model.addTree(it)
    }
    val mediaAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.setMedia(true)
    }
    BackHandler(onBack = back)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 560.dp).fillMaxWidth(), contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    TextButton(onClick = back) { Text("К обзору") }
                    Text("Сканирование", style = MaterialTheme.typography.headlineMedium)
                }
                items(state.trees) { uri ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(SourceSelection.treeLabel(uri), Modifier.weight(1f))
                        TextButton(onClick = { model.removeTree(uri) }, enabled = !state.running) { Text("Убрать") }
                    }
                }
                item {
                    OutlinedButton(onClick = { chooseTree.launch(null) }, enabled = !state.running) { Text("Добавить папку") }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Фото, видео и аудио", Modifier.weight(1f))
                        Switch(state.mediaEnabled, onCheckedChange = {
                            if (it) mediaAccess.launch(SourceSelection.mediaPermissions()) else model.setMedia(false)
                        }, enabled = !state.running)
                    }
                    if (state.mediaEnabled && !state.fullMediaAccess)
                        Text("Включены только медиафайлы, которые Android разрешает читать.")
                }
                state.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                item {
                    if (state.running) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Найдено объектов: ${state.count}")
                        OutlinedButton(onClick = model::cancel) { Text("Остановить") }
                    } else {
                        Button(onClick = model::scan, modifier = Modifier.fillMaxWidth(),
                            enabled = state.trees.isNotEmpty() || state.mediaEnabled) { Text("Сканировать") }
                    }
                }
                state.result?.let { result ->
                    item {
                        val title = when {
                            result.cancelled -> "Проверка остановлена"
                            result.skips.isNotEmpty() -> "Частичный результат"
                            else -> "Проверка завершена"
                        }
                        Text(title, style = MaterialTheme.typography.titleLarge)
                        Text("Объектов: ${result.uniqueEntries.size} · Пропусков: ${result.skips.size}")
                    }
                    items(result.skips) { skip ->
                        val reason = when (skip.reason) {
                            SkipReason.ACCESS_DENIED -> "Доступ ограничен"
                            SkipReason.DISAPPEARED -> "Объект исчез"
                            SkipReason.READ_FAILURE -> "Ошибка чтения"
                            SkipReason.INCOMPLETE -> "Провайдер вернул часть данных"
                        }
                        Text("$reason · ${android.net.Uri.decode(skip.uri)}")
                    }
                    items(result.uniqueEntries) { entry ->
                        Column {
                            Text(entry.name, style = MaterialTheme.typography.titleMedium)
                            Text(if (entry.isDirectory) "Папка" else entry.sizeBytes?.let { formatBytes(it) } ?: "Размер неизвестен",
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
