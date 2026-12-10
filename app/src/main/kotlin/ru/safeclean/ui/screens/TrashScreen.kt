package ru.safeclean.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import org.json.JSONException
import ru.safeclean.core.SourceKind
import ru.safeclean.persistence.SafeCleanDatabase.Action
import ru.safeclean.storage.CleanupKind
import ru.safeclean.storage.MediaEvidence
import ru.safeclean.storage.activeTrashSnapshot
import ru.safeclean.storage.decodeFileTrashEvidence
import ru.safeclean.storage.requiresOriginalMediaAccess
import ru.safeclean.ui.components.AppIcon
import ru.safeclean.ui.components.BottomActionBar
import ru.safeclean.ui.components.ConfirmationCompactFileRow
import ru.safeclean.ui.components.ConfirmationDialog
import ru.safeclean.ui.components.ConfirmationFolderHeader
import ru.safeclean.ui.components.ConfirmationFileSummary
import ru.safeclean.ui.components.ConfirmationHint
import ru.safeclean.ui.components.Glyph
import ru.safeclean.ui.components.SecondaryAction
import ru.safeclean.ui.components.SectionCard
import ru.safeclean.ui.components.formatBytes
import ru.safeclean.ui.theme.SafeCleanRadii
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle

private enum class TrashDialogMode { RESTORE, DELETE_PERMANENTLY, EMPTY_TRASH }

private data class TrashPendingAction(
    val mode: TrashDialogMode,
    val items: List<Action>,
)

