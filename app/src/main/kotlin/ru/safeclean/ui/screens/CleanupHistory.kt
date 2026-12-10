package ru.safeclean.ui.screens

import android.content.ContentResolver
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ru.safeclean.core.CleanupOutcome
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.SourceKind
import ru.safeclean.persistence.SafeCleanDatabase.Action
import ru.safeclean.storage.CleanupItem
import ru.safeclean.storage.CleanupKind
import ru.safeclean.storage.activeTrashSnapshot
import ru.safeclean.storage.clearableHistoryIds
import ru.safeclean.ui.components.BadgeTone
import ru.safeclean.ui.components.ConfirmationDialog
import ru.safeclean.ui.components.ConfirmationDivider
import ru.safeclean.ui.components.ConfirmationFileRow
import ru.safeclean.ui.components.ConfirmationFileSummary
import ru.safeclean.ui.components.ConfirmationHint
import ru.safeclean.ui.components.SecondaryAction
import ru.safeclean.ui.components.SectionCard
import ru.safeclean.ui.components.StatusBadge
import ru.safeclean.ui.components.displayName
import ru.safeclean.ui.components.formatBytes
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal fun CleanupKind.label(singleFile: Boolean = false) = when (this) {
    CleanupKind.TRASH, CleanupKind.TRASH_FILE -> "Переместить в корзину"
    CleanupKind.CLEAR_PREVIEW -> if (singleFile) "Очистить эскиз" else "Очистить эскизы"
    CleanupKind.DELETE_FILE, CleanupKind.DELETE_MEDIA -> "Удалить навсегда"
    CleanupKind.RESTORE -> "Восстановить"
}

internal fun CleanupKind.isPermanentDeletion(): Boolean =
    this == CleanupKind.DELETE_FILE || this == CleanupKind.DELETE_MEDIA

internal fun CleanupKind.removesInventoryEntry(): Boolean =
    isPermanentDeletion() || this == CleanupKind.TRASH || this == CleanupKind.TRASH_FILE || this == CleanupKind.CLEAR_PREVIEW

