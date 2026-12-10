package ru.safeclean.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.safeclean.ui.theme.SafeCleanRadii
import ru.safeclean.ui.theme.SafeCleanSpacing
import ru.safeclean.ui.theme.TabularNumberStyle

internal enum class BadgeTone { POSITIVE, CAUTION, DANGER, NEUTRAL }

@Composable
internal fun StatusBadge(
    label: String,
    tone: BadgeTone,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        BadgeTone.POSITIVE -> colors.primaryContainer to colors.onPrimaryContainer
        BadgeTone.CAUTION -> colors.tertiaryContainer to colors.onTertiaryContainer
        BadgeTone.DANGER -> colors.errorContainer to colors.onErrorContainer
        BadgeTone.NEUTRAL -> colors.surfaceContainerHigh to colors.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(SafeCleanRadii.badge),
        color = container,
        contentColor = content,
        modifier = modifier,
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
internal fun SectionCard(
    modifier: Modifier = Modifier,
    large: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (large) SafeCleanRadii.cardLarge else SafeCleanRadii.card)
    val border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f))
    val padding = if (large) SafeCleanSpacing.cardPaddingLarge else SafeCleanSpacing.cardPadding
    val body: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().padding(padding),
            verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
            content = content,
        )
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = shape,
            color = colors.surface,
            border = border,
            content = body,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = colors.surface,
            border = border,
            content = body,
        )
    }
}

@Composable
internal fun BottomActionBar(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.background, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
            Column(
                Modifier
                    .widthIn(max = 660.dp)
                    .fillMaxWidth()
                    .padding(horizontal = SafeCleanSpacing.screenHorizontal, vertical = SafeCleanSpacing.itemGap),
                verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
                content = content,
            )
        }
    }
}

@Composable
internal fun DetailField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    tabular: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(SafeCleanSpacing.tightGap)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        Text(
            value,
            style = if (tabular) {
                MaterialTheme.typography.bodyMedium.merge(TabularNumberStyle)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = colors.onSurface,
        )
    }
}
