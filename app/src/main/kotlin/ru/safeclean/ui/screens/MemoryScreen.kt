package ru.safeclean.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.safeclean.core.Category
import ru.safeclean.storage.AppListFilter
import ru.safeclean.storage.AppUsage
import ru.safeclean.storage.AppsReport
import ru.safeclean.storage.AppsSummary
import ru.safeclean.storage.StorageBreakdown
import ru.safeclean.storage.activeTrashSnapshot
import ru.safeclean.storage.filterAndSortApps
import ru.safeclean.storage.summarizeApps
import ru.safeclean.ui.components.AppIcon
import ru.safeclean.ui.components.BadgeTone
import ru.safeclean.ui.components.CategoryMap
import ru.safeclean.ui.components.DisclosureAction
import ru.safeclean.ui.components.Glyph
import ru.safeclean.ui.components.MapSegment
import ru.safeclean.ui.components.SecondaryAction
import ru.safeclean.ui.components.SectionCard
import ru.safeclean.ui.components.StatusBadge
import ru.safeclean.ui.components.formatBytes
import ru.safeclean.ui.components.rememberAppIcon
import ru.safeclean.ui.theme.SafeCleanRadii
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle
import ru.safeclean.ui.theme.categoryColor
import ru.safeclean.ui.theme.categoryPalette
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private const val INITIAL_VISIBLE_APPS = 5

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

internal fun pluralFiles(count: Int): String {
    val magnitude = abs(count)
    val mod100 = magnitude % 100
    val mod10 = magnitude % 10
    val noun = when {
        mod100 in 11..14 -> "файлов"
        mod10 == 1 -> "файл"
        mod10 in 2..4 -> "файла"
        else -> "файлов"
    }
    return "$count $noun"
}

