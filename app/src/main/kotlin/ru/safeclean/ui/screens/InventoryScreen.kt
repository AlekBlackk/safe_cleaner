package ru.safeclean.ui.screens

import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.safeclean.core.*
import ru.safeclean.storage.CleanupItem
import ru.safeclean.storage.CleanupKind
import ru.safeclean.storage.ScanPhase
import ru.safeclean.storage.SourceSelection
import ru.safeclean.ui.components.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InventoryScreen(
    model: InventoryViewModel, originalMediaAccess: Boolean, requestOriginals: () -> Unit,
    openHistory: () -> Unit, openTrash: () -> Unit, back: () -> Unit,
    sourcesOnly: Boolean = false, focusCategory: Category? = null,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val cleanup by model.cleanup.collectAsStateWithLifecycle()
    val result = state.result
    val enabled = !state.running && !cleanup.busy
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    var expanded by rememberSaveable { mutableStateOf<Category?>(null) }
    var mode by rememberSaveable { mutableStateOf(FindingsFilter.RECOMMENDATIONS) }
    var detailKey by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmKind by rememberSaveable { mutableStateOf<CleanupKind?>(null) }
    var reviewedPlan by remember { mutableStateOf<List<CleanupItem>>(emptyList()) }
    var selectAction by rememberSaveable { mutableStateOf(false) }
    var preview by remember { mutableStateOf<InventoryEntry?>(null) }
    var showSkips by rememberSaveable { mutableStateOf(false) }
    var acknowledgedOutcome by rememberSaveable { mutableStateOf<Long?>(null) }
    val outcomeRows = cleanup.recent.filter { it.kind != CleanupKind.RESTORE.name }
    val outcomeId = outcomeRows.firstOrNull()?.id
    val showOutcome = !sourcesOnly && !cleanup.busy && outcomeId != null && outcomeId != acknowledgedOutcome
    val closeOutcome: () -> Unit = {
        acknowledgedOutcome = outcomeId
        detailKey = null
    }
    val findings = remember(state.analysis) { state.analysis?.findings.orEmpty().associateBy { it.entry.observationKey } }
    val detail = remember(result, detailKey) { result?.uniqueEntries?.firstOrNull { it.observationKey == detailKey } }
    val plans = remember(state.analysis, cleanup.selected, originalMediaAccess) {
        if (cleanup.selected.isEmpty()) emptyMap()
        else listOf(CleanupKind.TRASH, CleanupKind.CLEAR_PREVIEW).associateWith(model::plan).filterValues { it.isNotEmpty() }
    }
    LaunchedEffect(focusCategory) {
        if (focusCategory != null) {
            mode = FindingsFilter.ALL
            expanded = focusCategory
            detailKey = null
        }
    }

    val confirming = confirmKind
    if (confirming != null) {
        val plan = reviewedPlan.ifEmpty { plans[confirming].orEmpty() }
        if (plan.isNotEmpty()) CleanupConfirmation(plan, onDismiss = {
            confirmKind = null
            reviewedPlan = emptyList()
        }) {
            model.confirm(confirming, plan)
            confirmKind = null
            reviewedPlan = emptyList()
        } else LaunchedEffect(confirming) {
            confirmKind = null
        }
    }
    if (selectAction) AlertDialog(
        onDismissRequest = { selectAction = false },
        title = { Text("Выберите действие") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((kind, items) in plans) {
                    OutlinedButton(onClick = {
                        selectAction = false
                        reviewedPlan = items
                        confirmKind = kind
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("${kind.label()} · ${items.size}")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { selectAction = false }) { Text("Отмена") } },
    )
    preview?.let { ImagePreview(it) { preview = null } }
    BackHandler {
        if (!cleanup.busy) {
            when {
                showOutcome -> closeOutcome()
                detailKey != null -> detailKey = null
                else -> back()
            }
        }
    }

    if (sourcesOnly || !state.running && result == null) {
        SourcesPanel(model, state, originalMediaAccess, requestOriginals, enabled,
            scan = if (sourcesOnly) null else model::scan)
        return
    }

    if (state.running) {
        ScanStatus(state, model::cancel)
        return
    }

    if (showOutcome) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.weight(1f).widthIn(max = 660.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(20.dp)) {
                CleanupSummary(outcomeRows, openHistory, openTrash, enabled)
            }
            Button(onClick = closeOutcome,
                modifier = Modifier.widthIn(max = 660.dp).fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp).heightIn(min = 52.dp)) {
                Text("К результатам")
            }
        }
        return
    }

    fun setSelection(entry: InventoryEntry, checked: Boolean) {
        model.select(entry.id, checked)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 740.dp
        val analysisGroups = remember(result, findings) {
            result?.uniqueEntries.orEmpty().groupBy { findings[it.observationKey]?.category ?: Category.UNKNOWN }
        }
        val orderedCategories = remember(analysisGroups) {
            listOf(Category.PREVIEW_CACHE, Category.EXACT_COPY, Category.SIMILAR_IMAGE, Category.OLD_APK,
                Category.DOWNLOAD, Category.LARGE, Category.EMPTY_DIRECTORY, Category.PACKAGE_REMNANT,
                Category.KEEPER, Category.PROTECTED, Category.UNKNOWN).filter { it in analysisGroups }
        }
        LaunchedEffect(focusCategory, result, mode, expanded) {
            if (focusCategory != null && mode == FindingsFilter.ALL && expanded == focusCategory) {
                val position = orderedCategories.indexOf(focusCategory)
                if (position >= 0) {
                    val headingItems = 2 + (if (outcomeRows.isNotEmpty()) 1 else 0) +
                        (if (result?.skips?.isNotEmpty() == true) 1 else 0) +
                        (if (showSkips) result?.skips.orEmpty().size else 0)
                    listState.scrollToItem(headingItems + position)
                }
            }
        }
        val detailPanel: @Composable (Modifier) -> Unit = { modifier ->
            if (detail != null) {
                val finding = findings[detail.observationKey]
                val operation = finding?.let(model::availableOperation)
                FileDetails(
                    detail, finding, operation, originalMediaAccess, cleanup.selected.contains(detail.id), enabled,
                    close = { detailKey = null },
                    protect = { detailKey = null; model.protect(detail) },
                    select = { setSelection(detail, it) },
                    preview = { preview = detail },
                    modifier = modifier,
                )
            }
        }
        Column(Modifier.widthIn(max = if (wide) 1080.dp else 660.dp).fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (wide || detail == null) {
                    LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = listState, contentPadding = PaddingValues(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            val title = when {
                                result?.cancelled == true -> "Проверка остановлена"
                                result?.skips?.isNotEmpty() == true -> "Частичный результат"
                                else -> "Проверка завершена"
                            }
                            Text(title, style = MaterialTheme.typography.titleLarge)
                            Text("Проверено объектов: ${result?.uniqueEntries?.size ?: 0}",
                                style = MaterialTheme.typography.bodyMedium)
                            if (result?.cancelled == true)
                                Text("Показаны объекты, найденные до остановки.")
                            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            cleanup.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            if (cleanup.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                            if (state.mediaEnabled && Build.VERSION.SDK_INT >= 29 && !originalMediaAccess &&
                                result?.cancelled != true) {
                                TextButton(onClick = requestOriginals, enabled = enabled) {
                                    Text("Разрешить проверку оригиналов")
                                }
                            }
                        }
                        if (outcomeRows.isNotEmpty()) item {
                            TextButton(onClick = { acknowledgedOutcome = null }) { Text("Показать итог очистки") }
                        }
                        if (result?.skips?.isNotEmpty() == true) {
                            item {
                                TextButton(onClick = { showSkips = !showSkips }) {
                                    Text(if (showSkips) "Скрыть пропуски" else "Пропуски · ${result.skips.size}")
                                }
                            }
                            if (showSkips) items(result.skips) { skip ->
                                Column {
                                    Text(skip.reason.label(), style = MaterialTheme.typography.titleMedium)
                                    Text(skip.location(), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        if (findings.isNotEmpty()) item {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FindingsFilter.entries.forEach { filter ->
                                    FilterChip(mode == filter, {
                                        mode = filter
                                        expanded = null
                                    }, label = { Text(filter.label) }, modifier = Modifier.heightIn(min = 48.dp))
                                }
                            }
                        }
                        val visible = orderedCategories.mapNotNull { category ->
                            val entries = analysisGroups[category].orEmpty().filter {
                                val finding = findings[it.observationKey]
                                when (mode) {
                                    FindingsFilter.RECOMMENDATIONS -> if (findings.isEmpty()) true
                                        else finding?.let { item -> item.level != SafetyLevel.PROTECTED && item.category != Category.UNKNOWN } == true
                                    FindingsFilter.PROTECTED -> finding?.level == SafetyLevel.PROTECTED
                                    FindingsFilter.ALL -> true
                                }
                            }
                            if (entries.isEmpty()) null else category to entries
                        }
                        if (visible.isEmpty()) item {
                            Text(when {
                                result?.cancelled == true && result.uniqueEntries.isEmpty() ->
                                    "До остановки проверки объекты не найдены."
                                result?.uniqueEntries.isNullOrEmpty() -> "В проверенной области нет объектов."
                                mode == FindingsFilter.PROTECTED -> "В этой проверке нет защищённых объектов."
                                mode == FindingsFilter.RECOMMENDATIONS && findings.values.any { it.level == SafetyLevel.PROTECTED } ->
                                    "Рекомендаций для очистки нет. Защищённые объекты доступны на вкладке «Защищено»."
                                else -> "В этой проверке нет рекомендаций."
                            })
                        }
                        for ((category, entries) in visible) {
                            item(key = "category-${category.name}") {
                                CategoryRow(category.label(),
                                    entries.groupSummary(),
                                    expanded == category,
                                ) { expanded = if (expanded == category) null else category }
                            }
                            if (expanded == category) items(entries, key = { it.observationKey }) { entry ->
                                val finding = findings[entry.observationKey]
                                val operation = finding?.let(model::availableOperation)
                                FileCard(entry, finding, entry.id in cleanup.selected, enabled,
                                    onOpen = { detailKey = entry.observationKey },
                                    onSelect = if (operation == null) null else { checked -> setSelection(entry, checked) },
                                )
                            }
                        }
                    }
                }
                if (wide && detail != null) VerticalDivider()
                detailPanel(Modifier.weight(1f).fillMaxHeight())
            }
            if (plans.isNotEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val selected = plans.values.flatten()
                        val size = selected.sumOf { it.entry.sizeBytes ?: 0L }
                        Text("Выбрано: ${selected.size} · ${formatBytes(size)}", style = MaterialTheme.typography.labelLarge)
                        Button(onClick = {
                            if (plans.size == 1) {
                                val (kind, items) = plans.entries.single()
                                reviewedPlan = items
                                confirmKind = kind
                            } else selectAction = true
                        }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                            Text(if (plans.size == 1) plans.keys.single().label() else "Продолжить")
                        }
                    }
                }
            } else if (detail == null) {
                OutlinedButton(onClick = model::scan, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp).heightIn(min = 48.dp)) {
                    Text("Повторить сканирование")
                }
            }
        }
    }
}

