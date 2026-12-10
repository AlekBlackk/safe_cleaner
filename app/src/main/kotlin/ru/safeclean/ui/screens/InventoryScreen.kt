package ru.safeclean.ui.screens

import android.net.Uri
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.delay
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import ru.safeclean.core.*
import ru.safeclean.storage.CleanupItem
import ru.safeclean.storage.CleanupKind
import ru.safeclean.storage.ScanPhase
import ru.safeclean.storage.SourceSelection
import ru.safeclean.storage.activeTrashSnapshot
import ru.safeclean.storage.hasMediaMimeType
import ru.safeclean.ui.components.*
import ru.safeclean.ui.theme.SafeCleanRadii
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InventoryScreen(
    model: InventoryViewModel, originalMediaAccess: Boolean, requestOriginals: () -> Unit,
    openTrash: () -> Unit, back: () -> Unit,
    sourcesOnly: Boolean = false, focusCategory: Category? = null, focusRequest: Int = 0,
    clearFocusCategory: () -> Unit,
    waitingForAccess: Boolean, retry: () -> Unit,
    requestStorage: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val cleanup by model.cleanup.collectAsStateWithLifecycle()
    val updateMediaAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.startWithMediaAccess(preserveLocation = true)
    }
    val result = state.result
    val enabled = !state.running && !cleanup.busy
    val listState = rememberLazyListState()
    var groupByType by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var fileType by rememberSaveable { mutableStateOf<FileType?>(null) }
    var recommendation by rememberSaveable { mutableStateOf<RecommendationFilter?>(null) }
    var sort by rememberSaveable { mutableStateOf(ResultSort.SIZE_LARGEST) }
    var detailKey by rememberSaveable { mutableStateOf<String?>(null) }
    var singleFile by remember { mutableStateOf<ObjectId?>(null) }
    var reviewedPlan by remember { mutableStateOf<List<CleanupItem>>(emptyList()) }
    var preview by remember { mutableStateOf<InventoryEntry?>(null) }
    var comparison by remember { mutableStateOf<InventoryEntry?>(null) }
    var showScanDetails by rememberSaveable { mutableStateOf(false) }
    val filtered = focusCategory != null || recommendation != null || fileType != null || query.isNotBlank()
    fun resetFilters() {
        query = ""
        fileType = null
        recommendation = null
        clearFocusCategory()
        listState.requestScrollToItem(0)
    }
    val findings = remember(state.analysis) { state.analysis?.findings.orEmpty().associateBy { it.entry.observationKey } }
    val displayCategories = remember(findings) { fileDisplayCategories(findings.values) }
    val mediaObservations = remember(result) {
        result?.entries.orEmpty().filter { it.id.kind == SourceKind.MEDIA_STORE }.groupBy { it.observationKey }
    }
    val detail = remember(result, detailKey) { result?.uniqueEntries?.firstOrNull { it.observationKey == detailKey } }
    val trashCount = remember(cleanup.history) { activeTrashSnapshot(cleanup.history).items.size }
    val selectedPlan = remember(state.result, state.analysis, cleanup.selected, originalMediaAccess, state.fullStorageAccess) {
        if (cleanup.selected.isEmpty()) emptyList() else model.trashPlan()
    }
    val selectionMode = cleanup.selected.isNotEmpty()
    var appliedFocusRequest by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(detailKey, detail, result) {
        if (detailKey != null && result != null && detail == null) {
            detailKey = null
        }
    }
    LaunchedEffect(state.startedAt, state.running) {
        if (!sourcesOnly && state.running && !state.preserveLocationOnScan) {
            query = ""
            fileType = null
            recommendation = null
            detailKey = null
            showScanDetails = false
            listState.requestScrollToItem(0)
        }
    }
    LaunchedEffect(focusCategory, focusRequest) {
        if (!sourcesOnly && focusCategory != null && appliedFocusRequest != focusRequest) {
            appliedFocusRequest = focusRequest
            query = ""
            fileType = null
            recommendation = null
            detailKey = null
            listState.requestScrollToItem(0)
        }
    }
    if (reviewedPlan.isNotEmpty()) {
        val plan = reviewedPlan
        CleanupConfirmation(plan, onDismiss = {
            reviewedPlan = emptyList()
            singleFile = null
        }) {
            model.confirmTrash(plan, singleFile)
            reviewedPlan = emptyList()
            singleFile = null
        }
    }
    preview?.let {
        ImagePreview(it, comparison) {
            preview = null
            comparison = null
        }
    }
    BackHandler {
        if (!cleanup.busy) {
            when {
                detailKey != null -> detailKey = null
                !sourcesOnly && selectionMode -> model.clearSelection()
                else -> back()
            }
        }
    }

    if (sourcesOnly) {
        SourcesPanel(model, state, originalMediaAccess, requestOriginals, enabled)
        return
    }

    if (!state.running && (result == null || waitingForAccess)) {
        ScanMessage(
            if (waitingForAccess) "Ожидаем разрешение Android" else "Проверка файлов",
            state.error,
            if (waitingForAccess) null else "Сканировать", retry,
        )
        return
    }

    if (state.running) {
        ScanStatus(state, model::cancel)
        return
    }

    val visible = remember(result, findings, displayCategories, query, fileType, recommendation, focusCategory, sort) {
        val search = query.trim()
        result?.uniqueEntries.orEmpty().filter { entry ->
            val finding = findings[entry.observationKey]
            val category = displayCategories[entry.observationKey] ?: Category.UNKNOWN
            (fileType == null || entry.fileType == fileType) &&
                (focusCategory == null || !entry.isDirectory && category == focusCategory) &&
                (recommendation == null || recommendation?.matches(finding, category) == true) &&
                (entry.name.contains(search, ignoreCase = true) || entry.displayName.contains(search, ignoreCase = true))
        }.sortedForResults(sort.field, sort.ascending)
    }

    fun setSelection(entry: InventoryEntry, checked: Boolean) {
        model.select(entry.id, checked)
    }

    BoxWithConstraints(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 740.dp
        val groups = remember(visible, groupByType) {
            if (groupByType) visible.groupBy { it.fileType } else emptyMap()
        }
        val fileRow: @Composable (InventoryEntry) -> Unit = { entry ->
            val finding = findings[entry.observationKey]
            val operation = model.availableOperation(entry, finding, mediaObservations[entry.observationKey].orEmpty())
            FileCard(entry, finding, entry.id in cleanup.selected, selectionMode, enabled,
                onOpen = { detailKey = entry.observationKey },
                onSelect = if (operation == null) null else { checked -> setSelection(entry, checked) },
            )
        }
        val detailPanel: @Composable (Modifier) -> Unit = { modifier ->
            if (detail != null) {
                val finding = findings[detail.observationKey]
                val mediaAliases = mediaObservations[detail.observationKey].orEmpty()
                val operation = model.availableOperation(detail, finding, mediaAliases)
                val recommended = finding != null && model.recommendsCleanup(finding, mediaAliases)
                val mediaEntry = detail.id.kind == SourceKind.MEDIA_STORE || mediaAliases.isNotEmpty()
                val needsMediaHelp = operation == null && !detail.isDirectory &&
                    (mediaEntry || detail.hasMediaMimeType()) && Build.VERSION.SDK_INT >= 30
                val mediaAccess: Pair<String, () -> Unit>? = if (needsMediaHelp) {
                    when {
                        !state.mediaEnabled || (!mediaEntry && !model.hasFullMediaPermission(detail)) ->
                            "Разрешить доступ к медиа" to {
                                updateMediaAccess.launch(SourceSelection.mediaPermissions(detail))
                            }
                        else -> null
                    }
                } else null
                val similar = remember(result, finding?.similarTo) {
                    result?.uniqueEntries?.firstOrNull { it.id == finding?.similarTo }
                }
                val canKeep = remember(detail.id, state.analysis, originalMediaAccess, state.fullStorageAccess) {
                    finding?.duplicate != null && model.canChooseDuplicateKeeper(detail.id)
                }
                fun beginTrash() {
                    val items = model.trashPlan(setOf(detail.id))
                    if (items.isEmpty()) return
                    singleFile = detail.id
                    reviewedPlan = items
                }
                FileDetails(
                    detail, finding, operation, cleanup.selected.contains(detail.id), enabled,
                    showCloseButton = wide,
                    close = { detailKey = null },
                    select = { setSelection(detail, it) },
                    cleanup = ::beginTrash,
                    preview = { preview = detail },
                    keep = if (canKeep) {
                        { model.keepDuplicate(detail.id)?.let { detailKey = it } }
                    } else null,
                    mediaAccess = mediaAccess,
                    mediaUnavailable = needsMediaHelp && mediaAccess == null,
                    recommended = recommended,
                    compare = similar?.takeIf { it.supportsPreview }?.let { other ->
                        { comparison = other; preview = detail }
                    },
                    modifier = modifier,
                )
            }
        }
        Column(Modifier.widthIn(max = if (wide) 1080.dp else 660.dp).fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (wide || detail == null) {
                    LazyColumn(
                        Modifier.weight(1f).fillMaxHeight(),
                        state = listState,
                        contentPadding = PaddingValues(
                            start = SafeCleanSpacing.screenHorizontal,
                            end = SafeCleanSpacing.screenHorizontal,
                            top = SafeCleanSpacing.titleToContent,
                            bottom = SafeCleanSpacing.screenBottom,
                        ),
                    ) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(bottom = SafeCleanSpacing.itemGap),
                                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                            ) {
                                FlowRow(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                                ) {
                                    val total = result?.uniqueEntries?.size ?: 0
                                    Text(
                                        when {
                                            result?.cancelled == true -> "Проверка остановлена"
                                            visible.size == total -> "Объектов: $total"
                                            else -> "Найдено: ${visible.size} из $total"
                                        },
                                        Modifier.align(Alignment.CenterVertically)
                                            .padding(end = SafeCleanSpacing.titleToContent)
                                            .semantics { liveRegion = LiveRegionMode.Polite },
                                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    val skips = result?.skips.orEmpty()
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                                        verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                                    ) {
                                        SecondaryAction(
                                            label = if (trashCount > 0) "Корзина · $trashCount" else "Корзина",
                                            onClick = openTrash,
                                            icon = Glyph.TRASH,
                                            enabled = enabled,
                                        )
                                        SecondaryAction(
                                            label = when {
                                                showScanDetails -> "Свернуть"
                                                skips.isNotEmpty() -> "Сканирование · ${skips.size}"
                                                else -> "Сканирование"
                                            },
                                            onClick = { showScanDetails = !showScanDetails },
                                        )
                                    }
                                }
                                state.error?.let {
                                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                                }
                                cleanup.error?.let {
                                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                                }
                                if (cleanup.busy) {
                                    LinearProgressIndicator(
                                        Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                                    )
                                }
                                if (showScanDetails) {
                                    SectionCard {
                                        state.durationMillis?.let {
                                            Text(
                                                "Длительность: ${scanDuration(it)}",
                                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                                            )
                                        }
                                        Text(
                                            if (state.fullStorageAccess) "Область проверки: общее хранилище и выбранные папки."
                                            else "Область проверки: файлы, к которым есть доступ.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        SecondaryAction("Повторить сканирование", retry, enabled = enabled)
                                        if (Build.VERSION.SDK_INT >= 30 && !state.fullStorageAccess && result?.cancelled != true) {
                                            SecondaryAction("Разрешить доступ ко всем файлам", requestStorage, enabled = enabled)
                                        }
                                        if ((!state.mediaEnabled || !state.fullMediaAccess) && result?.cancelled != true) {
                                            SecondaryAction(
                                                if (state.mediaEnabled) "Изменить доступ к медиатеке" else "Разрешить доступ к медиатеке",
                                                { updateMediaAccess.launch(SourceSelection.mediaPermissions()) },
                                                enabled = enabled,
                                            )
                                        }
                                        if (state.mediaEnabled && Build.VERSION.SDK_INT >= 29 && !originalMediaAccess) {
                                            SecondaryAction("Доступ к оригиналам для сравнения копий", requestOriginals, enabled = enabled)
                                        }
                                    }
                                }
                            }
                        }
                        if (showScanDetails) items(result?.skips.orEmpty()) { skip ->
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = SafeCleanSpacing.tightGap),
                                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap),
                            ) {
                                Text(skip.reason.label(), style = MaterialTheme.typography.titleSmall)
                                Text(
                                    skip.location(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (showScanDetails && result?.skips?.isNotEmpty() == true) item {
                            Spacer(Modifier.height(SafeCleanSpacing.titleToContent))
                        }
                        item {
                            ResultsControls(
                                query, { query = it }, fileType, { fileType = it },
                                recommendation, { recommendation = it }, focusCategory, clearFocusCategory,
                                groupByType, { groupByType = !groupByType }, sort, { sort = it },
                            )
                        }
                        if (!selectionMode && result?.cancelled != true) {
                            when {
                                !state.fullStorageAccess && (!state.mediaEnabled ||
                                    mediaObservations.isEmpty() && !state.fullMediaAccess) -> item {
                                    SecondaryAction(
                                        "Разрешить доступ к медиа",
                                        { updateMediaAccess.launch(SourceSelection.mediaPermissions()) },
                                        modifier = Modifier.padding(bottom = SafeCleanSpacing.itemGap),
                                        enabled = enabled,
                                    )
                                }
                            }
                        }
                        if (visible.isEmpty()) item {
                            SectionCard {
                                Text(
                                    when {
                                        result?.cancelled == true && result.uniqueEntries.isEmpty() ->
                                            "До остановки проверки объекты не найдены."
                                        result?.uniqueEntries.isNullOrEmpty() -> "В проверенной области нет объектов."
                                        else -> "По заданным условиям ничего не найдено."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (filtered && result?.uniqueEntries?.isNotEmpty() == true) {
                                    SecondaryAction("Показать все файлы", onClick = ::resetFilters)
                                }
                            }
                        }
                        if (groupByType) {
                            for (type in FileType.entries) {
                                val entries = groups[type] ?: continue
                                item(key = "group-${type.name}") {
                                    Column(
                                        Modifier.padding(top = SafeCleanSpacing.groupGap, bottom = SafeCleanSpacing.titleToContent),
                                        verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap),
                                    ) {
                                        Text(
                                            type.groupLabel,
                                            style = MaterialTheme.typography.titleMedium,
                                            modifier = Modifier.semantics { heading() },
                                        )
                                        Text(
                                            entries.groupSummary(),
                                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                items(entries, key = { it.observationKey }) { entry -> fileRow(entry) }
                            }
                        } else {
                            items(visible, key = { it.observationKey }) { entry ->
                                fileRow(entry)
                            }
                        }
                    }
                }
                if (wide && detail != null) VerticalDivider()
                detailPanel(Modifier.weight(1f).fillMaxHeight())
            }
            if (selectionMode) {
                BottomActionBar {
                    val size = selectedPlan.sumOf { it.entry.sizeBytes ?: 0L }
                    val clearPreviewsOnly = selectedPlan.isNotEmpty() &&
                        selectedPlan.all { it.kind == CleanupKind.CLEAR_PREVIEW }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                    ) {
                        Text(
                            "Выбрано: ${cleanup.selected.size} · ${formatBytes(size)}",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall.merge(TabularNumberStyle),
                        )
                        SecondaryAction("Снять выбор", model::clearSelection, enabled = enabled)
                    }
                    Button(
                        onClick = {
                            singleFile = null
                            reviewedPlan = selectedPlan
                        },
                        enabled = enabled && selectedPlan.isNotEmpty(),
                        shape = RoundedCornerShape(SafeCleanRadii.control),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) {
                        Text(
                            if (clearPreviewsOnly) CleanupKind.CLEAR_PREVIEW.label(singleFile = selectedPlan.size == 1)
                            else "Удалить",
                        )
                    }
                }
            }
        }
    }
}

