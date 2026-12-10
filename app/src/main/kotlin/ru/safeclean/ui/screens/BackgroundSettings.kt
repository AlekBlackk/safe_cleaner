package ru.safeclean.ui.screens

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import ru.safeclean.background.BackgroundChecks
import ru.safeclean.background.BackgroundNotifications
import ru.safeclean.ui.components.SecondaryAction
import ru.safeclean.ui.components.SectionCard
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun BackgroundSettings() {
    val context = LocalContext.current
    val checks = remember(context) { BackgroundChecks(context) }
    val notifications = remember(context) { BackgroundNotifications(context.applicationContext) }
    val colors = MaterialTheme.colorScheme
    var status by remember(checks) { mutableStateOf(checks.status()) }
    var allowed by remember(notifications) { mutableStateOf(notifications.allowed()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = notifications.allowed()
    }
    DisposableEffect(checks) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> status = checks.status() }
        checks.preferences.registerOnSharedPreferenceChangeListener(listener)
        status = checks.status()
        onDispose { checks.preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    LifecycleResumeEffect(notifications) {
        allowed = notifications.allowed()
        onPauseOrDispose { }
    }

    SectionCard {
        Text("Фоновые проверки", style = MaterialTheme.typography.titleLarge)
        BackgroundSwitch("Проверять в фоне", status.enabled, onChange = checks::setEnabled)
        Text(
            "Раз в сутки, когда Android разрешает запуск. SafeClean только анализирует доступные файлы.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        if (status.completedAt > 0) {
            val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag("ru-RU"))
                .format(Date(status.completedAt))
            val scope = if (status.partial) " · частичный результат" else ""
            Text(
                "Последняя завершённая проверка\n$date$scope",
                style = MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle),
                color = colors.onSurfaceVariant,
            )
        } else {
            Text(
                "Завершённых фоновых проверок пока нет.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        if (status.enabled && status.unavailable) {
            Text(
                "Во время последней попытки доступных источников не было.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
        BackgroundSwitch("Уведомления о рекомендациях", status.notifications, status.enabled) { enabled ->
            checks.setNotifications(enabled)
            allowed = notifications.allowed()
            if (enabled && Build.VERSION.SDK_INT >= 33 && !notifications.permissionGranted()) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (status.enabled && status.notifications && !allowed) {
            Text(
                "Уведомления ограничены настройками Android.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            SecondaryAction("Настройки уведомлений Android", onClick = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            })
        }
    }
}

@Composable
private fun BackgroundSwitch(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}
