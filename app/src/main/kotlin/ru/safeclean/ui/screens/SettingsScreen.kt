package ru.safeclean.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.safeclean.ui.components.AppIcon
import ru.safeclean.ui.components.Glyph
import ru.safeclean.ui.components.formatBytes

@Composable
internal fun SettingsScreen(theme: String, onTheme: (String) -> Unit, model: InventoryViewModel, openSources: () -> Unit) {
    val policy by model.policy.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val cleanup by model.cleanup.collectAsStateWithLifecycle()
    var unprotect by remember { mutableStateOf<LocatedExclusion?>(null) }
    LaunchedEffect(Unit) { model.refreshPolicy() }
    unprotect?.let { exclusion ->
        AlertDialog(
            onDismissRequest = { unprotect = null },
            title = { Text("Снять защиту?") },
            text = { Text(exclusion.name + "\n" + exclusion.location) },
            confirmButton = { TextButton(onClick = {
                model.unprotect(exclusion.exclusion.id)
                unprotect = null
            }, enabled = !state.running && !cleanup.busy) { Text("Снять защиту") } },
            dismissButton = { TextButton(onClick = { unprotect = null }) { Text("Отмена") } },
        )
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 660.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Тема", style = MaterialTheme.typography.titleLarge)
                Column(Modifier.selectableGroup()) {
                    for (option in listOf("Системная", "Светлая", "Тёмная")) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .selectable(theme == option, role = Role.RadioButton, onClick = { onTheme(option) }),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(theme == option, null, modifier = Modifier.padding(horizontal = 12.dp))
                            Text(option)
                        }
                    }
                }
            }
            OutlinedButton(onClick = openSources, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = !cleanup.busy) {
                Text("Папки и медиатека", Modifier.weight(1f))
                AppIcon(Glyph.NEXT)
            }
            BackgroundSettings()
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Исключения", style = MaterialTheme.typography.titleLarge)
                when {
                    policy.failed -> Text("Не удалось прочитать локальные настройки", color = MaterialTheme.colorScheme.error)
                    policy.rules == null -> Text("Загружаем настройки…")
                    policy.exclusions.isEmpty() -> Text("Защищённых вручную файлов и папок пока нет.")
                }
                for (entry in policy.exclusions) {
                    HorizontalDivider()
                    Text(entry.name, style = MaterialTheme.typography.titleMedium)
                    Text(entry.location, style = MaterialTheme.typography.bodyMedium)
                    Text(if (entry.exclusion.directory) "Папка" else "Файл")
                    TextButton(onClick = { unprotect = entry }, enabled = !state.running && !cleanup.busy) {
                        Text("Снять защиту")
                    }
                }
            }
            policy.rules?.let { rules ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Правила анализа", style = MaterialTheme.typography.titleLarge)
                    Text("Крупный файл · от ${formatBytes(rules.largeBytes)}")
                    Text("Возраст APK и приложений · ${rules.oldDays} дней")
                }
            }
        }
    }
}