private enum class FindingsFilter(val label: String) {
    RECOMMENDATIONS("К проверке"), PROTECTED("Защищено"), ALL("Все"),
}

@Composable
private fun SourcesPanel(
    model: InventoryViewModel, state: InventoryState, originalMediaAccess: Boolean, requestOriginals: () -> Unit,
    enabled: Boolean, scan: (() -> Unit)?,
) {
    val chooseTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) model.addTree(it)
    }
    val mediaAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.setMedia(true)
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f).widthIn(max = 620.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Папки", style = MaterialTheme.typography.titleLarge)
            if (state.trees.isEmpty()) Text("Выбранные папки появятся здесь.")
            for (uri in state.trees) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(SourceSelection.treeLabel(uri), style = MaterialTheme.typography.titleMedium)
                        if (uri in state.unavailableTrees) Text("Доступ отозван", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { model.removeTree(uri) }, enabled = enabled) { Text("Убрать") }
                }
            }
            OutlinedButton(onClick = { chooseTree.launch(null) }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Добавить папку")
            }
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Медиатека", style = MaterialTheme.typography.titleLarge)
                    Text("Фотографии, видео и аудио", style = MaterialTheme.typography.bodyMedium)
                }
                Switch(state.mediaEnabled, onCheckedChange = {
                    if (it) mediaAccess.launch(SourceSelection.mediaPermissions()) else model.setMedia(false)
                }, enabled = enabled)
            }
            if (state.mediaEnabled && !state.fullMediaAccess) {
                Text("Android разрешает проверять только доступную часть медиатеки.")
                TextButton(onClick = { mediaAccess.launch(SourceSelection.mediaPermissions()) }, enabled = enabled) {
                    Text("Изменить доступ")
                }
            }
            if (state.mediaEnabled && Build.VERSION.SDK_INT >= 29 && !originalMediaAccess)
                TextButton(onClick = requestOriginals, enabled = enabled) { Text("Разрешить проверку оригиналов") }
            HorizontalDivider()
            Text("Эскизы SafeClean", style = MaterialTheme.typography.titleLarge)
            Text("Приложение всегда проверяет собственные эскизы.")
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (scan != null) Button(onClick = scan, enabled = enabled,
            modifier = Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                .heightIn(min = 52.dp)) {
            Text("Сканировать")
        }
    }
}

