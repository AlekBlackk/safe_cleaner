package ru.safeclean.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import ru.safeclean.ui.theme.SafeCleanRadii
import ru.safeclean.ui.theme.SafeCleanSpacing

@Composable
internal fun SecondaryAction(
    label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, icon: Glyph? = null, trailingIcon: Glyph? = null,
) {
    OutlinedButton(
        onClick,
        modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = RoundedCornerShape(SafeCleanRadii.control),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        if (icon != null) {
            AppIcon(icon)
            Spacer(Modifier.width(SafeCleanSpacing.titleToContent))
        }
        Text(label, if (trailingIcon == null) Modifier else Modifier.weight(1f))
        if (trailingIcon != null) {
            Spacer(Modifier.width(SafeCleanSpacing.titleToContent))
            AppIcon(trailingIcon)
        }
    }
}

@Composable
internal fun DisclosureAction(label: String, expanded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(SafeCleanRadii.control),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .padding(horizontal = SafeCleanSpacing.cardPadding, vertical = SafeCleanSpacing.titleToContent),
            horizontalArrangement = Arrangement.spacedBy(SafeCleanSpacing.itemGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Box(Modifier.rotate(if (expanded) 180f else 0f)) { AppIcon(Glyph.DOWN) }
        }
    }
}