private enum class RecommendationFilter(val label: String, val category: Category) {
    DUPLICATES("Дубликаты", Category.EXACT_COPY),
    SIMILAR("Похожие фото", Category.SIMILAR_IMAGE),
    TEMPORARY("Временные файлы", Category.TEMPORARY);

    fun matches(finding: Finding?, displayCategory: Category) = when (this) {
        DUPLICATES -> displayCategory == Category.EXACT_COPY
        TEMPORARY -> finding?.category == category || finding?.temporaryBeforeDuplicate == true
        SIMILAR -> finding?.category == category
    }
}

private enum class ResultSort(
    val label: String, val field: InventorySort, val ascending: Boolean, val menuLabel: String = label,
) {
    SIZE_LARGEST("Размер ↓", InventorySort.SIZE, false, "По размеру, сначала крупные"),
    SIZE_SMALLEST("Размер ↑", InventorySort.SIZE, true, "По размеру, сначала мелкие"),
    MODIFIED_NEWEST("Дата ↓", InventorySort.MODIFIED, false, "По дате изменения, сначала новые"),
    MODIFIED_OLDEST("Дата ↑", InventorySort.MODIFIED, true, "По дате изменения, сначала старые"),
    NAME_ASCENDING("Имя А–Я", InventorySort.NAME, true),
    NAME_DESCENDING("Имя Я–А", InventorySort.NAME, false),
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ResultsControls(
    query: String, onQuery: (String) -> Unit, fileType: FileType?, onFileType: (FileType?) -> Unit,
    recommendation: RecommendationFilter?, onRecommendation: (RecommendationFilter?) -> Unit,
    mapCategory: Category?, clearMapCategory: () -> Unit,
    groupByType: Boolean, toggleGrouping: () -> Unit, sort: ResultSort, onSort: (ResultSort) -> Unit,
) {
    val focus = LocalFocusManager.current
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val filterCount = listOf(fileType != null, recommendation != null, groupByType).count { it }
    if (showFilters) {
        val colors = MaterialTheme.colorScheme
        ModalBottomSheet(
            onDismissRequest = { showFilters = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(
                    start = SafeCleanSpacing.screenHorizontal,
                    end = SafeCleanSpacing.screenHorizontal,
                    bottom = SafeCleanSpacing.screenBottom,
                ),
                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.sectionGap),
            ) {
                Text("Фильтры и вид", style = MaterialTheme.typography.titleLarge)
                Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
                    Text("Тип файла", style = MaterialTheme.typography.titleSmall)
                    ResultsMenu(fileType?.groupLabel ?: "Все типы файлов") { close ->
                        DropdownMenuItem(text = { Text("Все типы файлов") }, onClick = { close(); onFileType(null) })
                        FileType.entries.forEach { type ->
                            DropdownMenuItem(text = { Text(type.groupLabel) }, onClick = { close(); onFileType(type) })
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
                    Text("Что искать", style = MaterialTheme.typography.titleSmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                        verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                    ) {
                        RecommendationFilter.entries.forEach { filter ->
                            FilterChip(
                                recommendation == filter,
                                { onRecommendation(filter.takeUnless { it == recommendation }) },
                                label = { Text(filter.label) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                ) {
                    Text("Группировать по типу", Modifier.weight(1f))
                    Switch(
                        groupByType,
                        onCheckedChange = { toggleGrouping() },
                        modifier = Modifier.semantics { contentDescription = "Группировать по типу" },
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                    verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                ) {
                    Button(
                        onClick = { showFilters = false },
                        shape = RoundedCornerShape(SafeCleanRadii.control),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("Готово")
                    }
                    SecondaryAction("Сбросить", onClick = {
                        onFileType(null)
                        onRecommendation(null)
                        if (groupByType) toggleGrouping()
                    }, enabled = filterCount > 0)
                }
            }
        }
    }
    Column(
        Modifier.padding(bottom = SafeCleanSpacing.itemGap),
        verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            placeholder = { Text("Поиск по имени") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(SafeCleanRadii.field),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            leadingIcon = { AppIcon(Glyph.SEARCH) },
            trailingIcon = if (query.isBlank()) null else {
                { IconButton(onClick = { onQuery("") }) { AppIcon(Glyph.CLOSE, "Очистить поиск") } }
            },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
        ) {
            ResultsMenu(sort.label, sort.menuLabel) { close ->
                ResultSort.entries.forEach { order ->
                    DropdownMenuItem(text = { Text(order.menuLabel) }, onClick = { close(); onSort(order) })
                }
            }
            SecondaryAction(if (filterCount == 0) "Фильтры" else "Фильтры · $filterCount", onClick = {
                focus.clearFocus()
                showFilters = true
            })
            mapCategory?.let { category ->
                InputChip(
                    selected = true,
                    onClick = clearMapCategory,
                    label = { Text(category.label()) },
                    trailingIcon = { AppIcon(Glyph.CLOSE) },
                    shape = RoundedCornerShape(SafeCleanRadii.control),
                    modifier = Modifier.heightIn(min = 48.dp).semantics {
                        onClick(label = "Снять фильтр карты памяти", action = null)
                    },
                )
            }
        }
        val activeFilters = listOfNotNull(fileType?.groupLabel, recommendation?.label)
        if (activeFilters.isNotEmpty()) {
            Text(
                activeFilters.joinToString(" · "),
                Modifier.padding(horizontal = SafeCleanSpacing.tightGap),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ResultsMenu(
    label: String, description: String = label, options: @Composable (close: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(SafeCleanRadii.control),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(label, Modifier.weight(1f, fill = false).semantics { contentDescription = description })
            Spacer(Modifier.width(6.dp))
            AppIcon(Glyph.DOWN)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options { expanded = false }
        }
    }
}

@Composable
private fun SourcesPanel(
    model: InventoryViewModel, state: InventoryState, originalMediaAccess: Boolean, requestOriginals: () -> Unit,
    enabled: Boolean,
) {
    val chooseTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) model.addTree(it)
    }
    val mediaAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.setMedia(true)
    }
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
            SectionCard {
                Text("Папки", style = MaterialTheme.typography.titleLarge)
                if (state.trees.isEmpty()) {
                    Text(
                        "Выбранные папки появятся здесь.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                for (uri in state.trees) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                    ) {
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap),
                        ) {
                            Text(SourceSelection.treeLabel(uri), style = MaterialTheme.typography.titleMedium)
                            if (uri in state.unavailableTrees) {
                                StatusBadge("Доступ отозван", BadgeTone.DANGER)
                            }
                        }
                        SecondaryAction("Убрать", { model.removeTree(uri) }, enabled = enabled)
                    }
                }
                SecondaryAction("Добавить папку", { chooseTree.launch(null) }, enabled = enabled)
            }
            SectionCard {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                ) {
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap),
                    ) {
                        Text("Медиатека", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Фотографии, видео и аудио",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Switch(
                        state.mediaEnabled,
                        onCheckedChange = {
                            if (it) mediaAccess.launch(SourceSelection.mediaPermissions()) else model.setMedia(false)
                        },
                        enabled = enabled,
                        modifier = Modifier.semantics { contentDescription = "Медиатека" },
                    )
                }
                if (state.mediaEnabled && !state.fullMediaAccess) {
                    Text(
                        "Android разрешает проверять только доступную часть медиатеки.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    SecondaryAction(
                        "Изменить доступ",
                        { mediaAccess.launch(SourceSelection.mediaPermissions()) },
                        enabled = enabled,
                    )
                }
                if (state.mediaEnabled && Build.VERSION.SDK_INT >= 29 && !originalMediaAccess) {
                    SecondaryAction("Разрешить проверку оригиналов", requestOriginals, enabled = enabled)
                }
            }
            SectionCard {
                Text("Эскизы SafeClean", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Приложение всегда проверяет собственные эскизы.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            state.error?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.error)
            }
        }
    }
}