@Composable
private fun ScanStatus(state: InventoryState, cancel: () -> Unit) {
    var stopping by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f).widthIn(max = 620.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    ScanIndicator()
                    val phase = when (state.phase) {
                        ScanPhase.LISTING -> "Читаем файлы и папки"
                        ScanPhase.ANALYSIS -> "Проверяем содержимое"
                        ScanPhase.APPLICATIONS -> "Читаем данные о приложениях"
                    }
                    Text(if (stopping) "Останавливаем проверку…" else phase,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleLarge)
                    Text("Найдено объектов: ${state.count}")
                }
            }
        }
        OutlinedButton(onClick = { stopping = true; cancel() }, enabled = !stopping,
            modifier = Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)
                .heightIn(min = 52.dp)) { Text("Остановить") }
    }
}

@Composable
private fun FileDetails(
    entry: InventoryEntry, finding: Finding?, operation: CleanupKind?, originalAccess: Boolean,
    selected: Boolean, enabled: Boolean, close: () -> Unit, protect: () -> Unit,
    select: (Boolean) -> Unit, preview: () -> Unit, modifier: Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = close) { Text("К списку") }
        Text(entry.displayName, style = MaterialTheme.typography.headlineSmall)
        Text(entry.sizeLabel, style = MaterialTheme.typography.titleMedium)
        Text("Расположение", style = MaterialTheme.typography.labelLarge)
        Text(entry.locationLabel())
        if (entry.mimeType?.startsWith("image/") == true && entry.id.kind != SourceKind.PREVIEW_CACHE)
            OutlinedButton(onClick = preview, modifier = Modifier.heightIn(min = 48.dp)) { Text("Посмотреть изображение") }
        if (finding != null) {
            HorizontalDivider()
            FindingStatus(finding, operation != null)
            Text(finding.explanation)
            finding.duplicate?.keeper?.let { keeper ->
                Text("Останется", style = MaterialTheme.typography.labelLarge)
                Text(keeper.displayName, style = MaterialTheme.typography.titleMedium)
                Text(keeper.locationLabel())
            }
            when (operation) {
                CleanupKind.TRASH -> Text("Файл можно восстановить из корзины, пока Android его хранит.")
                CleanupKind.CLEAR_PREVIEW -> Text("Эскиз удаляется сразу. SafeClean сможет создать его заново.")
                CleanupKind.RESTORE -> Unit
                null -> when {
                    finding.level == SafetyLevel.PROTECTED -> Unit
                    finding.category == Category.EMPTY_DIRECTORY ->
                        Text("Удаление папки недоступно: её содержимое может измениться после проверки.")
                    finding.category == Category.EXACT_COPY || finding.category in manualCleanupCategories ->
                        Text(when {
                            entry.id.kind == SourceKind.SAF -> "Провайдер папки не гарантирует удаление проверенного объекта."
                            entry.id.kind == SourceKind.MEDIA_STORE && Build.VERSION.SDK_INT >= 30 && !originalAccess ->
                                "Для корзины нужен доступ к оригиналам. Android запрашивает его как доступ к геоданным медиа."
                            else -> "Действие недоступно для этого источника."
                        })
                }
            }
            if (finding.level != SafetyLevel.PROTECTED) OutlinedButton(onClick = protect, enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Защитить") }
            if (operation != null) Button(onClick = { select(!selected) }, enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (selected) "Снять выбор" else "Выбрать файл")
            }
        }
    }
}

