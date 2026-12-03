package ru.safeclean.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.dp
import ru.safeclean.core.CleanupOutcome
import ru.safeclean.core.SourceKind
import ru.safeclean.persistence.SafeCleanDatabase.Action
import ru.safeclean.storage.CleanupItem
import ru.safeclean.storage.CleanupKind
import ru.safeclean.ui.components.formatBytes
import ru.safeclean.ui.components.displayName
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal fun CleanupKind.label() = when (this) {
    CleanupKind.TRASH -> "Переместить в корзину"
    CleanupKind.CLEAR_PREVIEW -> "Очистить эскизы"
    CleanupKind.RESTORE -> "Восстановить"
}

@Composable
internal fun CleanupConfirmation(items: List<CleanupItem>, onDismiss: () -> Unit, confirm: () -> Unit) {
    val kind = items.first().kind
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(kind.label()) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (kind == CleanupKind.TRASH) Text("Android спросит доступ на изменение выбранных файлов. Срок хранения определяет система.")
                if (kind == CleanupKind.CLEAR_PREVIEW) Text("Эскизы удаляются сразу. SafeClean сможет создать их снова при просмотре.")
                Text("Выбрано ${items.size} · ${formatBytes(items.sumOf { it.entry.sizeBytes ?: 0 })}")
                for (item in items) {
                    Text("${item.entry.displayName} · ${formatBytes(item.entry.sizeBytes ?: 0)}", style = MaterialTheme.typography.titleMedium)
                    Text(item.entry.locationLabel())
                    item.finding.duplicate?.keeper?.let { keeper ->
                        Text("Останется · ${keeper.displayName}", style = MaterialTheme.typography.labelLarge)
                        Text(keeper.locationLabel())
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = confirm) { Text(kind.label()) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun CleanupHistory(
    state: CleanupState, originalMediaAccess: Boolean, requestOriginals: () -> Unit,
    restore: (Action) -> Unit, showTrash: Boolean = false, openTrash: () -> Unit = {},
) {
    var selected by remember { mutableStateOf<Action?>(null) }
    selected?.let { action ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("Восстановить файл") },
            text = { Text("«${action.name}» вернётся в исходную папку, если имя свободно. Android запросит доступ.") },
            confirmButton = {
                TextButton(onClick = {
                    restore(action)
                    selected = null
                }) { Text("Восстановить") }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Отмена") } },
        )
    }
    val trash = state.history.filter {
        it.status in setOf(CleanupOutcome.SUCCESS.name, CleanupOutcome.STATE_OBSERVED.name) &&
            it.kind in setOf(CleanupKind.TRASH.name, CleanupKind.RESTORE.name)
    }.distinctBy { it.uri }.filter {
        it.kind == CleanupKind.TRASH.name && it.status == CleanupOutcome.SUCCESS.name &&
            (it.expiresMillis ?: Long.MAX_VALUE) > System.currentTimeMillis()
    }
    val rows = if (showTrash) trash else state.history
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 660.dp).fillMaxSize(),
            contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {

                if (!showTrash) OutlinedButton(onClick = openTrash, enabled = !state.busy,
                    modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Открыть корзину")
                }

                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (rows.isEmpty() && !state.busy) Text(if (showTrash) "В корзине SafeClean пока нет файлов."
                    else "Подтверждённых запросов на очистку ещё нет.")
                if (showTrash && rows.isNotEmpty())
                    Text("В корзине по журналу · ${formatBytes(rows.sumOf { it.sizeBytes })}")
                if (showTrash && rows.isNotEmpty() && !originalMediaAccess)
                    TextButton(onClick = requestOriginals, enabled = !state.busy) { Text("Разрешить проверку оригиналов") }
            }
            items(rows, key = { it.id }) { row ->
                Surface(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(row.displayName(), style = MaterialTheme.typography.titleMedium)
                        Text("${CleanupKind.valueOf(row.kind).label()} · ${formatBytes(row.sizeBytes)}")
                        Text("${sourceLabel(row.source)} · ${date(row.createdMillis)}")
                        Text(outcomeLabel(row))
                        if (showTrash) {
                            row.expiresMillis?.let { Text("Хранится до ${date(it)}") }
                            TextButton(onClick = { selected = row }, enabled = !state.busy && originalMediaAccess) {
                                Text("Восстановить")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun date(time: Long) =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag("ru-RU")).format(Date(time))



private fun sourceLabel(source: String) = when (SourceKind.valueOf(source)) {
    SourceKind.MEDIA_STORE -> "Медиатека Android"
    SourceKind.SAF -> "Выбранная папка"
    SourceKind.PREVIEW_CACHE -> "Эскизы SafeClean"
}

internal fun outcomeLabel(row: Action) = when (CleanupOutcome.valueOf(row.status)) {
    CleanupOutcome.WAITING -> "Ожидает разрешения"
    CleanupOutcome.APPLYING -> "Проверяется"
    CleanupOutcome.SUCCESS -> when (CleanupKind.valueOf(row.kind)) {
        CleanupKind.TRASH -> "В корзине"
        CleanupKind.CLEAR_PREVIEW -> "Эскиз очищен"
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
        CleanupKind.TRASH -> "Файл найден в корзине после прерывания"
        CleanupKind.RESTORE -> "Файл найден в исходной папке после прерывания"
        CleanupKind.CLEAR_PREVIEW -> "Исход не подтверждён"
    }
}


private fun Action.displayName() = if (source == SourceKind.PREVIEW_CACHE.name) "Эскиз SafeClean" else name

@Composable
internal fun CleanupSummary(rows: List<Action>, openHistory: () -> Unit, openTrash: () -> Unit, enabled: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Итог очистки", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            val success = rows.filter { it.status == CleanupOutcome.SUCCESS.name }
            val moved = success.filter { it.kind == CleanupKind.TRASH.name }
            val deleted = success.filter { it.kind == CleanupKind.CLEAR_PREVIEW.name }
            Text("Подтверждено: ${success.size} из ${rows.size}",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            val incomplete = rows.filter { it.status != CleanupOutcome.SUCCESS.name }
            if (incomplete.isNotEmpty()) {
                for ((reason, actions) in incomplete.groupBy(::outcomeLabel)) {
                    Text("$reason · ${actions.size}")
                }
            }
            if (moved.isNotEmpty()) Text("В корзине · ${formatBytes(moved.sumOf { it.sizeBytes })}")
            if (deleted.isNotEmpty()) Text("Освобождено · ${formatBytes(deleted.sumOf { it.sizeBytes })}")
            if (expanded) for (row in rows) Text("${row.displayName()} · ${outcomeLabel(row)}")
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Скрыть подробности" else "Показать файлы")
            }
            TextButton(onClick = openHistory, enabled = enabled) { Text("Открыть историю") }
            if (moved.isNotEmpty()) TextButton(onClick = openTrash, enabled = enabled) { Text("Открыть корзину") }
        }
    }
}