@Composable
private fun ScanMessage(title: String, description: String?, actionLabel: String?, action: () -> Unit) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).widthIn(max = 620.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SafeCleanSpacing.screenHorizontal, vertical = SafeCleanSpacing.screenTop),
            verticalArrangement = Arrangement.Center,
        ) {
            SectionCard(large = true) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                description?.let {
                    Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (actionLabel == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
                }
            }
        }
        if (actionLabel != null) {
            BottomActionBar {
                Button(
                    onClick = action,
                    shape = RoundedCornerShape(SafeCleanRadii.control),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

private fun scanDuration(millis: Long): String {
    val seconds = millis / 1_000
    if (seconds == 0L) return "меньше секунды"
    return if (seconds >= 60) "${seconds / 60} мин ${seconds % 60} сек" else "$seconds сек"
}

@Composable
private fun ScanStatus(state: InventoryState, cancel: () -> Unit) {
    var stopping by rememberSaveable(state.startedAt) { mutableStateOf(false) }
    val now by produceState(SystemClock.elapsedRealtime(), state.startedAt) {
        while (true) {
            value = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).widthIn(max = 620.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SafeCleanSpacing.screenHorizontal, vertical = SafeCleanSpacing.screenTop),
            verticalArrangement = Arrangement.Center,
        ) {
            SectionCard(large = true) {
                StatusBadge("Этап ${state.phase.ordinal + 1} из ${ScanPhase.entries.size}", BadgeTone.POSITIVE)
                val phase = when (state.phase) {
                    ScanPhase.LISTING -> "Читаем файлы и папки"
                    ScanPhase.CLASSIFICATION -> "Определяем типы и защиту"
                    ScanPhase.DUPLICATE_HASHING -> "Читаем содержимое возможных копий"
                    ScanPhase.DUPLICATE_COMPARISON -> "Подтверждаем точные копии"
                    ScanPhase.SIMILAR_PHOTOS -> "Сравниваем фотографии"
                    ScanPhase.SNAPSHOTS -> "Проверяем файлы, доступные для очистки"
                }
                Text(
                    if (stopping) "Останавливаем проверку…" else phase,
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleLarge,
                )
                Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
                    val total = state.phaseTotal?.takeIf { it > 0 }
                    val progressModifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                    if (total != null) {
                        LinearProgressIndicator(
                            progress = { (state.phaseCompleted.toFloat() / total).coerceIn(0f, 1f) },
                            modifier = progressModifier,
                        )
                        Text(
                            "Обработано ${state.phaseCompleted} из $total",
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        LinearProgressIndicator(modifier = progressModifier)
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.groupGap)) {
                    DetailField("Найдено объектов", state.count.toString(), Modifier.weight(1f), tabular = true)
                    DetailField(
                        "Прошло",
                        scanDuration((now - state.startedAt).coerceAtLeast(0)),
                        Modifier.weight(1f),
                        tabular = true,
                    )
                }
                if (!stopping) {
                    val remaining = state.expectedEnd?.minus(now)?.takeIf { it > 0 }
                    if (remaining != null) {
                        DetailField(
                            "Осталось",
                            "около ${scanDuration(((remaining + 4_999) / 5_000) * 5_000)}",
                            tabular = true,
                        )
                    }
                }
            }
        }
        BottomActionBar {
            SecondaryAction(
                "Остановить",
                onClick = { stopping = true; cancel() },
                enabled = !stopping,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileDetails(
    entry: InventoryEntry, finding: Finding?, operation: CleanupKind?,
    selected: Boolean, enabled: Boolean, showCloseButton: Boolean, close: () -> Unit,
    select: (Boolean) -> Unit, cleanup: () -> Unit, preview: () -> Unit,
    keep: (() -> Unit)?, mediaAccess: Pair<String, () -> Unit>?, mediaUnavailable: Boolean, recommended: Boolean,
    compare: (() -> Unit)?, modifier: Modifier,
) {
    var expanded by rememberSaveable(entry.observationKey) { mutableStateOf(false) }
    val protected = finding?.level == SafetyLevel.PROTECTED
    val keeper = finding?.duplicate?.keeper
    val actionShape = RoundedCornerShape(SafeCleanRadii.control)
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.verticalScroll(rememberScrollState())
            .padding(horizontal = SafeCleanSpacing.screenHorizontal, vertical = SafeCleanSpacing.screenTop),
        verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.groupGap),
    ) {
        if (showCloseButton) {
            SecondaryAction("К списку", close, icon = Glyph.BACK)
        }
        SectionCard(large = true) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.groupGap),
                verticalAlignment = Alignment.Top,
            ) {
                FileArtwork(entry, Modifier.size(64.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                    Text(entry.displayName, style = MaterialTheme.typography.headlineSmall)
                    val typeAndSize = if (entry.isDirectory) entry.typeLabel else "${entry.typeLabel} · ${entry.sizeLabel}"
                    Text(
                        typeAndSize,
                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (operation == null && !entry.isDirectory) {
                val status = when {
                    finding?.category == Category.KEEPER -> "Сохраняемая копия"
                    mediaUnavailable -> "Для этого файла корзина Android недоступна"
                    mediaAccess != null -> "Для корзины нужен доступ"
                    else -> "Только просмотр"
                }
                val tone = if (mediaAccess != null || mediaUnavailable) BadgeTone.CAUTION else BadgeTone.NEUTRAL
                StatusBadge(status, tone)
            }
            if (entry.supportsPreview || compare != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                    verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                ) {
                    if (entry.supportsPreview) {
                        FilledTonalButton(
                            onClick = preview,
                            shape = actionShape,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Открыть превью")
                        }
                    }
                    compare?.let {
                        FilledTonalButton(
                            onClick = it,
                            shape = actionShape,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Сравнить фото")
                        }
                    }
                }
            }
        }
        mediaAccess?.let { (label, request) ->
            SecondaryAction(label, onClick = request, enabled = enabled, modifier = Modifier.fillMaxWidth())
        }
        if (operation != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
            ) {
                Button(
                    onClick = cleanup,
                    enabled = enabled,
                    shape = actionShape,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(if (operation == CleanupKind.CLEAR_PREVIEW) operation.label(singleFile = true) else "Удалить")
                }
                OutlinedButton(
                    onClick = { select(!selected) },
                    enabled = enabled,
                    shape = actionShape,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(if (selected) "Снять выбор" else "Выбрать")
                }
            }
        }
        keeper?.let {
            SectionCard {
                Text(
                    if (recommended) "Останется копия «${it.displayName}»" else "Совпадает с «${it.displayName}»",
                    style = MaterialTheme.typography.bodyMedium,
                )
                keep?.let { onKeep ->
                    FilledTonalButton(
                        onClick = onKeep,
                        enabled = enabled,
                        shape = actionShape,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("Оставить эту копию")
                    }
                }
            }
        }
        DisclosureAction(
            if (expanded) "Скрыть подробности" else "Подробности",
            expanded,
            onClick = { expanded = !expanded },
        )
        if (expanded) {
            SectionCard {
                DetailField("Папка", entry.locationLabel())
                entry.modifiedMillis?.takeIf { it > 0 }?.let { millis ->
                    val formattedDate = DateFormat.getDateTimeInstance(
                        DateFormat.MEDIUM,
                        DateFormat.SHORT,
                        Locale.forLanguageTag("ru-RU"),
                    ).format(Date(millis))
                    DetailField("Изменён", formattedDate, tabular = true)
                }
                finding?.takeUnless { protected || it.explanation.isBlank() }?.let {
                    DetailField("Причина", it.explanation)
                }
                keeper?.let {
                    if (protected) {
                        DetailField("Сравнение", "Содержимое совпадает по SHA‑256.")
                    }
                    DetailField(
                        if (protected) "Папка дубликата" else "Папка сохраняемой копии",
                        it.locationLabel(),
                    )
                }
            }
        }
    }
}

private fun SkipReason.label() = when (this) {
    SkipReason.ACCESS_DENIED -> "Доступ ограничен"
    SkipReason.DISAPPEARED -> "Объект исчез"
    SkipReason.READ_FAILURE -> "Ошибка чтения"
    SkipReason.INCOMPLETE -> "Прочитана только часть данных"
}

private fun InventorySkip.location(): String = when (scope.kind) {
    SourceKind.SHARED_STORAGE -> Uri.parse(uri).path ?: "Общее хранилище"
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
    SourceKind.SHARED_STORAGE -> Uri.parse(id.uri).path?.substringBeforeLast('/')?.takeIf(String::isNotBlank)
        ?: "Общее хранилище"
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