private fun SkipReason.label() = when (this) {
    SkipReason.ACCESS_DENIED -> "Доступ ограничен"
    SkipReason.DISAPPEARED -> "Объект исчез"
    SkipReason.READ_FAILURE -> "Ошибка чтения"
    SkipReason.INCOMPLETE -> "Провайдер вернул часть данных"
}

private fun InventorySkip.location(): String = when (scope.kind) {
    SourceKind.PREVIEW_CACHE -> "Эскизы SafeClean"
    SourceKind.MEDIA_STORE -> "Медиатека Android · ${Uri.decode(uri)}"
    SourceKind.SAF -> {
        val target = Uri.parse(uri)
        runCatching { DocumentsContract.getDocumentId(target) }.getOrNull()
            ?: runCatching { DocumentsContract.getTreeDocumentId(target) }.getOrNull()
            ?: Uri.decode(uri)
    }
}

internal fun InventoryEntry.locationLabel(): String = when (id.kind) {
    SourceKind.PREVIEW_CACHE -> "Локальные эскизы SafeClean"
    SourceKind.MEDIA_STORE -> relativePath?.trimEnd('/')?.takeIf(String::isNotBlank) ?: "Медиатека Android"
    SourceKind.SAF -> {
        val tree = runCatching { SourceSelection.treeLabel(scope.uri) }.getOrDefault("Выбранная папка")
        val document = runCatching { DocumentsContract.getDocumentId(Uri.parse(id.uri)) }.getOrNull()
        document?.substringBeforeLast('/', "")?.takeIf(String::isNotBlank) ?: tree
    }
}



private fun List<InventoryEntry>.groupSummary(): String {
    val files = filterNot { it.isDirectory }
    val directories = size - files.size
    return buildList {
        if (directories > 0) add("Папок: $directories")
        if (files.isNotEmpty()) {
            add("Файлов: ${files.size}")
            if (files.any { it.sizeBytes != null }) add(formatBytes(files.sumOf { it.sizeBytes ?: 0L }))
        }
    }.joinToString(" · ")
}
