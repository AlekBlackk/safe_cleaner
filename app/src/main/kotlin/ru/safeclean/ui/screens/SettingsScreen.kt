package ru.safeclean.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.safeclean.ui.components.BadgeTone
import ru.safeclean.ui.components.ConfirmationDialog
import ru.safeclean.ui.components.Glyph
import ru.safeclean.ui.components.SecondaryAction
import ru.safeclean.ui.components.SectionCard
import ru.safeclean.ui.components.StatusBadge
import ru.safeclean.ui.theme.SafeCleanSpacing

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    theme: String,
    onTheme: (String) -> Unit,
    model: InventoryViewModel,
    originalMediaAccess: Boolean,
    requestOriginals: () -> Unit,
    openSources: () -> Unit,
) {
    val context = LocalContext.current
    val policy by model.policy.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val cleanup by model.cleanup.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    var unprotect by remember { mutableStateOf<LocatedExclusion?>(null) }
    var usageAccess by remember(model) { mutableStateOf(model.hasApplicationUsageAccess()) }
    val versionName = remember(context) {
        runCatching {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName.orEmpty()
        }.getOrDefault("")
    }
    val usageIntent = remember(context) {
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).takeIf { it.resolveActivity(context.packageManager) != null }
    }
    LaunchedEffect(Unit) { model.refreshPolicy() }
    LifecycleResumeEffect(Unit) {
        model.refreshSourceAccess()
        usageAccess = model.hasApplicationUsageAccess()
        onPauseOrDispose { }
    }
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
    val dividerColor = colors.outlineVariant.copy(alpha = 0.45f)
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
                    Text("Правила анализа", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Пороги для рекомендаций в результатах и списке приложений",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                val rules = policy.rules
                when {
                    policy.failed -> Text(
                        "Не удалось прочитать локальные настройки",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error,
                    )
                    rules == null -> Text(
                        "Загружаем настройки…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    else -> {
                        val editable = !state.running && !cleanup.busy
                        val selectedLarge = selectedLargeFilePreset(rules.largeBytes)
                        val selectedOldDays = selectedInactivityDaysPreset(rules.oldDays)
                        Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
                            Text("Крупный файл", style = MaterialTheme.typography.titleMedium)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                            ) {
                                LargeFilePresets.forEach { preset ->
                                    FilterChip(
                                        selected = selectedLarge == preset.bytes,
                                        onClick = { model.updateRules(rules.oldDays, preset.bytes) },
                                        label = { Text(preset.label) },
                                        enabled = editable,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = dividerColor)
                        Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
                            Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
                                Text("Срок неактивности", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Старые APK, загрузки и редкие приложения",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
                            ) {
                                InactivityDaysPresets.forEach { preset ->
                                    FilterChip(
                                        selected = selectedOldDays == preset.days,
                                        onClick = { model.updateRules(preset.days, rules.largeBytes) },
                                        label = { Text(preset.label) },
                                        enabled = editable,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            SectionCard {
                Text("Доступы", style = MaterialTheme.typography.titleLarge)
                val accessRows = buildList {
                    if (Build.VERSION.SDK_INT >= 30) {
                        add(
                            AccessEntry(
                                title = "Все файлы",
                                granted = state.fullStorageAccess,
                                onGrant = {
                                    try {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                                Uri.fromParts("package", context.packageName, null),
                                            ),
                                        )
                                    } catch (_: ActivityNotFoundException) {
                                    }
                                },
                            ),
                        )
                    }
                    if (Build.VERSION.SDK_INT >= 29) {
                        add(
                            AccessEntry(
                                title = "Оригиналы фото и видео",
                                granted = originalMediaAccess,
                                onGrant = requestOriginals,
                            ),
                        )
                    }
                    add(
                        AccessEntry(
                            title = "Статистика приложений",
                            granted = usageAccess,
                            onGrant = usageIntent?.let { intent ->
                                {
                                    try {
                                        context.startActivity(intent)
                                    } catch (_: ActivityNotFoundException) {
                                    }
                                }
                            },
                        ),
                    )
                }
                accessRows.forEachIndexed { index, entry ->
                    if (index > 0) HorizontalDivider(color = dividerColor)
                    AccessRow(
                        title = entry.title,
                        granted = entry.granted,
                        onGrant = entry.onGrant,
                        enabled = !cleanup.busy,
                    )
                }
                HorizontalDivider(color = dividerColor)
                SecondaryAction(
                    label = "Папки и медиатека",
                    onClick = openSources,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    enabled = !cleanup.busy,
                    trailingIcon = Glyph.NEXT,
                )
            }
            BackgroundSettings()
            if (policy.exclusions.isNotEmpty()) {
                SectionCard {
                    Text("Исключения", style = MaterialTheme.typography.titleLarge)
                    for (entry in policy.exclusions) {
                        HorizontalDivider(color = dividerColor)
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
            }
            Text(
                "SafeClean $versionName".trim(),
                modifier = Modifier.fillMaxWidth().padding(top = SafeCleanSpacing.tightGap),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

private class AccessEntry(
    val title: String,
    val granted: Boolean,
    val onGrant: (() -> Unit)?,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccessRow(
    title: String,
    granted: Boolean,
    onGrant: (() -> Unit)?,
    enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
        ) {
            StatusBadge(
                if (granted) "Выдан" else "Не выдан",
                if (granted) BadgeTone.POSITIVE else BadgeTone.NEUTRAL,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            if (!granted && onGrant != null) {
                SecondaryAction(
                    "Выдать",
                    onClick = onGrant,
                    modifier = Modifier.align(Alignment.CenterVertically),
                    enabled = enabled,
                )
            }
        }
    }
}