@Composable
internal fun CleanupConfirmation(items: List<CleanupItem>, onDismiss: () -> Unit, confirm: () -> Unit) {
    if (items.isNotEmpty() && items.all { it.kind == CleanupKind.TRASH || it.kind == CleanupKind.TRASH_FILE }) {
        TrashMoveConfirmation(items, onDismiss, confirm)
        return
    }
    val kinds = items.mapTo(mutableSetOf()) { it.kind }
    val singleFile = items.size == 1
    val allPreview = kinds == setOf(CleanupKind.CLEAR_PREVIEW)
    val allPermanent = kinds.isNotEmpty() && kinds.all { it.isPermanentDeletion() }
    val hasPermanent = kinds.any { it.isPermanentDeletion() }
    val title = when {
        allPreview -> "${CleanupKind.CLEAR_PREVIEW.label(singleFile)}?"
        allPermanent -> if (singleFile) "Удалить файл навсегда?" else "Удалить файлы навсегда?"
        else -> "Применить выбранные действия?"
    }
    val confirmLabel = when {
        allPreview -> CleanupKind.CLEAR_PREVIEW.label(singleFile)
        allPermanent -> "Удалить навсегда"
        else -> "Применить"
    }
    val totalBytes = items.sumOf { it.entry.sizeBytes ?: 0L }
    val rows = remember(items) { items.map { item -> item to item.entry.confirmationLocationLabel() } }
    val matchingRows = remember(rows) { rows.groupBy { (item, location) -> item.entry.displayName to location } }
    val actionGroups = remember(rows) { rows.groupBy { (item, _) -> item.kind.label() }.values }
    val typography = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    ConfirmationDialog(
        title = title,
        confirmLabel = confirmLabel,
        onDismiss = onDismiss,
        onConfirm = confirm,
        destructive = hasPermanent,
    ) {
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
                    ConfirmationFileSummary(items.size, totalBytes)
                    if (hasPermanent) {
                        val permanentCount = items.count { it.kind.isPermanentDeletion() }
                        val hint = when {
                            allPermanent && singleFile -> "Восстановить файл нельзя."
                            allPermanent -> "Восстановить файлы нельзя."
                            permanentCount == 1 -> "Файл из раздела «Удалить навсегда» восстановить нельзя."
                            else -> "Файлы из раздела «Удалить навсегда» восстановить нельзя."
                        }
                        ConfirmationHint(hint)
                    }
                    if (actionGroups.size == 1) CleanupActionHints(kinds, singleFile)
                }
                if (actionGroups.size == 1) ConfirmationDivider()
            }
            actionGroups.forEach { group ->
                if (actionGroups.size > 1) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                            ConfirmationDivider()
                            Text(
                                group.first().first.kind.label(singleFile = group.size == 1),
                                Modifier.semantics { heading() },
                                style = typography.labelLarge,
                                color = colors.onSurface,
                            )
                            CleanupActionHints(group.mapTo(mutableSetOf()) { it.first.kind }, group.size == 1)
                            Spacer(Modifier.height(SafeCleanSpacing.tightGap))
                        }
                    }
                }
                items(group) { (item, location) ->
                    ConfirmationFileRow(item.entry.displayName, item.entry.sizeBytes) {
                        ConfirmationHint(location, secondary = true)
                        val matches = matchingRows.getValue(item.entry.displayName to location)
                        if (matches.size > 1) {
                            val id = item.entry.id
                            val sameUriInAnotherSource = matches.any { (other, _) ->
                                other.entry.id.uri == id.uri && other.entry.id.kind != id.kind
                            }
                            ConfirmationHint(
                                if (sameUriInAnotherSource) "${sourceLabel(id.kind.name)} · ${id.uri}" else id.uri,
                                secondary = true,
                            )
                        }
                        item.finding.duplicate?.keeper?.takeUnless { item.manual }?.let { keeper ->
                            Text("Останется · ${keeper.displayName}", style = typography.labelLarge)
                            ConfirmationHint(keeper.locationLabel(), secondary = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanupActionHints(kinds: Set<CleanupKind>, singleFile: Boolean) {
    if (CleanupKind.TRASH_FILE in kinds) {
        val hint = when {
            CleanupKind.TRASH in kinds -> "Обычные файлы можно восстановить из корзины SafeClean."
            singleFile -> "Файл можно восстановить из корзины."
            else -> "Файлы можно восстановить из корзины."
        }
        ConfirmationHint(hint, secondary = true)
    }
    if (CleanupKind.TRASH in kinds) {
        ConfirmationHint("Android запросит подтверждение для медиа и задаёт срок хранения.", secondary = true)
    }
    if (CleanupKind.DELETE_MEDIA in kinds) {
        ConfirmationHint("Android запросит подтверждение для медиафайлов.", secondary = true)
    }
    if (CleanupKind.CLEAR_PREVIEW in kinds) {
        ConfirmationHint(
            if (singleFile) "Эскиз удалится сразу и создастся снова при просмотре."
            else "Эскизы удалятся сразу и создадутся снова при просмотре.",
            secondary = true,
        )
    }
    if (CleanupKind.RESTORE in kinds) {
        ConfirmationHint(
            if (singleFile) "Файл вернётся в исходную папку, если имя свободно."
            else "Файлы вернутся в исходные папки, если имена свободны.",
            secondary = true,
        )
    }
}

private fun InventoryEntry.confirmationLocationLabel(): String {
    if (id.kind != SourceKind.MEDIA_STORE) return locationLabel()
    val folder = relativePath?.trim('/')
    val path = if (folder.isNullOrEmpty()) name else "$folder/$name"
    val disk = canonicalKey?.takeIf { it.startsWith("local:") }?.removePrefix("local:")
        ?.takeIf { folder != null && it.substringAfter(':', "") == path }
        ?.substringBefore(':')?.takeIf(String::isNotBlank)
    val uri = Uri.parse(id.uri)
    val volume = disk ?: uri.takeIf {
        it.scheme == ContentResolver.SCHEME_CONTENT && it.authority == MediaStore.AUTHORITY &&
            it.pathSegments.size >= 3 && it.lastPathSegment?.toLongOrNull() != null
    }?.pathSegments?.firstOrNull()
    val volumeLabel = when (volume) {
        "primary", MediaStore.VOLUME_EXTERNAL_PRIMARY -> "Внутреннее хранилище"
        MediaStore.VOLUME_INTERNAL -> "Системная медиатека"
        null, "", MediaStore.VOLUME_EXTERNAL -> return locationLabel()
        else -> "Том $volume"
    }
    return if (folder == null) volumeLabel else "$volumeLabel / ${folder.ifEmpty { "Корень тома" }}"
}

@Composable
internal fun JournalScreen(
    state: CleanupState,
    clearHistory: () -> Unit,
    openTrash: () -> Unit,
) {
    val activeIds = remember(state.history) {
        activeTrashSnapshot(state.history).items.mapTo(hashSetOf()) { it.id }
    }
    val canClear = remember(state.history) {
        clearableHistoryIds(state.history).isNotEmpty()
    }
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    if (confirmClear) {
        ConfirmationDialog(
            title = "Очистить журнал?",
            confirmLabel = "Очистить",
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                clearHistory()
            },
            destructive = true,
            confirmEnabled = !state.busy,
        ) {
            Text("Удалятся только завершённые записи журнала. Файлы останутся в корзине.")
        }
    }

    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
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
                    if (canClear) {
                        SecondaryAction(
                            label = "Очистить журнал",
                            onClick = { confirmClear = true },
                            enabled = !state.busy,
                        )
                    }
                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    state.error?.let {
                        Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (state.history.isEmpty() && !state.busy) {
                        SectionCard {
                            Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                                Text("Журнал пуст", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Подтверждённых операций с файлами ещё нет.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            items(state.history, key = { it.id }) { row ->
                val inTrash = row.id in activeIds
                SectionCard(onClick = if (inTrash && !state.busy) openTrash else null) {
                    Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                        Text(row.displayName(), style = MaterialTheme.typography.titleMedium)
                        StatusBadge(outcomeLabel(row), outcomeTone(row))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                        Text(
                            "${CleanupKind.valueOf(row.kind).label(singleFile = true)} · ${formatBytes(row.sizeBytes)}",
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            color = colors.onSurfaceVariant,
                        )
                        Text(
                            "${sourceLabel(row.source)} · ${formatActionDate(row.createdMillis)}",
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                            color = colors.onSurfaceVariant,
                        )
                        if (inTrash) {
                            Text(
                                "Сейчас в корзине — нажмите, чтобы открыть",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun formatActionDate(time: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag("ru-RU")).format(Date(time))

internal fun sourceLabel(source: String): String = when (SourceKind.valueOf(source)) {
    SourceKind.MEDIA_STORE -> "Медиатека Android"
    SourceKind.SHARED_STORAGE -> "Общее хранилище"
    SourceKind.SAF -> "Выбранная папка"
    SourceKind.PREVIEW_CACHE -> "Эскизы SafeClean"
}

internal fun outcomeTone(row: Action): BadgeTone = when (CleanupOutcome.valueOf(row.status)) {
    CleanupOutcome.SUCCESS ->
        if (CleanupKind.valueOf(row.kind).isPermanentDeletion()) BadgeTone.NEUTRAL else BadgeTone.POSITIVE
    CleanupOutcome.DENIED, CleanupOutcome.CANCELLED -> BadgeTone.DANGER
    CleanupOutcome.CHANGED, CleanupOutcome.CONFLICT, CleanupOutcome.PROTECTED,
    CleanupOutcome.UNCERTAIN, CleanupOutcome.STATE_OBSERVED -> BadgeTone.CAUTION
    CleanupOutcome.WAITING, CleanupOutcome.APPLYING, CleanupOutcome.UNAVAILABLE -> BadgeTone.NEUTRAL
}

internal fun outcomeLabel(row: Action): String = when (CleanupOutcome.valueOf(row.status)) {
    CleanupOutcome.WAITING -> "Ожидает разрешения"
    CleanupOutcome.APPLYING -> "Проверяется"
    CleanupOutcome.SUCCESS -> when (CleanupKind.valueOf(row.kind)) {
        CleanupKind.TRASH, CleanupKind.TRASH_FILE -> "В корзине"
        CleanupKind.CLEAR_PREVIEW -> "Эскиз очищен"
        CleanupKind.DELETE_FILE, CleanupKind.DELETE_MEDIA -> "Удалён навсегда"
        CleanupKind.RESTORE -> "Восстановлен"
    }
    CleanupOutcome.CANCELLED -> "Запрос отменён при завершении приложения"
    CleanupOutcome.DENIED -> "Разрешение отклонено или отозвано"
    CleanupOutcome.PROTECTED -> "Пропущен по исключению"
    CleanupOutcome.CHANGED -> "Пропущен: изменился файл или сохраняемая копия"
    CleanupOutcome.CONFLICT -> "Восстановление пропущено: исходное имя занято или его доступность неизвестна"
    CleanupOutcome.UNAVAILABLE -> "Действие недоступно"
    CleanupOutcome.UNCERTAIN -> "Исход не подтверждён"
    CleanupOutcome.STATE_OBSERVED -> when (CleanupKind.valueOf(row.kind)) {
        CleanupKind.TRASH, CleanupKind.TRASH_FILE -> "Файл найден в корзине после прерывания"
        CleanupKind.RESTORE -> "Файл найден в исходной папке после прерывания"
        CleanupKind.DELETE_MEDIA -> "Удалено из медиатеки"
        CleanupKind.DELETE_FILE -> "Удалён из корзины"
        CleanupKind.CLEAR_PREVIEW -> "Исход не подтверждён"
    }
}

internal fun Action.displayName(): String =
    if (source == SourceKind.PREVIEW_CACHE.name) "Эскиз SafeClean" else name
