package ru.safeclean.ui.screens

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.safeclean.core.SkipReason
import ru.safeclean.core.SafetyLevel
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.SourceKind
import ru.safeclean.core.Category
import ru.safeclean.core.manualCleanupCategories
import ru.safeclean.storage.CleanupKind
import ru.safeclean.storage.CleanupItem
import ru.safeclean.storage.SourceSelection
import ru.safeclean.ui.components.formatBytes

@Composable
internal fun InventoryScreen(
    model: InventoryViewModel, originalMediaAccess: Boolean, requestOriginals: () -> Unit,
    openHistory: () -> Unit, back: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val cleanup by model.cleanup.collectAsStateWithLifecycle()
    val canChange = !state.running && !cleanup.busy
    val context = LocalContext.current
    var showApps by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<InventoryEntry?>(null) }
    var confirmation by remember { mutableStateOf<List<CleanupItem>>(emptyList()) }
    if (confirmation.isNotEmpty()) CleanupConfirmation(confirmation, onDismiss = { confirmation = emptyList() }) {
        model.confirm(confirmation.first().kind, confirmation)
        confirmation = emptyList()
    }
    preview?.let { ImagePreview(it) { preview = null } }
    val chooseTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) model.addTree(it)
    }
    val mediaAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.setMedia(true)
    }
    BackHandler { if (!cleanup.busy) back() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 560.dp).fillMaxWidth(), contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    TextButton(onClick = back, enabled = !cleanup.busy) { Text("К обзору") }
                    Text("Сканирование", style = MaterialTheme.typography.headlineMedium)
                }
                items(state.trees) { uri ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(SourceSelection.treeLabel(uri), Modifier.weight(1f))
                        TextButton(onClick = { model.removeTree(uri) }, enabled = canChange) { Text("Убрать") }
                    }
                }
                item {
                    OutlinedButton(onClick = { chooseTree.launch(null) }, enabled = canChange) { Text("Добавить папку") }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Фото, видео и аудио", Modifier.weight(1f))
                        Switch(state.mediaEnabled, onCheckedChange = {
                            if (it) mediaAccess.launch(SourceSelection.mediaPermissions()) else model.setMedia(false)
                        }, enabled = canChange)
                    }
                    if (state.mediaEnabled && !state.fullMediaAccess)
                        Text("Включены только медиафайлы, которые Android разрешает читать.")
                    if (state.mediaEnabled && Build.VERSION.SDK_INT >= 30 && !originalMediaAccess)
                        TextButton(onClick = requestOriginals, enabled = canChange) { Text("Разрешить проверку оригиналов") }
                }
                state.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                cleanup.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                if (cleanup.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (cleanup.recent.isNotEmpty()) item {
                    Text("Итог очистки", style = MaterialTheme.typography.titleLarge)
                    for (row in cleanup.recent.take(3)) Text("${row.name} · ${outcomeLabel(row)}")
                    TextButton(onClick = openHistory, enabled = !cleanup.busy) { Text("История и корзина") }
                }
                item {
                    if (state.running) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Найдено объектов: ${state.count}")
                        OutlinedButton(onClick = model::cancel) { Text("Остановить") }
                    } else {
                        Button(onClick = model::scan, enabled = canChange, modifier = Modifier.fillMaxWidth()) { Text("Сканировать") }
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
                    if (cleanup.selected.isNotEmpty()) item {
                        for (kind in listOf(CleanupKind.TRASH, CleanupKind.CLEAR_PREVIEW)) {
                            val items = model.plan(kind)
                            if (items.isNotEmpty()) OutlinedButton(onClick = { confirmation = items }, enabled = canChange) {
                                Text("${kind.label()} · ${items.size}")
                            }
                        }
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
                    val findings = state.analysis?.findings.orEmpty().associateBy { it.entry.observationKey }
                    items(result.uniqueEntries) { entry ->
                        Column {
                            Text(entry.name, style = MaterialTheme.typography.titleMedium)
                            Text(if (entry.isDirectory) "Папка" else entry.sizeBytes?.let { formatBytes(it) } ?: "Размер неизвестен",
                                style = MaterialTheme.typography.bodyMedium)
                            findings[entry.observationKey]?.let { finding ->
                                val level = when (finding.level) {
                                    SafetyLevel.SAFE -> "Безопасно"
                                    SafetyLevel.REVIEW -> "Проверить вручную"
                                    SafetyLevel.PROTECTED -> "Защищено"
                                }
                                Text("$level · ${finding.explanation}", style = MaterialTheme.typography.bodySmall)
                                if (entry.mimeType?.startsWith("image/") == true && entry.id.kind != SourceKind.PREVIEW_CACHE)
                                    TextButton(onClick = { preview = entry }) { Text("Посмотреть изображение") }
                                TextButton(onClick = { model.protect(entry) }, enabled = canChange) { Text("Добавить в исключения") }
                                if (finding.category == Category.EXACT_COPY || finding.category in manualCleanupCategories) {
                                    val operation = model.availableOperation(finding)
                                    if (operation != null) {
                                        val checked = entry.id in cleanup.selected
                                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .toggleable(checked, enabled = canChange, role = Role.Checkbox,
                                                onValueChange = { model.select(entry.id, it) }),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(checked, onCheckedChange = null, enabled = canChange,
                                                modifier = Modifier.padding(horizontal = 12.dp))
                                            Text(operation.label())
                                        }
                                    } else Text(if (entry.id.kind == SourceKind.SAF)
                                        "Файл доступен для просмотра. Провайдер папки не гарантирует удаление проверенного объекта."
                                    else if (entry.id.kind == SourceKind.MEDIA_STORE && Build.VERSION.SDK_INT >= 30 && !originalMediaAccess)
                                        "Для корзины нужен доступ к оригиналам. Android запрашивает его как доступ к геоданным медиа."
                                    else "Действие недоступно для этого источника.",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                if (finding.category == Category.EMPTY_DIRECTORY)
                                    Text("Удаление папки недоступно: её содержимое может измениться после проверки.",
                                        style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                state.apps?.let { report ->
                    item {
                        Text("Приложения", style = MaterialTheme.typography.titleLarge)
                        Text("Видимых Android пакетов: ${report.apps.size}")
                        if (!report.usageAccess) {
                            Text("Для размеров других приложений и даты использования нужен доступ к статистике.")
                            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                            if (intent.resolveActivity(context.packageManager) != null)
                                TextButton(onClick = { context.startActivity(intent) }) { Text("Открыть доступ к статистике") }
                        }
                        TextButton(onClick = { showApps = !showApps }) { Text(if (showApps) "Свернуть" else "Показать приложения") }
                    }
                    if (showApps) items(report.apps) { info ->
                        Column {
                            Text(info.label, style = MaterialTheme.typography.titleMedium)
                            info.sizeBytes?.let { Text("Размер: ${formatBytes(it)}") }
                            info.cacheBytes?.let { Text("Кэш: ${formatBytes(it)}") }
                            info.lastUsedMillis?.let { Text("Последнее использование: ${java.text.DateFormat.getDateInstance().format(java.util.Date(it))}") }
                            if (info.unused) Text("Давно не использовалось")
                        }
                    }
                }
            }
        }
    }
}
