package ru.safeclean.ui.screens

import android.content.Intent
import android.os.CancellationSignal
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ru.safeclean.core.Category
import ru.safeclean.storage.AppsReport
import ru.safeclean.ui.components.BadgeTone
import ru.safeclean.ui.components.CategoryMap
import ru.safeclean.ui.components.DisclosureAction
import ru.safeclean.ui.components.MapSegment
import ru.safeclean.ui.components.SecondaryAction
import ru.safeclean.ui.components.SectionCard
import ru.safeclean.ui.components.StatusBadge
import ru.safeclean.ui.components.formatBytes
import ru.safeclean.ui.theme.SafeCleanRadii
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle
import ru.safeclean.ui.theme.categoryColor
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal fun Category.label() = when (this) {
    Category.PREVIEW_CACHE -> "Эскизы SafeClean"
    Category.EXACT_COPY, Category.KEEPER -> "Дубликаты"
    Category.SIMILAR_IMAGE -> "Похожие изображения"
    Category.OLD_APK -> "Старые APK"
    Category.DOWNLOAD -> "Загрузки"
    Category.LARGE -> "Крупные файлы"
    Category.EMPTY_DIRECTORY -> "Пустые папки"
    Category.TEMPORARY -> "Временные файлы"
    Category.MANUAL_FILE -> "Установщики и ZIP-архивы"
    Category.PACKAGE_REMNANT -> "Папки приложений"
    Category.PROTECTED, Category.UNKNOWN -> "Прочие файлы"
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
    val isDark = colors.background.luminance() < 0.5f
    val entries = remember(state.analysis) { state.analysis?.findings.orEmpty().filterNot { it.entry.isDirectory } }
    val groups = remember(entries) {
        val categories = fileDisplayCategories(entries)
        entries.groupBy { categories.getValue(it.entry.observationKey) }.toList()
            .sortedByDescending { (_, entries) -> entries.sumOf { it.entry.sizeBytes ?: 0L } }
    }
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
        LazyColumn(
            Modifier.widthIn(max = 680.dp).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = SafeCleanSpacing.screenHorizontal,
                end = SafeCleanSpacing.screenHorizontal,
                top = SafeCleanSpacing.screenTop,
                bottom = SafeCleanSpacing.screenBottom,
            ),
            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.sectionGap),
        ) {
            item {
                SectionCard(large = true) {
                    Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                        Text("Память устройства", style = MaterialTheme.typography.titleLarge)
                        if (volume is VolumeState.Ready) {
                            Text(
                                "Всего ${formatBytes(volume.capacity.totalBytes)}",
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            )
                        }
                    }
                    when (volume) {
                        is VolumeState.Ready -> {
                            CategoryMap(listOf(
                                MapSegment("Занято", volume.capacity.usedBytes, colors.primary),
                                MapSegment("Свободно", volume.capacity.freeBytes, colors.outlineVariant),
                            ))
                        }
                        VolumeState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        VolumeState.Unavailable -> Text(
                            "Не удалось прочитать объём памяти",
                            color = colors.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            item {
                SectionCard(large = true) {
                    if (groups.isEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                            Text("Доступная выборка", style = MaterialTheme.typography.titleLarge)
                            Text(
                                if (state.result == null) "Для карты нужен результат сканирования."
                                else if (state.result.cancelled) "Сканирование остановлено до классификации файлов."
                                else "В проверенной области нет классифицированных файлов.",
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Button(
                            onClick = scan,
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = RoundedCornerShape(SafeCleanRadii.control),
                        ) {
                            Text(if (state.running) "Текущая проверка" else "Сканировать")
                        }
                    } else {
                        val known = entries.sumOf { it.entry.sizeBytes ?: 0L }
                        val unknown = entries.count { !it.entry.isDirectory && it.entry.sizeBytes == null }
                        Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                            Text("Доступная выборка", style = MaterialTheme.typography.titleLarge)
                            if (entries.any { it.entry.sizeBytes != null }) {
                                Text(
                                    "Известный объём · ${formatBytes(known)}",
                                    color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                                )
                            }
                            if (unknown > 0) {
                                Text(
                                    "Файлы без известного размера: $unknown",
                                    color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                                )
                            }
                            if (state.result?.cancelled == true || state.result?.skips?.isNotEmpty() == true) {
                                Text(
                                    "Карта построена по частичному результату.",
                                    color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        CategoryMap(groups.map { (category, findings) ->
                            val sizes = findings.mapNotNull { it.entry.sizeBytes }
                            MapSegment(
                                category.label(),
                                sizes.takeIf { it.isNotEmpty() }?.sum(),
                                categoryColor(category, isDark),
                            )
                        }) { index -> openCategory(groups[index].first) }
                    }
                }
            }
            val report = appsReport
            item {
                SectionCard(large = true) {
                    Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                        Text("Приложения", style = MaterialTheme.typography.titleLarge)
                        Text(
                            if (usageAccess) "Доступ к статистике Android предоставлен."
                            else "Для размеров и дат других приложений нужен доступ к статистике Android.",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (report != null) {
                            Text(
                                "Видимые Android пакеты · ${report.apps.size}",
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            )
                        }
                    }
                    if (!usageAccess) {
                        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                        if (intent.resolveActivity(context.packageManager) != null) {
                            SecondaryAction("Открыть доступ к статистике", onClick = { context.startActivity(intent) })
                        }
                    }
                    when {
                        report != null -> {
                            DisclosureAction(
                                label = if (showApps) "Свернуть список" else "Показать приложения",
                                expanded = showApps,
                                onClick = { showApps = !showApps },
                            )
                        }
                        appsError -> {
                            Text(
                                "Не удалось обновить список приложений.",
                                color = colors.error,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            SecondaryAction("Повторить", onClick = { refreshApps++ })
                        }
                        else -> Text(
                            "Обновляем список приложений…",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            if (showApps && report != null) items(report.apps) { info ->
                SectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                        Text(info.label, style = MaterialTheme.typography.titleMedium)
                        info.sizeBytes?.let {
                            Text(
                                "Размер · ${formatBytes(it)}",
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            )
                        }
                        info.cacheBytes?.let {
                            Text(
                                "Кэш · ${formatBytes(it)}",
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            )
                        }
                        info.lastUsedMillis?.let {
                            val date = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.forLanguageTag("ru-RU")).format(Date(it))
                            Text(
                                "Последнее использование · $date",
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            )
                        }
                    }
                    if (info.unused) {
                        StatusBadge("Давно не использовалось", BadgeTone.CAUTION)
                    }
                    val appSettings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", info.packageName, null))
                    if (appSettings.resolveActivity(context.packageManager) != null) {
                        SecondaryAction("Настройки приложения", onClick = { context.startActivity(appSettings) })
                    }
                }
            }
        }
    }
}
