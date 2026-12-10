package ru.safeclean.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.safeclean.ui.components.BadgeTone
import ru.safeclean.ui.components.ConfirmationDialog
import ru.safeclean.ui.components.DetailField
import ru.safeclean.ui.components.Glyph
import ru.safeclean.ui.components.SecondaryAction
import ru.safeclean.ui.components.SectionCard
import ru.safeclean.ui.components.StatusBadge
import ru.safeclean.ui.components.formatBytes
import ru.safeclean.ui.theme.SafeCleanSpacing

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(theme: String, onTheme: (String) -> Unit, model: InventoryViewModel, openSources: () -> Unit) {
    val policy by model.policy.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val cleanup by model.cleanup.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    var unprotect by remember { mutableStateOf<LocatedExclusion?>(null) }
    LaunchedEffect(Unit) { model.refreshPolicy() }
    unprotect?.let { exclusion ->
        ConfirmationDialog(
            title = "Снять защиту?",
            confirmLabel = "Снять защиту",
            onDismiss = { unprotect = null },
            onConfirm = {
                model.unprotect(exclusion.exclusion.id)
                unprotect = null
            },
            confirmEnabled = !state.running && !cleanup.busy,
        ) {
            Text(exclusion.name + "\n" + exclusion.location)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 660.dp)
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
                Text("Тема", style = MaterialTheme.typography.titleLarge)
                val options = listOf("Системная", "Светлая", "Тёмная")
                val fontScale = LocalDensity.current.fontScale
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth >= 340.dp && fontScale < 1.2f) {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            options.forEachIndexed { index, option ->
                                SegmentedButton(
                                    selected = theme == option,
                                    onClick = { onTheme(option) },
                                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                                    icon = {},
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(option, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                        ) {
                            options.forEach { option ->
                                FilterChip(
                                    selected = theme == option,
                                    onClick = { onTheme(option) },
                                    label = { Text(option) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                )
                            }
                        }
                    }
                }
            }
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                    Text("Источники", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Выберите папки и медиатеку для анализа",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                SecondaryAction(
                    label = "Папки и медиатека",
                    onClick = openSources,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    enabled = !cleanup.busy,
                    trailingIcon = Glyph.NEXT,
                )
            }
            BackgroundSettings()
            SectionCard {
                Text("Исключения", style = MaterialTheme.typography.titleLarge)
                when {
                    policy.failed -> Text(
                        "Не удалось прочитать локальные настройки",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error,
                    )
                    policy.rules == null -> Text(
                        "Загружаем настройки…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    policy.exclusions.isEmpty() -> Text(
                        "Защищённых вручную файлов и папок пока нет.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                for (entry in policy.exclusions) {
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                    Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
                        Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                            Text(entry.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                entry.location,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                        ) {
                            StatusBadge(if (entry.exclusion.directory) "Папка" else "Файл", BadgeTone.NEUTRAL)
                            Spacer(Modifier.weight(1f))
                            SecondaryAction(
                                "Снять защиту",
                                onClick = { unprotect = entry },
                                enabled = !state.running && !cleanup.busy,
                            )
                        }
                    }
                }
            }
            policy.rules?.let { rules ->
                SectionCard {
                    Text("Правила анализа", style = MaterialTheme.typography.titleLarge)
                    DetailField("Крупный файл", "от ${formatBytes(rules.largeBytes)}", tabular = true)
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
                    DetailField("Возраст APK и приложений", "${rules.oldDays} дней", tabular = true)
                }
            }
        }
    }
}
