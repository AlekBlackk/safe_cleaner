package ru.safeclean.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.safeclean.ui.theme.SafeCleanRadii
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle

@Composable
internal fun ConfirmationDialog(
    title: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = content,
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = confirmEnabled,
                colors = if (destructive) {
                    ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)
                } else ButtonDefaults.buttonColors(),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant),
            ) {
                Text("Отмена")
            }
        },
    )
}

@Composable
internal fun ConfirmationFileSummary(count: Int, totalBytes: Long) {
    val noun = when {
        count % 100 in 11..14 -> "файлов"
        count % 10 == 1 -> "файл"
        count % 10 in 2..4 -> "файла"
        else -> "файлов"
    }
    Text(
        "$count $noun · ${formatBytes(totalBytes)}",
        style = MaterialTheme.typography.titleLarge.merge(TabularNumberStyle),
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
internal fun ConfirmationHint(message: String, secondary: Boolean = false) {
    val typography = MaterialTheme.typography
    Text(
        message,
        style = if (secondary) typography.bodySmall else typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun ConfirmationDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = SafeCleanSpacing.titleToContent),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

@Composable
internal fun ConfirmationFileRow(
    name: String,
    sizeBytes: Long?,
    modifier: Modifier = Modifier,
    details: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Column(modifier.padding(bottom = SafeCleanSpacing.titleToContent)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
        ) {
            Text(name, Modifier.weight(1f), style = typography.bodyMedium, color = colors.onSurface)
            Text(
                sizeBytes?.let(::formatBytes) ?: "—",
                style = typography.bodyMedium.merge(TabularNumberStyle),
                color = colors.onSurfaceVariant,
            )
        }
        details()
    }
}

@Composable
internal fun ConfirmationFolderHeader(
    label: String,
    fullLocation: String,
    expanded: Boolean,
    compactLabel: Boolean = false,
    toggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = SafeCleanSpacing.titleToContent),
        shape = RoundedCornerShape(topStart = SafeCleanRadii.control, topEnd = SafeCleanRadii.control),
        color = colors.surfaceContainerHighest,
        contentColor = colors.onSurfaceVariant,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth()
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (expanded) "Свернуть подробности" else "Показать полный путь и имена",
                        onClick = toggle,
                    )
                    .semantics {
                        heading()
                        stateDescription = if (expanded) "Развёрнуто" else "Свернуто"
                    }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = SafeCleanSpacing.titleToContent, vertical = SafeCleanSpacing.tightGap),
                horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(Glyph.FOLDER)
                Text(
                    label,
                    Modifier.weight(1f),
                    maxLines = if (compactLabel) 1 else Int.MAX_VALUE,
                    overflow = if (compactLabel) TextOverflow.Ellipsis else TextOverflow.Clip,
                    style = MaterialTheme.typography.labelLarge,
                )
                Box(Modifier.rotate(if (expanded) 180f else 0f)) { AppIcon(Glyph.DOWN) }
            }
            if (expanded) {
                Text(
                    fullLocation,
                    Modifier.padding(
                        start = SafeCleanSpacing.titleToContent,
                        end = SafeCleanSpacing.titleToContent,
                        bottom = SafeCleanSpacing.titleToContent,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
internal fun ConfirmationCompactFileRow(
    name: String,
    sizeBytes: Long?,
    showFullName: Boolean,
    standalone: Boolean,
    lastInFolder: Boolean,
    details: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val topRadius = if (standalone) SafeCleanRadii.control else 0.dp
    val bottomRadius = if (standalone || lastInFolder) SafeCleanRadii.control else 0.dp
    val topGap = if (standalone) SafeCleanSpacing.titleToContent else 0.dp
    Column(
        Modifier.fillMaxWidth().padding(top = topGap)
            .background(
                colors.surfaceContainerHighest,
                RoundedCornerShape(topRadius, topRadius, bottomRadius, bottomRadius),
            )
            .padding(horizontal = SafeCleanSpacing.titleToContent, vertical = SafeCleanSpacing.tightGap),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.titleToContent),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                name,
                Modifier.weight(1f),
                maxLines = if (showFullName) Int.MAX_VALUE else 1,
                overflow = if (showFullName) TextOverflow.Clip else TextOverflow.Ellipsis,
                style = typography.bodyMedium,
                color = colors.onSurface,
            )
            Text(
                sizeBytes?.let(::formatBytes) ?: "—",
                style = typography.bodySmall.merge(TabularNumberStyle),
                color = colors.onSurfaceVariant,
            )
        }
        details()
    }
}
