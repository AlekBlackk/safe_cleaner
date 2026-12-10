package ru.safeclean.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.ObjectId
import ru.safeclean.core.SourceKind
import ru.safeclean.storage.CleanupItem
import ru.safeclean.storage.CleanupKind
import ru.safeclean.ui.components.ConfirmationCompactFileRow
import ru.safeclean.ui.components.ConfirmationDialog
import ru.safeclean.ui.components.ConfirmationFileSummary
import ru.safeclean.ui.components.ConfirmationFolderHeader
import ru.safeclean.ui.components.ConfirmationHint
import ru.safeclean.ui.theme.SafeCleanSpacing
import java.util.Locale

private val StringSetSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)

@Composable
internal fun TrashMoveConfirmation(items: List<CleanupItem>, onDismiss: () -> Unit, confirm: () -> Unit) {
    val folders = remember(items) { groupTrashConfirmationFolders(items) }
    val hasMedia = items.any { it.kind == CleanupKind.TRASH }
    val hasSharedFiles = items.any { it.kind == CleanupKind.TRASH_FILE }
    val singleFile = items.size == 1
    val totalBytes = items.sumOf { it.entry.sizeBytes ?: 0L }
    var toggledFolders by rememberSaveable(items, stateSaver = StringSetSaver) { mutableStateOf(emptySet()) }
    ConfirmationDialog(
        title = if (singleFile) "Переместить файл в корзину?" else "Переместить файлы в корзину?",
        confirmLabel = "В корзину",
        onDismiss = onDismiss,
        onConfirm = confirm,
    ) {
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
                    ConfirmationFileSummary(items.size, totalBytes)
                    if (hasSharedFiles) {
                        val hint = if (hasMedia) "Обычные файлы можно восстановить из корзины SafeClean."
                        else if (singleFile) "Файл можно восстановить из корзины."
                        else "Файлы можно восстановить из корзины."
                        ConfirmationHint(hint)
                    }
                    if (hasMedia) {
                        ConfirmationHint(
                            "Android запросит подтверждение для медиа и задаёт срок хранения.",
                            secondary = hasSharedFiles,
                        )
                    }
                }
            }
            folders.forEach { folder ->
                val first = folder.items.first().entry
                val location = folder.location
                val key = "${first.id.kind}:${first.id.uri}"
                val expanded = location == null || (folder.showFullPath xor (key in toggledFolders))
                if (location != null) {
                    item(key = "folder:$key") {
                        ConfirmationFolderHeader(
                            label = location.compactLabel,
                            fullLocation = location.fullLabel(first),
                            expanded = expanded,
                            compactLabel = true,
                            toggle = {
                                toggledFolders = if (key in toggledFolders) toggledFolders - key
                                else toggledFolders + key
                            },
                        )
                    }
                }
                itemsIndexed(folder.items, key = { _, item -> "file:${item.entry.id.kind}:${item.entry.id.uri}" }) { index, item ->
                    TrashConfirmationFile(
                        item,
                        expanded = expanded,
                        showFullName = expanded || items.size > 1,
                        standalone = location == null,
                        lastInFolder = index == folder.items.lastIndex,
                        showUri = item.entry.id in folder.showItemUris,
                    )
                }
            }
        }
    }
}

@Composable
private fun TrashConfirmationFile(
    item: CleanupItem,
    expanded: Boolean,
    showFullName: Boolean,
    standalone: Boolean,
    lastInFolder: Boolean,
    showUri: Boolean,
) {
    val entry = item.entry
    ConfirmationCompactFileRow(entry.name, entry.sizeBytes, showFullName, standalone, lastInFolder) {
        if (standalone) ConfirmationHint(entry.locationLabel(), secondary = true)
        if (expanded && showUri) ConfirmationHint(entry.id.uri, secondary = true)
        item.finding.duplicate?.keeper?.takeUnless { item.manual }?.let { keeper ->
            Text("Останется · ${keeper.name}", style = MaterialTheme.typography.labelLarge)
            ConfirmationHint(keeper.locationLabel(), secondary = true)
        }
    }
}

internal data class TrashFolderLocation(
    val source: SourceKind,
    private val volume: String,
    val parent: String,
    private val sharedRoot: String?,
) {
    val volumeLabel: String get() = if (volume == "primary") "Внутреннее хранилище" else "Том $volume"

    private val friendlyParts: List<String> get() = parent.split('/').filter(String::isNotEmpty)
        .mapIndexed { index, part -> if (index == 0 && part == "Download") "Загрузки" else part }

    val label: String get() = folderLabel(friendlyParts)
    val compactLabel: String get() = folderLabel(friendlyParts.takeLast(2))

    private fun folderLabel(parts: List<String>): String =
        (if (volume != "primary" || parts.isEmpty()) listOf(volumeLabel) + parts else parts)
            .joinToString(" › ")

    fun fullLabel(entry: InventoryEntry): String = if (source == SourceKind.SHARED_STORAGE) entry.locationLabel()
    else "${sourceLabel(source.name)} · $volumeLabel · /$parent"
}

internal data class TrashConfirmationFolder(
    val location: TrashFolderLocation?,
    val items: List<CleanupItem>,
    val showFullPath: Boolean,
    val showItemUris: Set<ObjectId>,
)

internal fun groupTrashConfirmationFolders(items: List<CleanupItem>): List<TrashConfirmationFolder> {
    val nameCounts = items.groupingBy(CleanupItem::normalizedName).eachCount()
    val groups = items.groupBy { item ->
        val location = item.entry.trashFolderLocation()
        location to item.entry.id.takeIf { location == null }
    }
    val locationCounts = groups.keys.mapNotNull { it.first?.compactLabel }.groupingBy { it }.eachCount()
    return groups.map { (folderKey, members) ->
        val location = folderKey.first
        val namesInFolder = members.groupingBy(CleanupItem::normalizedName).eachCount()
        val repeatedNames = members.filter { nameCounts.getValue(it.normalizedName()) > 1 }
        val showItemUris = repeatedNames.filter { item ->
            location == null || namesInFolder.getValue(item.normalizedName()) > 1
        }.mapTo(mutableSetOf()) { it.entry.id }
        val showFullPath = repeatedNames.isNotEmpty() ||
            (location != null && locationCounts.getValue(location.compactLabel) > 1)
        TrashConfirmationFolder(location, members, showFullPath, showItemUris)
    }
}

private fun CleanupItem.normalizedName() = entry.name.lowercase(Locale.ROOT)

private fun InventoryEntry.trashFolderLocation(): TrashFolderLocation? {
    if (id.kind != SourceKind.SHARED_STORAGE && id.kind != SourceKind.MEDIA_STORE) return null
    val key = canonicalKey?.takeIf { it.startsWith("local:") }?.removePrefix("local:") ?: return null
    val volume = key.substringBefore(':').takeIf(String::isNotBlank) ?: return null
    val parent = relativePath?.trimEnd('/') ?: return null
    val fullName = if (parent.isEmpty()) name else "$parent/$name"
    // Keep an entry separate when its observed folder does not agree with its canonical identity.
    if (key.substringAfter(':', "") != fullName) return null
    val sharedRoot = scope.uri.takeIf { id.kind == SourceKind.SHARED_STORAGE }
    return TrashFolderLocation(id.kind, volume, parent, sharedRoot)
}