@Composable
internal fun MemoryScreen(
    volume: VolumeState,
    refreshVolume: () -> Unit,
    state: InventoryState,
    cleanup: CleanupState,
    model: InventoryViewModel,
    openCategory: (Category) -> Unit,
    openTrash: () -> Unit,
    scan: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val context = LocalContext.current
    val entries = remember(state.analysis) { state.analysis?.findings.orEmpty().filterNot { it.entry.isDirectory } }
    val groups = remember(entries) {
        val categories = fileDisplayCategories(entries)
        entries.groupBy { categories.getValue(it.entry.observationKey) }.toList()
            .sortedByDescending { (_, findings) -> findings.sumOf { it.entry.sizeBytes ?: 0L } }
    }
    val trash = remember(cleanup.history) { activeTrashSnapshot(cleanup.history) }

    var usageAccess by remember { mutableStateOf(model.hasApplicationUsageAccess()) }
    var appsReport by remember { mutableStateOf<AppsReport?>(null) }
    var appsError by remember { mutableStateOf(false) }
    var breakdown by remember { mutableStateOf<StorageBreakdown?>(null) }
    var breakdownError by remember { mutableStateOf(false) }
    var appsTick by remember { mutableIntStateOf(0) }
    var breakdownTick by remember { mutableIntStateOf(0) }

    var filter by rememberSaveable { mutableStateOf(AppListFilter.BY_SIZE) }
    var query by rememberSaveable { mutableStateOf("") }
    var showAllApps by rememberSaveable { mutableStateOf(false) }

    val coroutineScope = rememberCoroutineScope()
    LifecycleResumeEffect(appsTick) {
        val hasAccess = model.hasApplicationUsageAccess()
        usageAccess = hasAccess
        refreshVolume()
        if (!hasAccess) {
            appsReport = null
            appsError = false
            breakdown = null
            breakdownError = false
            onPauseOrDispose { }
        } else {
            appsError = false
            val signal = CancellationSignal()
            val request = coroutineScope.launch {
                try {
                    val report = model.readApplicationUsage(signal)
                    if (!isActive) return@launch
                    val stillAllowed = model.hasApplicationUsageAccess()
                    usageAccess = stillAllowed
                    if (!stillAllowed) {
                        appsReport = null
                        appsError = false
                        breakdown = null
                        breakdownError = false
                    } else {
                        appsReport = report.takeIf { it.usageAccess }
                        appsError = appsReport == null
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: OperationCanceledException) {
                    if (isActive && !signal.isCanceled) appsError = true
                } catch (_: RuntimeException) {
                    if (isActive) appsError = true
                }
            }
            onPauseOrDispose {
                request.cancel()
                signal.cancel()
            }
        }
    }

    LaunchedEffect(volume, usageAccess, breakdownTick) {
        if (!usageAccess || volume !is VolumeState.Ready) {
            if (!usageAccess) breakdown = null
            breakdownError = false
            return@LaunchedEffect
        }
        breakdownError = false
        val signal = CancellationSignal()
        // Пробрасываем отмену корутины в CancellationSignal, чтобы прервать цикл чтения UID на IO.
        val cancelHook = coroutineContext[Job]?.invokeOnCompletion { signal.cancel() }
        try {
            val result = model.readStorageBreakdown(volume.capacity, signal)
            if (coroutineContext.isActive) {
                breakdown = result
                breakdownError = result == null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OperationCanceledException) {
            if (coroutineContext.isActive && !signal.isCanceled) breakdownError = true
        } catch (_: RuntimeException) {
            if (coroutineContext.isActive) breakdownError = true
        } finally {
            cancelHook?.dispose()
            signal.cancel()
        }
    }

    val report = appsReport
    val summary = remember(report) { report?.let { summarizeApps(it.apps) } }
    val filteredApps = remember(report, filter, query) {
        report?.let { filterAndSortApps(it.apps, filter, query) }.orEmpty()
    }
    val visibleApps = remember(filteredApps, query, showAllApps) {
        if (query.isNotBlank() || showAllApps) filteredApps else filteredApps.take(INITIAL_VISIBLE_APPS)
    }
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.forLanguageTag("ru-RU")) }

    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 680.dp).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = SafeCleanSpacing.screenHorizontal,
                end = SafeCleanSpacing.screenHorizontal,
                top = SafeCleanSpacing.screenTop,
                bottom = SafeCleanSpacing.screenBottom,
            ),
        ) {
            item(key = "storage_card") {
                DeviceStorageCard(
                    volume = volume,
                    usageAccess = usageAccess,
                    breakdown = breakdown,
                    breakdownError = breakdownError,
                    isDark = isDark,
                    refreshVolume = refreshVolume,
                    retryBreakdown = { breakdownTick++ },
                    modifier = Modifier.padding(bottom = SafeCleanSpacing.sectionGap),
                )
            }

            if (trash.items.isNotEmpty()) {
                item(key = "trash_card") {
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
                    SectionCard(
                        onClick = openTrash,
                        modifier = Modifier.padding(bottom = SafeCleanSpacing.sectionGap),
                    ) {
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

            item(key = "findings_card") {
                FoundFilesCard(
                    state = state,
                    entries = entries,
                    groups = groups,
                    isDark = isDark,
                    openCategory = openCategory,
                    scan = scan,
                    modifier = Modifier.padding(bottom = if (usageAccess) SafeCleanSpacing.sectionGap else 0.dp),
                )
            }

            if (usageAccess) {
                item(key = "apps_header") {
                    AppsSectionHeaderCard(
                        report = report,
                        summary = summary,
                        appsError = appsError,
                        filter = filter,
                        query = query,
                        filteredEmpty = filteredApps.isEmpty(),
                        onFilterChange = { filter = it },
                        onQueryChange = { query = it },
                        onRetry = { appsTick++ },
                        modifier = Modifier.padding(
                            bottom = if (report != null && filteredApps.isNotEmpty()) SafeCleanSpacing.titleToContent else 0.dp,
                        ),
                    )
                }

                if (report != null && filteredApps.isNotEmpty()) {
                    items(visibleApps, key = { it.packageName }) { info ->
                        AppUsageRow(
                            info = info,
                            filter = filter,
                            dateFormat = dateFormat,
                            onClick = {
                                val intent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", info.packageName, null),
                                )
                                try {
                                    context.startActivity(intent)
                                } catch (_: ActivityNotFoundException) {
                                }
                            },
                        )
                    }

                    if (query.isBlank() && filteredApps.size > INITIAL_VISIBLE_APPS) {
                        item(key = "apps_disclosure") {
                            DisclosureAction(
                                label = if (showAllApps) "Свернуть" else "Показать все (${filteredApps.size})",
                                expanded = showAllApps,
                                onClick = { showAllApps = !showAllApps },
                                modifier = Modifier.padding(top = SafeCleanSpacing.itemGap),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceStorageCard(
    volume: VolumeState,
    usageAccess: Boolean,
    breakdown: StorageBreakdown?,
    breakdownError: Boolean,
    isDark: Boolean,
    refreshVolume: () -> Unit,
    retryBreakdown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    SectionCard(large = true, modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
            Text("Память устройства", style = MaterialTheme.typography.titleLarge)
            if (volume is VolumeState.Ready) {
                Text(
                    "Занято ${formatBytes(volume.capacity.usedBytes)} из ${formatBytes(volume.capacity.totalBytes)} · свободно ${formatBytes(volume.capacity.freeBytes)}",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                )
            }
        }
        when (volume) {
            VolumeState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            VolumeState.Unavailable -> {
                Text(
                    "Не удалось прочитать объём памяти",
                    color = colors.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                SecondaryAction("Повторить", onClick = refreshVolume)
            }
            is VolumeState.Ready -> {
                if (!usageAccess) {
                    Text(
                        "Для разбивки по категориям и списка приложений с размерами и кэшем нужен доступ к статистике Android.",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val usageIntent = remember { Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS) }
                    val canOpenSettings = remember(context) {
                        usageIntent.resolveActivity(context.packageManager) != null
                    }
                    if (canOpenSettings) {
                        SecondaryAction(
                            "Выдать доступ к статистике",
                            onClick = {
                                try {
                                    context.startActivity(usageIntent)
                                } catch (_: ActivityNotFoundException) {
                                }
                            },
                        )
                    }
                } else if (breakdown != null) {
                    val segments = remember(breakdown, isDark, colors.outlineVariant) {
                        val palette = categoryPalette(isDark)
                        listOf(
                            MapSegment("Приложения", breakdown.appsBytes, palette[0]),
                            MapSegment("Фото", breakdown.imageBytes, palette[1]),
                            MapSegment("Видео", breakdown.videoBytes, palette[2]),
                            MapSegment("Аудио", breakdown.audioBytes, palette[3]),
                            MapSegment("Система и прочее", breakdown.otherBytes, palette[5]),
                            MapSegment("Свободно", breakdown.freeBytes, colors.outlineVariant),
                        ).filter { it.title == "Свободно" || (it.size ?: 0L) > 0L }
                    }
                    CategoryMap(segments = segments, onSelect = null)
                } else if (breakdownError) {
                    Text(
                        "Не удалось прочитать разбивку памяти.",
                        color = colors.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    SecondaryAction("Повторить", onClick = retryBreakdown)
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun FoundFilesCard(
    state: InventoryState,
    entries: List<ru.safeclean.core.Finding>,
    groups: List<Pair<Category, List<ru.safeclean.core.Finding>>>,
    isDark: Boolean,
    openCategory: (Category) -> Unit,
    scan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    SectionCard(large = true, modifier = modifier) {
        if (groups.isEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                Text("Найденные файлы", style = MaterialTheme.typography.titleLarge)
                Text(
                    when {
                        state.result == null ->
                            "После проверки здесь появятся категории: дубликаты, крупные файлы, загрузки и APK."
                        state.result.cancelled ->
                            "Сканирование остановлено до классификации файлов."
                        else ->
                            "В проверенной области нет классифицированных файлов."
                    },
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
            val summaryLine = if (entries.any { it.entry.sizeBytes != null }) {
                "${pluralFiles(entries.size)} · ${formatBytes(known)}"
            } else {
                pluralFiles(entries.size)
            }
            Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                Text("Найденные файлы", style = MaterialTheme.typography.titleLarge)
                Text(
                    summaryLine,
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                )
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
                    title = category.label(),
                    size = sizes.takeIf { it.isNotEmpty() }?.sum(),
                    color = categoryColor(category, isDark),
                    subtitle = pluralFiles(findings.size),
                )
            }) { index -> openCategory(groups[index].first) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppsSectionHeaderCard(
    report: AppsReport?,
    summary: AppsSummary?,
    appsError: Boolean,
    filter: AppListFilter,
    query: String,
    filteredEmpty: Boolean,
    onFilterChange: (AppListFilter) -> Unit,
    onQueryChange: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    SectionCard(large = true, modifier = modifier) {
        Text("Приложения", style = MaterialTheme.typography.titleLarge)
        when {
            report == null && !appsError -> {
                Text(
                    "Обновляем список приложений…",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            appsError -> {
                Text(
                    "Не удалось обновить список приложений.",
                    color = colors.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                SecondaryAction("Повторить", onClick = onRetry)
            }
            report != null && summary != null -> {
                Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                    val countLine = if (summary.totalSizeBytes > 0L) {
                        "Приложений: ${summary.count} · ${formatBytes(summary.totalSizeBytes)}"
                    } else {
                        "Приложений: ${summary.count}"
                    }
                    Text(
                        countLine,
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                    )
                    if (summary.totalCacheBytes > 0L) {
                        Text(
                            "Кэш: ${formatBytes(summary.totalCacheBytes)}",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                        )
                    }
                    if (summary.unusedCount > 0) {
                        Text(
                            "Давно не открывались: ${summary.unusedCount}",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                    verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                ) {
                    FilterChip(
                        selected = filter == AppListFilter.BY_SIZE,
                        onClick = { onFilterChange(AppListFilter.BY_SIZE) },
                        label = { Text("По размеру") },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                    FilterChip(
                        selected = filter == AppListFilter.BY_CACHE,
                        onClick = { onFilterChange(AppListFilter.BY_CACHE) },
                        label = { Text("По кэшу") },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                    FilterChip(
                        selected = filter == AppListFilter.UNUSED,
                        onClick = { onFilterChange(AppListFilter.UNUSED) },
                        label = {
                            Text(
                                if (summary.unusedCount > 0) "Неиспользуемые · ${summary.unusedCount}"
                                else "Неиспользуемые",
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
                if (report.apps.size > INITIAL_VISIBLE_APPS || query.isNotEmpty()) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        placeholder = { Text("Поиск приложений") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(SafeCleanRadii.field),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        leadingIcon = { AppIcon(Glyph.SEARCH) },
                        trailingIcon = if (query.isEmpty()) null else {
                            {
                                IconButton(onClick = { onQueryChange("") }) {
                                    AppIcon(Glyph.CLOSE, "Очистить поиск")
                                }
                            }
                        },
                    )
                }
                if (filteredEmpty) {
                    val emptyMessage = when {
                        query.isNotBlank() -> "Ничего не найдено"
                        filter == AppListFilter.BY_CACHE -> "Нет приложений с кэшем"
                        filter == AppListFilter.UNUSED -> "Нет приложений, которые давно не открывались"
                        else -> "Нет доступных приложений"
                    }
                    Text(
                        emptyMessage,
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppUsageRow(
    info: AppUsage,
    filter: AppListFilter,
    dateFormat: DateFormat,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val icon = rememberAppIcon(info.packageName)
    val formattedDate = remember(info.lastUsedMillis) {
        info.lastUsedMillis?.let { dateFormat.format(Date(it)) }
    }
    val subtitle = when (filter) {
        AppListFilter.BY_SIZE -> listOfNotNull(
            info.cacheBytes?.takeIf { it > 0L }?.let { "Кэш ${formatBytes(it)}" },
            formattedDate,
        ).joinToString(" · ")
        AppListFilter.BY_CACHE -> listOfNotNull(
            info.sizeBytes?.let { "Всего ${formatBytes(it)}" },
            formattedDate,
        ).joinToString(" · ")
        AppListFilter.UNUSED -> listOfNotNull(
            formattedDate?.let { "Открывалось $it" },
            info.cacheBytes?.takeIf { it > 0L }?.let { "Кэш ${formatBytes(it)}" },
        ).joinToString(" · ")
    }
    val primaryBytes = if (filter == AppListFilter.BY_CACHE) info.cacheBytes else info.sizeBytes

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Image(
                    bitmap = icon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
            } else {
                Surface(
                    modifier = Modifier.size(40.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AppIcon(Glyph.FILE)
                    }
                }
            }
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap),
            ) {
                Text(
                    info.label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (info.unused && filter != AppListFilter.UNUSED) {
                    StatusBadge("Давно не использовалось", BadgeTone.CAUTION)
                }
            }
            if (primaryBytes != null) {
                Text(
                    formatBytes(primaryBytes),
                    style = MaterialTheme.typography.labelLarge.merge(TabularNumberStyle),
                )
            }
            AppIcon(Glyph.NEXT)
        }
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
    }
}
