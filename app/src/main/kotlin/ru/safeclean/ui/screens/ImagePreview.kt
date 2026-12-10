package ru.safeclean.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.safeclean.core.InventoryEntry
import ru.safeclean.ui.components.FileArtwork
import ru.safeclean.ui.components.displayName

@Composable
internal fun ImagePreview(entry: InventoryEntry, comparison: InventoryEntry?, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (comparison == null) "Предпросмотр" else "Сравнение изображений") },
        text = {
            if (comparison == null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FileArtwork(entry, Modifier.fillMaxWidth().height(220.dp), large = true)
                    Text(entry.displayName)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((label, file) in listOf("Выбранный файл" to entry, "Похожий файл" to comparison)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(label, style = MaterialTheme.typography.labelLarge)
                            FileArtwork(file, Modifier.fillMaxWidth().aspectRatio(1f), large = true)
                            Text(file.displayName, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("Закрыть") } },
    )
}
