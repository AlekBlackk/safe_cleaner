package ru.safeclean.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.safeclean.core.CleanupOutcome
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.SourceKind
import ru.safeclean.persistence.SafeCleanDatabase.Action
import ru.safeclean.storage.CleanupItem
import ru.safeclean.storage.CleanupKind
import ru.safeclean.ui.components.formatBytes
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
                if (kind == CleanupKind.CLEAR_PREVIEW) Text("SafeClean создаст эти эскизы снова при просмотре.")
                Text("Выбрано ${items.size} · ${formatBytes(items.sumOf { it.entry.sizeBytes ?: 0 })}")
                for (item in items) {
                    Text("${item.entry.name} · ${formatBytes(item.entry.sizeBytes ?: 0)}")
                    location(item.entry)?.let { Text(it) }
                    item.finding.duplicate?.keeper?.let { keeper ->
                        Text("Сохранится «${keeper.name}»")
                        location(keeper)?.let { Text(it) }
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
    restore: (Action) -> Unit, back: () -> Unit,
) {
    var showTrash by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Action?>(null) }
    BackHandler { if (!state.busy) back() }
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
    Surface(color = MaterialTheme.colorScheme.background) {
        LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(),
            contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                TextButton(onClick = back, enabled = !state.busy) { Text("К обзору") }
                Text(if (showTrash) "Корзина" else "История", style = MaterialTheme.typography.headlineMedium)
                TextButton(onClick = { showTrash = !showTrash }, enabled = !state.busy) {
                    Text(if (showTrash) "Открыть историю" else "Открыть корзину")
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
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.name, style = MaterialTheme.typography.titleMedium)
                    Text("${CleanupKind.valueOf(row.kind).label()} · ${formatBytes(row.sizeBytes)}")
                    Text("${sourceLabel(row.source)} · ${date(row.createdMillis)}")
                    Text(outcomeLabel(row))
                    if (showTrash) {
                        row.expiresMillis?.let { Text("Хранится до ${date(it)}") }
                        TextButton(onClick = { selected = row }, enabled = !state.busy && originalMediaAccess) {
                            Text("Восстановить")
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

private fun date(time: Long) =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag("ru-RU")).format(Date(time))

private fun location(entry: InventoryEntry): String? = entry.relativePath?.trimEnd('/')?.takeIf(String::isNotBlank)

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
