package ru.safeclean.ui.screens

import android.content.Intent
import android.os.CancellationSignal
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ru.safeclean.core.Category
import ru.safeclean.storage.AppsReport
import ru.safeclean.ui.components.CategoryMap
import ru.safeclean.ui.components.MapSegment
import ru.safeclean.ui.components.formatBytes
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal fun Category.label() = when (this) {
    Category.PREVIEW_CACHE -> "Эскизы SafeClean"
    Category.EXACT_COPY -> "Точные копии"
    Category.KEEPER -> "Сохраняемые копии"
    Category.SIMILAR_IMAGE -> "Похожие изображения"
    Category.OLD_APK -> "Старые APK"
    Category.DOWNLOAD -> "Загрузки"
    Category.LARGE -> "Крупные файлы"
    Category.EMPTY_DIRECTORY -> "Пустые папки"
    Category.PACKAGE_REMNANT -> "Папки приложений"
    Category.PROTECTED -> "Защищённые файлы"
    Category.UNKNOWN -> "Остальные файлы"
}

@Composable
internal fun MemoryScreen(
    volume: VolumeState,
    state: InventoryState,
    model: InventoryViewModel,
    openCategory: (Category) -> Unit,
    scan: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val entries = remember(state.analysis) { state.analysis?.findings.orEmpty().filterNot { it.entry.isDirectory } }
    val groups = entries.groupBy { it.category }.toList()
        .sortedByDescending { (_, entries) -> entries.sumOf { it.entry.sizeBytes?.toDouble() ?: 0.0 } }
    val context = LocalContext.current
    var showApps by rememberSaveable { mutableStateOf(false) }
    var appsReport by remember { mutableStateOf<AppsReport?>(null) }
    var usageAccess by remember { mutableStateOf(model.hasApplicationUsageAccess()) }
    var appsError by remember { mutableStateOf(false) }
    var refreshApps by remember { mutableIntStateOf(0) }
    val coroutineScope = rememberCoroutineScope()
    LifecycleResumeEffect(refreshApps) {
        usageAccess = model.hasApplicationUsageAccess()
        appsReport = null
        appsError = false
        val signal = CancellationSignal()
        val request = coroutineScope.launch {
            try {
                val report = model.readApplicationUsage(signal)
                usageAccess = model.hasApplicationUsageAccess()
                appsReport = report.takeIf { it.usageAccess == usageAccess }
                appsError = appsReport == null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                appsError = true
            }
        }
        onPauseOrDispose {
            request.cancel()
            signal.cancel()
            appsReport = null
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 680.dp).fillMaxWidth(), contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text("Память устройства", style = MaterialTheme.typography.titleLarge)
                when (volume) {
                    is VolumeState.Ready -> {
                        Text("Всего ${formatBytes(volume.capacity.totalBytes)}")
                        CategoryMap(listOf(
                            MapSegment("Занято", volume.capacity.usedBytes, colors.primary),
                            MapSegment("Свободно", volume.capacity.freeBytes, colors.outlineVariant),
                        ))
                    }
                    VolumeState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    VolumeState.Unavailable -> Text("Не удалось прочитать объём памяти", color = colors.error)
                }
            }
            item {
                HorizontalDivider(Modifier.padding(bottom = 16.dp))
                Text("Доступная выборка", style = MaterialTheme.typography.titleLarge)
                if (groups.isEmpty()) {
                    Text(if (state.result == null) "Для карты нужен результат сканирования." else if (state.result.cancelled) "Сканирование остановлено до классификации файлов."
                        else "В проверенной области нет классифицированных файлов.")
                    Button(onClick = scan, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(if (state.running) "Текущая проверка" else "Сканировать")
                    }
                } else {
                    val known = entries.sumOf { it.entry.sizeBytes ?: 0L }
                    val unknown = entries.count { !it.entry.isDirectory && it.entry.sizeBytes == null }
                    if (entries.any { it.entry.sizeBytes != null }) Text("Известный объём · ${formatBytes(known)}")
                    if (unknown > 0) Text("Файлы без известного размера: $unknown")
                    if (state.result?.cancelled == true || state.result?.skips?.isNotEmpty() == true)
                        Text("Карта построена по частичному результату.")
                    CategoryMap(groups.mapIndexed { index, (category, findings) ->
                        val color = when (index % 4) {
                            0 -> colors.primary
                            1 -> lerp(colors.primary, colors.onSurface, 0.45f)
                            2 -> lerp(colors.primary, colors.surface, 0.50f)
                            else -> colors.outlineVariant
                        }
                        val sizes = findings.mapNotNull { it.entry.sizeBytes }
                        MapSegment(category.label(), sizes.takeIf { it.isNotEmpty() }?.sum(), color)
                    }) { index -> openCategory(groups[index].first) }
                }
            }
            val report = appsReport
            item {
                HorizontalDivider(Modifier.padding(bottom = 16.dp))
                Text("Приложения", style = MaterialTheme.typography.titleLarge)
                Text(if (usageAccess) "Доступ к статистике Android предоставлен."
                    else "Для размеров и дат других приложений нужен доступ к статистике Android.")
                if (!usageAccess) {
                    val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    if (intent.resolveActivity(context.packageManager) != null)
                        TextButton(onClick = { context.startActivity(intent) }) { Text("Открыть доступ к статистике") }
                }
                when {
                    report != null -> {
                        Text("Видимые Android пакеты · ${report.apps.size}")
                        TextButton(onClick = { showApps = !showApps }) {
                            Text(if (showApps) "Свернуть список" else "Показать приложения")
                        }
                    }
                    appsError -> {
                        Text("Не удалось обновить список приложений.", color = colors.error)
                        TextButton(onClick = { refreshApps++ }) { Text("Повторить") }
                    }
                    else -> Text("Обновляем список приложений…")
                }
            }
            if (showApps && report != null) items(report.apps) { info ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(info.label, style = MaterialTheme.typography.titleMedium)
                    info.sizeBytes?.let { Text("Размер · ${formatBytes(it)}") }
                    info.cacheBytes?.let { Text("Кэш · ${formatBytes(it)}") }
                    info.lastUsedMillis?.let {
                        val date = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.forLanguageTag("ru-RU")).format(Date(it))
                        Text("Последнее использование · $date")
                    }
                    if (info.unused) Text("Давно не использовалось")
                }
            }
        }
    }
}