private val LongSetSaver = listSaver<Set<Long>, Long>(
    save = { it.toList() },
    restore = { it.toSet() },
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun TrashScreen(
    state: CleanupState,
    originalMediaAccess: Boolean,
    requestOriginals: () -> Unit,
    restore: (List<Action>) -> Unit,
    deletePermanently: (List<Action>) -> Unit,
) {
    val snapshot = remember(state.history) { activeTrashSnapshot(state.history) }
    var rawSelectedIds by rememberSaveable(stateSaver = LongSetSaver) { mutableStateOf(emptySet()) }
    val validIds = remember(snapshot.items) { snapshot.items.mapTo(hashSetOf()) { it.id } }
    val selectedIds = remember(rawSelectedIds, validIds) {
        rawSelectedIds.filterTo(linkedSetOf()) { it in validIds }
    }
    LaunchedEffect(validIds) {
        if (rawSelectedIds.any { it !in validIds }) {
            rawSelectedIds = rawSelectedIds.filterTo(hashSetOf()) { it in validIds }
        }
    }

    var pendingAction by remember { mutableStateOf<TrashPendingAction?>(null) }

    BackHandler(enabled = selectedIds.isNotEmpty() && !state.busy) {
        rawSelectedIds = emptySet()
    }

    pendingAction?.let { pending ->
        val isDelete = pending.mode != TrashDialogMode.RESTORE
        val title = when (pending.mode) {
            TrashDialogMode.RESTORE -> if (pending.items.size == 1) "Восстановить файл?" else "Восстановить файлы?"
            TrashDialogMode.DELETE_PERMANENTLY ->
                if (pending.items.size == 1) "Удалить файл навсегда?" else "Удалить файлы навсегда?"
            TrashDialogMode.EMPTY_TRASH -> "Очистить корзину?"
        }
        val confirm: () -> Unit = {
            pendingAction = null
            rawSelectedIds = emptySet()
            if (isDelete) deletePermanently(pending.items) else restore(pending.items)
        }
        ConfirmationDialog(
            title = title,
            confirmLabel = if (isDelete) "Удалить навсегда" else "Восстановить",
            onDismiss = { pendingAction = null },
            onConfirm = confirm,
            destructive = isDelete,
            confirmEnabled = !state.busy,
        ) {
            TrashConfirmationContent(pending.items, pending.mode)
        }
    }

    val colors = MaterialTheme.colorScheme
    val selectionMode = selectedIds.isNotEmpty()
    val toggleSelection: (Long) -> Unit = { id ->
        if (!state.busy) {
            rawSelectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                Modifier.widthIn(max = 660.dp).fillMaxSize(),
                contentPadding = PaddingValues(
                    start = SafeCleanSpacing.screenHorizontal,
                    end = SafeCleanSpacing.screenHorizontal,
                    top = SafeCleanSpacing.screenTop,
                    bottom = SafeCleanSpacing.screenBottom,
                ),
                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
            ) {
                item {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                    ) {
                        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        state.error?.let {
                            Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (snapshot.items.isEmpty() && !state.busy && snapshot.unresolvedDeletes == 0) {
                            SectionCard {
                                Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                                    Text("Корзина пуста", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Удалённые в SafeClean файлы появятся здесь — их можно будет восстановить или удалить навсегда",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (snapshot.items.isNotEmpty()) {
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                            ) {
                                Text(
                                    "В корзине: ${snapshot.items.size} · ${formatBytes(snapshot.items.sumOf { it.sizeBytes })}",
                                    Modifier.align(Alignment.CenterVertically).padding(end = SafeCleanSpacing.titleToContent),
                                    style = MaterialTheme.typography.titleSmall.merge(TabularNumberStyle),
                                )
                                SecondaryAction(
                                    label = "Очистить корзину",
                                    onClick = {
                                        pendingAction = TrashPendingAction(TrashDialogMode.EMPTY_TRASH, snapshot.items)
                                    },
                                    enabled = !state.busy,
                                )
                            }
                        }
                        if (snapshot.unresolvedDeletes > 0) {
                            Text(
                                "Исход удаления не подтверждён · ${snapshot.unresolvedDeletes}. Подробности есть в журнале.",
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                                color = colors.onSurfaceVariant,
                            )
                        }
                        if (!originalMediaAccess && snapshot.items.any { it.requiresOriginalMediaAccess() }) {
                            SecondaryAction(
                                label = "Разрешить проверку оригиналов",
                                onClick = requestOriginals,
                                enabled = !state.busy,
                            )
                        }
                    }
                }
                items(snapshot.items, key = { it.id }) { row ->
                    val selected = row.id in selectedIds
                    val canRestore = originalMediaAccess || !row.requiresOriginalMediaAccess()
                    val location = remember(row.id, row.kind, row.source, row.evidence) { row.trashLocationLabel() }
                    Surface(
                        shape = RoundedCornerShape(SafeCleanRadii.card),
                        color = if (selected) colors.secondaryContainer else colors.surface,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.primary.copy(alpha = 0.5f) else colors.outlineVariant.copy(alpha = 0.45f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics {
                                if (selectionMode) {
                                    stateDescription = if (selected) "Выбрано" else "Не выбрано"
                                }
                            }
                            .combinedClickable(
                                enabled = !state.busy,
                                onClickLabel = if (selectionMode) {
                                    if (selected) "Снять выбор" else "Выбрать"
                                } else {
                                    null
                                },
                                onLongClickLabel = if (selected) "Снять выбор" else "Выбрать файл",
                                onLongClick = { toggleSelection(row.id) },
                                onClick = {
                                    if (selectionMode) toggleSelection(row.id)
                                },
                            ),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(SafeCleanSpacing.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                            ) {
                                Text(
                                    row.displayName(),
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                if (selectionMode) {
                                    Checkbox(
                                        checked = selected,
                                        onCheckedChange = null,
                                        enabled = !state.busy,
                                    )
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                                Text(
                                    location,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                                Text(
                                    "${formatBytes(row.sizeBytes)} · ${formatActionDate(row.createdMillis)}",
                                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                                    color = colors.onSurfaceVariant,
                                )
                                row.expiresMillis?.let { expires ->
                                    Text(
                                        "Хранится до ${formatActionDate(expires)}",
                                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                            if (!selectionMode) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                                    verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                                ) {
                                    SecondaryAction(
                                        label = "Восстановить",
                                        onClick = {
                                            pendingAction = TrashPendingAction(TrashDialogMode.RESTORE, listOf(row))
                                        },
                                        enabled = !state.busy && canRestore,
                                    )
                                    FilledTonalButton(
                                        onClick = {
                                            pendingAction = TrashPendingAction(TrashDialogMode.DELETE_PERMANENTLY, listOf(row))
                                        },
                                        enabled = !state.busy,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                        shape = RoundedCornerShape(SafeCleanRadii.control),
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = colors.errorContainer,
                                            contentColor = colors.onErrorContainer,
                                        ),
                                    ) { Text("Удалить навсегда") }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (selectionMode) {
            val selectedItems = remember(snapshot.items, selectedIds) {
                snapshot.items.filter { it.id in selectedIds }
            }
            val selectedSize = selectedItems.sumOf { it.sizeBytes }
            val canRestoreSelected = selectedItems.isNotEmpty() &&
                (originalMediaAccess || selectedItems.none { it.requiresOriginalMediaAccess() })
            BottomActionBar {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                ) {
                    Text(
                        "Выбрано: ${selectedItems.size} · ${formatBytes(selectedSize)}",
                        Modifier.align(Alignment.CenterVertically).padding(end = SafeCleanSpacing.titleToContent),
                        style = MaterialTheme.typography.titleSmall.merge(TabularNumberStyle),
                    )
                    SecondaryAction(
                        label = "Снять выбор",
                        onClick = { rawSelectedIds = emptySet() },
                        enabled = !state.busy,
                    )
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                    verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                ) {
                    SecondaryAction(
                        label = "Восстановить",
                        onClick = {
                            pendingAction = TrashPendingAction(TrashDialogMode.RESTORE, selectedItems)
                        },
                        enabled = !state.busy && canRestoreSelected,
                    )
                    FilledTonalButton(
                        onClick = {
                            pendingAction = TrashPendingAction(TrashDialogMode.DELETE_PERMANENTLY, selectedItems)
                        },
                        enabled = !state.busy && selectedItems.isNotEmpty(),
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RoundedCornerShape(SafeCleanRadii.control),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = colors.errorContainer,
                            contentColor = colors.onErrorContainer,
                        ),
                    ) { Text("Удалить навсегда") }
                }
            }
        }
    }
}

@Composable
private fun TrashConfirmationContent(items: List<Action>, mode: TrashDialogMode) {
    val totalBytes = items.sumOf { it.sizeBytes }
    val hasMedia = items.any { it.source == SourceKind.MEDIA_STORE.name }
    val folders = remember(items) {
        items.groupBy { item ->
            val folder = item.confirmationFolder()
            folder to item.id.takeIf { folder == null }
        }
    }
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val nameCounts = remember(items) { items.groupingBy { it.displayName() }.eachCount() }
    val compactLocationCounts = remember(folders) {
        folders.keys.mapNotNull { it.first?.compactLabel() }.groupingBy { it }.eachCount()
    }
    var toggledFolders by rememberSaveable(items, stateSaver = LongSetSaver) { mutableStateOf(emptySet()) }
    LazyColumn(Modifier.heightIn(max = 320.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
                ConfirmationFileSummary(items.size, totalBytes)
                val hint = when {
                    mode == TrashDialogMode.RESTORE && items.size == 1 ->
                        "Файл вернётся в исходную папку, если имя свободно."
                    mode == TrashDialogMode.RESTORE -> "Файлы вернутся в исходные папки, если имена свободны."
                    items.size == 1 -> "Восстановить файл нельзя."
                    else -> "Восстановить файлы нельзя."
                }
                ConfirmationHint(hint)
                if (hasMedia) {
                    ConfirmationHint("Android запросит подтверждение для медиафайлов.", secondary = true)
                }
            }
        }
        folders.forEach { (key, files) ->
            val folder = key.first
            val folderId = files.first().id
            val compactLocation = folder?.compactLabel()
            // Show full identities up front when a brief location or filename could be shared.
            val initiallyExpanded = compactLocation == null ||
                compactLocationCounts.getValue(compactLocation) > 1 ||
                files.any { nameCounts.getValue(it.displayName()) > 1 }
            val expanded = initiallyExpanded xor (folderId in toggledFolders)
            if (folder != null) {
                item(key = "folder:$folderId") {
                    ConfirmationFolderHeader(
                        label = checkNotNull(compactLocation),
                        fullLocation = folder.fullLabel(),
                        expanded = expanded,
                        compactLabel = mode != TrashDialogMode.EMPTY_TRASH,
                        toggle = {
                            toggledFolders = if (folderId in toggledFolders) toggledFolders - folderId
                            else toggledFolders + folderId
                        },
                    )
                }
            }
            val folderNameCounts = files.groupingBy { it.displayName() }.eachCount()
            // End ellipsis can hide the difference between names within a folder.
            val showFullNames = expanded || (mode != TrashDialogMode.EMPTY_TRASH && items.size > 1)
            itemsIndexed(files, key = { _, file -> file.id }) { index, file ->
                val detail = when {
                    folder == null -> "${sourceLabel(file.source)}\n${file.uri}"
                    folderNameCounts.getValue(file.displayName()) > 1 -> file.uri
                    else -> null
                }
                ConfirmationCompactFileRow(
                    file.displayName(),
                    file.sizeBytes,
                    showFullName = showFullNames,
                    standalone = folder == null,
                    lastInFolder = index == files.lastIndex,
                ) {
                    if (expanded && detail != null) {
                        Text(detail, style = typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private data class TrashConfirmationLocation(val source: String, val volume: String, val path: String) {
    fun compactLabel(): String {
        val compactPath = path.split('/').takeLast(2).joinToString(" / ").ifEmpty { "Корень тома" }
        return when (volume) {
            "primary", "external_primary" -> compactPath
            else -> "Том $volume / $compactPath"
        }
    }

    fun fullLabel(): String {
        val volumeLabel = when (volume) {
            "primary", "external_primary" -> "Внутреннее хранилище"
            else -> "Том $volume"
        }
        val location = "$volumeLabel · /$path"
        return if (source == SourceKind.MEDIA_STORE.name) "${sourceLabel(source)} · $location" else location
    }
}

private fun Action.confirmationFolder(): TrashConfirmationLocation? = when (kind) {
    CleanupKind.TRASH_FILE.name -> decodeFileTrashEvidence()?.let { file ->
        TrashConfirmationLocation(source, file.volume, file.relativePath.substringBeforeLast('/', ""))
    }
    CleanupKind.TRASH.name -> {
        val media = try {
            evidence?.let(MediaEvidence::decode)?.row
        } catch (_: JSONException) {
            null
        }
        if (media == null || media.volume.isBlank()) null
        else TrashConfirmationLocation(source, media.volume, media.path.trim('/'))
    }
    else -> null
}

private fun Action.trashLocationLabel(): String = when (kind) {
    CleanupKind.TRASH_FILE.name -> {
        val folder = decodeFileTrashEvidence()?.relativePath
            ?.substringBeforeLast('/', "")
            ?.takeIf { it.isNotBlank() }
        if (folder != null) "Общее хранилище · $folder" else "Общее хранилище"
    }
    CleanupKind.TRASH.name -> {
        val path = try {
            evidence?.let(MediaEvidence::decode)?.row?.path?.trimEnd('/')?.takeIf { it.isNotBlank() }
        } catch (_: JSONException) {
            null
        }
        if (path != null) "Медиатека Android · $path" else "Медиатека Android"
    }
    else -> sourceLabel(source)
}
